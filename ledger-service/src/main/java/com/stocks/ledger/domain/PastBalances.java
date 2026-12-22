package com.stocks.ledger.domain;

import com.stocks.ledger.domain.LedgerService.Balance;
import com.stocks.ledger.domain.Posting.AccountKind;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a trader owned at any moment. Nobody saved that. But every change was written down and never edited, so a balance
 * in the past is the sum of the postings until then: the same trick the order book uses, in SQL.
 */
@Service
public class PastBalances {

    private final JdbcClient jdbc;

    public PastBalances(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Amounts in paise, shares in pieces. Only what the trader had some of, or owed.
     *
     * @param cashMargin money that secured borrowed shares
     */
    public record Moment(Instant at, long cashAvailable, long cashHeld, long cashMargin, List<Balance> shares) {
    }

    private record Change(String asset, AccountKind kind, long amount, LocalDateTime at) {
    }

    /**
     * {@code count} moments, evenly spread from {@code from} to {@code to}, both included.
     *
     * Two queries: everything before the first moment as ONE sum per account (MySQL does the adding, we get a handful of
     * rows), then each change in between. They run in one transaction, so a trade that settles right now is in both or
     * in none.
     */
    @Transactional(readOnly = true)
    public List<Moment> of(String owner, Instant from, Instant to, int count) {
        Map<String, EnumMap<AccountKind, Long>> balances = new TreeMap<>(); // by asset
        jdbc.sql("""
                        SELECT a.asset, a.kind, CAST(SUM(p.amount) AS SIGNED) AS amount, MAX(j.created_at) AS at
                        FROM accounts a JOIN postings p ON p.account_id = a.id JOIN journal_entries j ON j.id = p.entry_id
                        WHERE a.owner = :owner AND j.created_at <= :from GROUP BY a.id""")
                .param("owner", owner).param("from", utc(from)).query(Change.class).list()
                .forEach(c -> apply(balances, c));
        List<Change> changes = jdbc.sql("""
                        SELECT a.asset, a.kind, p.amount, j.created_at AS at
                        FROM accounts a JOIN postings p ON p.account_id = a.id JOIN journal_entries j ON j.id = p.entry_id
                        WHERE a.owner = :owner AND j.created_at > :from AND j.created_at <= :to ORDER BY j.created_at, p.id""")
                .param("owner", owner).param("from", utc(from)).param("to", utc(to)).query(Change.class).list();

        List<Moment> moments = new ArrayList<>(count);
        Duration length = Duration.between(from, to);
        int next = 0;
        for (int i = 0; i < count; i++) {
            Instant at = count == 1 ? to : from.plus(length.multipliedBy(i).dividedBy(count - 1));
            while (next < changes.size() && !changes.get(next).at().isAfter(utc(at))) {
                apply(balances, changes.get(next++));
            }
            moments.add(moment(at, balances));
        }
        return moments;
    }

    private static void apply(Map<String, EnumMap<AccountKind, Long>> balances, Change c) {
        balances.computeIfAbsent(c.asset(), a -> new EnumMap<>(AccountKind.class)).merge(c.kind(), c.amount(), Long::sum);
    }

    private static Moment moment(Instant at, Map<String, EnumMap<AccountKind, Long>> balances) {
        List<Balance> all = balances.entrySet().stream().map(e -> new Balance(e.getKey(), of(e, AccountKind.AVAILABLE),
                of(e, AccountKind.HELD), -of(e, AccountKind.BORROWED), of(e, AccountKind.MARGIN))).toList();
        Balance cash = all.stream().filter(b -> b.asset().equals(Hold.CASH)).findFirst().orElse(new Balance(Hold.CASH, 0, 0));
        return new Moment(at, cash.available(), cash.held(), cash.margin(), all.stream()
                .filter(b -> b != cash && (b.available() != 0 || b.held() != 0 || b.borrowed() != 0)).toList());
    }

    private static long of(Map.Entry<String, EnumMap<AccountKind, Long>> balances, AccountKind kind) {
        return balances.getValue().getOrDefault(kind, 0L);
    }

    /** created_at is stored in UTC without saying so. */
    private static LocalDateTime utc(Instant time) {
        return LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }
}
