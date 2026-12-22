package com.stocks.ledger.domain;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Proves the books are correct. Every check counts VIOLATIONS, so a healthy ledger reports all zeros.
 * Run it after a load test: "0 mismatches after N trades" is the number that shows the ledger is right.
 *
 * readOnly + MySQL's default REPEATABLE READ isolation = all queries see the same consistent snapshot,
 * even while trades keep settling in other transactions.
 */
@Service
public class Reconciliation {

    private static final int SLICE = 50_000;

    private final JdbcClient jdbc;

    public Reconciliation(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Report run() {
        Map<String, Long> violations = new LinkedHashMap<>();

        // 1. Double entry: within every journal entry, each asset's postings sum to zero.
        violations.put("unbalancedEntries", unbalancedEntries());

        // 2. Each account's cached balance equals the sum of its postings (the history and the total agree).
        violations.put("balanceMismatches", count("""
                SELECT COUNT(*) FROM accounts a
                LEFT JOIN (SELECT account_id, SUM(amount) AS total FROM postings GROUP BY account_id) p
                       ON p.account_id = a.id
                WHERE a.balance <> COALESCE(p.total, 0)"""));

        // 3. Conservation: across all accounts (including EXTERNAL), every asset sums to exactly zero.
        violations.put("assetsNotSummingToZero", count("""
                SELECT COUNT(*) FROM (SELECT asset FROM accounts GROUP BY asset HAVING SUM(balance) <> 0) x"""));

        // 4. Every HELD balance equals what its open holds say it should be. A short sale holds shares AND a deposit.
        violations.put("heldMismatches", count("""
                SELECT COUNT(*) FROM accounts a
                LEFT JOIN (
                    SELECT owner, asset, SUM(amount) AS expected FROM (
                        SELECT owner, 'INR' AS asset, open_quantity * hold_price_paise AS amount FROM holds
                        WHERE purpose = 'SHORT' OR (purpose = 'NORMAL' AND side = 'BUY')
                        UNION ALL
                        SELECT owner, symbol, open_quantity FROM holds WHERE side = 'SELL') x
                    GROUP BY owner, asset) h
                  ON h.owner = a.owner AND h.asset = a.asset
                WHERE a.kind = 'HELD' AND a.balance <> COALESCE(h.expected, 0)"""));

        // 5. The money that secures borrowed shares is exactly what the positions say it is.
        violations.put("marginMismatches", count("""
                SELECT COUNT(*) FROM accounts a
                LEFT JOIN (SELECT owner, SUM(collateral_paise) AS expected FROM shorts GROUP BY owner) s ON s.owner = a.owner
                WHERE a.kind = 'MARGIN' AND a.balance <> COALESCE(s.expected, 0)"""));

        // 6. Everything borrowed was either sold (a position) or is still in an open order to sell it.
        violations.put("borrowedMismatches", count("""
                SELECT COUNT(*) FROM accounts a
                LEFT JOIN shorts s ON s.owner = a.owner AND s.symbol = a.asset
                LEFT JOIN (SELECT owner, symbol, SUM(open_quantity) AS open FROM holds WHERE purpose = 'SHORT' GROUP BY owner, symbol) h
                       ON h.owner = a.owner AND h.symbol = a.asset
                WHERE a.kind = 'BORROWED' AND -a.balance <> COALESCE(s.quantity, 0) + COALESCE(h.open, 0)"""));

        // 7. Whatever is being bought back right now is in an open order.
        violations.put("closingMismatches", count("""
                SELECT COUNT(*) FROM shorts s
                LEFT JOIN (SELECT owner, symbol, SUM(open_quantity) AS open FROM holds WHERE purpose = 'COVER' GROUP BY owner, symbol) h
                       ON h.owner = s.owner AND h.symbol = s.symbol
                WHERE s.closing <> COALESCE(h.open, 0)"""));

        long entries = count("SELECT COUNT(*) FROM journal_entries");
        long settlements = count("SELECT COUNT(*) FROM journal_entries WHERE entry_type = 'SETTLE'");
        boolean ok = violations.values().stream().allMatch(v -> v == 0);
        return new Report(ok, entries, settlements, violations);
    }

    /**
     * Two things make this fast, and both were learnt the hard way (it once ran for minutes).
     *
     * 1. The accounts are read ONCE. They are hot rows: every settled trade updates several of them. This transaction
     *    reads an old snapshot, so InnoDB has to rebuild the old version of an account from the undo log, and a plain
     *    join does that again for every single posting. Measured: 59 ms on a fresh snapshot, 2,240 ms on one that was
     *    20 seconds old, 36 ms with the accounts read once. (An account's asset never changes, so that is safe.)
     * 2. In slices of entries, so that no grouping needs a temporary table with a million rows.
     */
    private long unbalancedEntries() {
        long last = count("SELECT COALESCE(MAX(id), 0) FROM journal_entries");
        long found = 0;
        for (long from = 0; from < last; from += SLICE) {
            found += jdbc.sql("""
                            SELECT COUNT(*) FROM (
                                SELECT /*+ NO_MERGE(a) */ p.entry_id
                                FROM postings p JOIN (SELECT id, asset FROM accounts) a ON a.id = p.account_id
                                WHERE p.entry_id > :from AND p.entry_id <= :to
                                GROUP BY p.entry_id, a.asset HAVING SUM(p.amount) <> 0) x""")
                    .param("from", from).param("to", from + SLICE).query(Long.class).single();
        }
        return found;
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    public record Report(boolean ok, long journalEntries, long settledTrades, Map<String, Long> violations) {
    }
}
