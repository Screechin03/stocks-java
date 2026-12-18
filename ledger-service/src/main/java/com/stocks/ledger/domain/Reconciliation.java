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
 * readOnly + MySQL's default REPEATABLE READ isolation = all four queries see the same consistent snapshot,
 * even while trades keep settling in other transactions.
 */
@Service
public class Reconciliation {

    private final JdbcClient jdbc;

    public Reconciliation(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Report run() {
        Map<String, Long> violations = new LinkedHashMap<>();

        // 1. Double entry: within every journal entry, each asset's postings sum to zero.
        violations.put("unbalancedEntries", count("""
                SELECT COUNT(*) FROM (
                    SELECT p.entry_id FROM postings p JOIN accounts a ON a.id = p.account_id
                    GROUP BY p.entry_id, a.asset HAVING SUM(p.amount) <> 0) x"""));

        // 2. Each account's cached balance equals the sum of its postings (the history and the total agree).
        violations.put("balanceMismatches", count("""
                SELECT COUNT(*) FROM accounts a
                LEFT JOIN (SELECT account_id, SUM(amount) AS total FROM postings GROUP BY account_id) p
                       ON p.account_id = a.id
                WHERE a.balance <> COALESCE(p.total, 0)"""));

        // 3. Conservation: across all accounts (including EXTERNAL), every asset sums to exactly zero.
        violations.put("assetsNotSummingToZero", count("""
                SELECT COUNT(*) FROM (SELECT asset FROM accounts GROUP BY asset HAVING SUM(balance) <> 0) x"""));

        // 4. Every HELD balance equals what its open holds say it should be.
        violations.put("heldMismatches", count("""
                SELECT COUNT(*) FROM accounts a
                LEFT JOIN (
                    SELECT owner,
                           CASE WHEN side = 'BUY' THEN 'INR' ELSE symbol END AS asset,
                           SUM(CASE WHEN side = 'BUY' THEN open_quantity * hold_price_paise ELSE open_quantity END) AS expected
                    FROM holds GROUP BY owner, CASE WHEN side = 'BUY' THEN 'INR' ELSE symbol END) h
                  ON h.owner = a.owner AND h.asset = a.asset
                WHERE a.kind = 'HELD' AND a.balance <> COALESCE(h.expected, 0)"""));

        long entries = count("SELECT COUNT(*) FROM journal_entries");
        long settlements = count("SELECT COUNT(*) FROM journal_entries WHERE entry_type = 'SETTLE'");
        boolean ok = violations.values().stream().allMatch(v -> v == 0);
        return new Report(ok, entries, settlements, violations);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    public record Report(boolean ok, long journalEntries, long settledTrades, Map<String, Long> violations) {
    }
}
