package com.stocks.ledger.domain;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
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
    public synchronized Report run() {
        Map<String, Long> violations = new LinkedHashMap<>();
        Totals now = totals();

        // 1. Double entry: within every journal entry, each asset's postings sum to zero.
        violations.put("unbalancedEntries", now.unbalanced());

        // 2. Each account's cached balance equals the sum of its postings (the history and the total agree).
        Map<Long, Long> balances = new HashMap<>();
        jdbc.sql("SELECT id, balance FROM accounts").query((rs, i) -> balances.put(rs.getLong(1), rs.getLong(2))).list();
        long mismatches = balances.entrySet().stream()
                .filter(a -> a.getValue().longValue() != now.sums().getOrDefault(a.getKey(), 0L)).count() // longValue: != on two Longs compares objects
                + now.sums().keySet().stream().filter(id -> !balances.containsKey(id)).count();
        violations.put("balanceMismatches", mismatches);

        // 3. Conservation: across all accounts (including EXTERNAL), every asset sums to exactly zero.
        violations.put("assetsNotSummingToZero", count("""
                SELECT COUNT(*) FROM (SELECT asset FROM accounts GROUP BY asset HAVING SUM(balance) <> 0) x"""));

        // 4. Every HELD balance equals what its open holds say it should be. A short sale holds shares AND a deposit.
        //    Only open holds count: a closed one holds nothing, and there are millions of them.
        violations.put("heldMismatches", count("""
                SELECT COUNT(*) FROM accounts a
                LEFT JOIN (
                    SELECT owner, asset, SUM(amount) AS expected FROM (
                        SELECT owner, 'INR' AS asset, open_quantity * hold_price_paise AS amount FROM holds
                        WHERE open_quantity > 0 AND (purpose = 'SHORT' OR (purpose = 'NORMAL' AND side = 'BUY'))
                        UNION ALL
                        SELECT owner, symbol, open_quantity FROM holds WHERE open_quantity > 0 AND side = 'SELL') x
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
                LEFT JOIN (SELECT owner, symbol, SUM(open_quantity) AS open FROM holds WHERE open_quantity > 0 AND purpose = 'SHORT' GROUP BY owner, symbol) h
                       ON h.owner = a.owner AND h.symbol = a.asset
                WHERE a.kind = 'BORROWED' AND -a.balance <> COALESCE(s.quantity, 0) + COALESCE(h.open, 0)"""));

        // 7. Whatever is being bought back right now is in an open order.
        violations.put("closingMismatches", count("""
                SELECT COUNT(*) FROM shorts s
                LEFT JOIN (SELECT owner, symbol, SUM(open_quantity) AS open FROM holds WHERE open_quantity > 0 AND purpose = 'COVER' GROUP BY owner, symbol) h
                       ON h.owner = s.owner AND h.symbol = s.symbol
                WHERE s.closing <> COALESCE(h.open, 0)"""));

        boolean ok = violations.values().stream().allMatch(v -> v == 0);
        return new Report(ok, now.entries(), now.settles(), violations);
    }

    /**
     * What the entries up to an id add up to. Entries and their postings never change once written, so this only ever grows.
     *
     * @param sums per account, the sum of its postings
     */
    private record Totals(long upTo, long entries, long settles, long unbalanced, Map<Long, Long> sums) {
        static final Totals NONE = new Totals(0, 0, 0, 0, Map.of());

        Totals plus(Totals later) {
            Map<Long, Long> all = new HashMap<>(sums);
            later.sums.forEach((account, sum) -> all.merge(account, sum, Long::sum));
            return new Totals(later.upTo, entries + later.entries, settles + later.settles, unbalanced + later.unbalanced, all);
        }
    }

    private Totals checked = Totals.NONE;

    /**
     * Three things make this fast, and all three were learnt the hard way: once it ran for minutes, and on 3.6 million
     * entries it never finished at all.
     *
     * 1. The accounts are read ONCE. They are hot rows: every settled trade updates several of them. This transaction
     *    reads an old snapshot, so InnoDB has to rebuild the old version of an account from the undo log, and a plain
     *    join does that again for every single posting. Measured: 59 ms on a fresh snapshot, 2,240 ms on one that was
     *    20 seconds old, 36 ms with the accounts read once. (An account's asset never changes, so that is safe.)
     * 2. In slices of entries, starting FROM the slice of postings. Left alone, MySQL started from the 242 accounts and
     *    read every posting of each account to find the ones in the slice: 9 million rows for each slice.
     *    JOIN_ORDER and the index on entry_id make it read only the slice.
     * 3. Only new entries. A journal is append-only, so what was added up once stays added up. Only entries older than
     *    a minute are remembered: ids are handed out when a row is written but seen when it commits, so a younger
     *    entry with a lower id could still appear. (No ledger transaction stays open for a minute.)
     */
    private Totals totals() {
        long settled = count("SELECT COALESCE(MAX(id), 0) FROM journal_entries WHERE created_at < NOW(6) - INTERVAL 1 MINUTE");
        long last = count("SELECT COALESCE(MAX(id), 0) FROM journal_entries");
        if (settled > checked.upTo()) {
            checked = checked.plus(between(checked.upTo(), settled));
        }
        return checked.plus(between(checked.upTo(), last));
    }

    /** Entries with from < id <= to, in slices. */
    private Totals between(long from, long to) {
        Totals sum = new Totals(from, 0, 0, 0, Map.of());
        for (long start = from; start < to; start += SLICE) {
            long end = Math.min(to, start + SLICE);
            Map<Long, Long> sums = new HashMap<>();
            jdbc.sql("""
                            SELECT account_id, SUM(amount) FROM postings FORCE INDEX (fk_posting_entry)
                            WHERE entry_id > :from AND entry_id <= :to GROUP BY account_id""")
                    .param("from", start).param("to", end).query((rs, i) -> sums.put(rs.getLong(1), rs.getLong(2))).list();
            long unbalanced = jdbc.sql("""
                            SELECT COUNT(*) FROM (
                                SELECT /*+ NO_MERGE(a) JOIN_ORDER(p, a) */ p.entry_id
                                FROM postings p FORCE INDEX (fk_posting_entry) JOIN (SELECT id, asset FROM accounts) a ON a.id = p.account_id
                                WHERE p.entry_id > :from AND p.entry_id <= :to
                                GROUP BY p.entry_id, a.asset HAVING SUM(p.amount) <> 0) x""")
                    .param("from", start).param("to", end).query(Long.class).single();
            long entries = jdbc.sql("SELECT COUNT(*) FROM journal_entries WHERE id > :from AND id <= :to")
                    .param("from", start).param("to", end).query(Long.class).single();
            long settles = jdbc.sql("SELECT COUNT(*) FROM journal_entries WHERE id > :from AND id <= :to AND entry_type = 'SETTLE'")
                    .param("from", start).param("to", end).query(Long.class).single();
            sum = sum.plus(new Totals(end, entries, settles, unbalanced, sums));
        }
        return sum;
    }

    /** Adds everything up again from the first entry. For tests that change old entries, which nothing else ever does. */
    public synchronized void forget() {
        checked = Totals.NONE;
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    public record Report(boolean ok, long journalEntries, long settledTrades, Map<String, Long> violations) {
    }
}
