package com.stocks.ledger.domain;

import com.stocks.ledger.domain.LedgerExceptions.InsufficientFundsException;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import com.stocks.ledger.domain.Posting.AccountKey;
import com.stocks.ledger.domain.Posting.AccountKind;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The ONE way value moves in this system: {@link #post}. Every deposit, hold, settlement and release goes through it
 * (or its sibling for many entries, {@link #postAll}).
 * Having a single choke point is what lets us state the ledger's guarantees with confidence.
 */
@Repository
public class Journal {

    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    public Journal(JdbcClient jdbc, JdbcTemplate batches) {
        this.jdbc = jdbc;
        this.batches = batches;
    }

    /**
     * Records an entry and applies its postings, or does nothing at all if {@code reference} was already posted.
     *
     * MANDATORY: must be called inside an existing transaction (the caller's), so that this entry and the caller's
     * other changes (e.g. updating a hold) commit or roll back TOGETHER. Spring throws if there is no transaction.
     *
     * @return true if posted now, false if this reference was posted before (idempotent replay)
     * @throws InsufficientFundsException if any customer balance would go negative; the caller's transaction rolls back
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean post(String reference, EntryType type, List<Posting> postings) {
        requireBalanced(reference, type, postings);

        // Claim the reference. The UNIQUE constraint makes a second attempt fail: that's our idempotency check.
        //    Concurrent duplicates are safe too: the second INSERT waits on the first's row lock, then fails.
        long entryId;
        try {
            KeyHolder key = new GeneratedKeyHolder();
            jdbc.sql("INSERT INTO journal_entries (reference, entry_type) VALUES (:ref, :type)")
                    .param("ref", reference).param("type", type.name())
                    .update(key);
            entryId = Objects.requireNonNull(key.getKey()).longValue();
        } catch (DuplicateKeyException alreadyPosted) {
            return false;
        }

        move(Map.of(entryId, postings));
        return true;
    }

    /** One entry of {@link #postAll}. */
    public record Entry(String reference, EntryType type, List<Posting> postings) {
    }

    /** Which of these references are in the journal? The caller must hold locks that stop others from adding them now. */
    public Set<String> posted(Collection<String> references) {
        return references.isEmpty() ? Set.of() : new HashSet<>(
                jdbc.sql("SELECT reference FROM journal_entries WHERE reference IN (:refs)").param("refs", references)
                        .query(String.class).list());
    }

    /**
     * Like {@link #post} for many entries, in the same handful of statements as for one. The references must be new;
     * if one isn't, MySQL refuses it and the whole transaction rolls back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void postAll(List<Entry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        entries.forEach(e -> requireBalanced(e.reference(), e.type(), e.postings()));
        batches.batchUpdate("INSERT INTO journal_entries (reference, entry_type) VALUES (?, ?)",
                entries.stream().map(e -> new Object[]{e.reference(), e.type().name()}).toList());
        Map<String, Long> ids = new HashMap<>();
        jdbc.sql("SELECT id, reference FROM journal_entries WHERE reference IN (:refs)")
                .param("refs", entries.stream().map(Entry::reference).toList())
                .query((rs, n) -> ids.put(rs.getString("reference"), rs.getLong("id"))).list();
        Map<Long, List<Posting>> postings = new LinkedHashMap<>(); // in the order of the events
        entries.forEach(e -> postings.put(ids.get(e.reference()), e.postings()));
        move(postings);
    }

    private static final class Account {
        final long id;
        long balance;

        Account(long id, long balance) {
            this.id = id;
            this.balance = balance;
        }
    }

    /** Applies postings to the balances and writes them down. All of it, or an exception. */
    private void move(Map<Long, List<Posting>> postingsByEntry) {
        if (postingsByEntry.values().stream().allMatch(List::isEmpty)) {
            return; // only notes
        }
        // 1. Find (or create) every account involved, and lock them.
        Map<AccountKey, Account> accounts = lockAccounts(postingsByEntry.values().stream()
                .flatMap(List::stream).map(Posting::account).collect(Collectors.toCollection(TreeSet::new)));

        // 2. Work in memory, posting by posting. Nobody else can change these balances: their rows are locked by us.
        //    This check is what prevents double spending, and the CHECK constraint on the table is there in case this
        //    code is ever wrong.
        List<Object[]> lines = new ArrayList<>();
        postingsByEntry.forEach((entryId, postings) -> {
            for (Posting p : postings) {
                Account account = accounts.get(p.account());
                account.balance = Math.addExact(account.balance, p.amount());
                if (!p.kind().allows(account.balance)) {
                    throw p.kind() == AccountKind.BORROWED
                            ? new LedgerInvariantException(p.owner() + " would give back more " + p.asset() + " than borrowed")
                            : new InsufficientFundsException(p.owner(), p.asset());
                }
                lines.add(new Object[]{entryId, account.id, p.amount()});
            }
        });

        // 3. Write. Each of these is one message to MySQL, however many rows it is (rewriteBatchedStatements).
        batches.batchUpdate("INSERT INTO postings (entry_id, account_id, amount) VALUES (?, ?, ?)", lines);
        batches.batchUpdate("UPDATE accounts SET balance = ? WHERE id = ?",
                accounts.values().stream().map(a -> new Object[]{a.balance, a.id}).toList());
    }

    /**
     * Locks ALWAYS IN ASCENDING ID ORDER. If transaction A locked account 5 then 9 while B locked 9 then 5, each would
     * wait for the other forever: a deadlock. A global lock order prevents that.
     * One exception: accounts created just now are already locked, in the order of their keys. Two first orders of a new
     * trader can still deadlock there; LedgerService retries the one MySQL rolls back.
     */
    private Map<AccountKey, Account> lockAccounts(SortedSet<AccountKey> keys) {
        Map<Long, AccountKey> byId = find(keys, "");
        Set<AccountKey> known = new HashSet<>(byId.values());
        List<AccountKey> missing = keys.stream().filter(k -> !known.contains(k)).toList();
        if (!missing.isEmpty()) {
            byId.putAll(create(missing));
        }
        Map<AccountKey, Account> accounts = new HashMap<>();
        jdbc.sql("SELECT id, balance FROM accounts WHERE id IN (:ids) ORDER BY id FOR UPDATE")
                .param("ids", byId.keySet())
                .query((rs, n) -> accounts.put(byId.get(rs.getLong("id")), new Account(rs.getLong("id"), rs.getLong("balance"))))
                .list();
        return accounts;
    }

    /**
     * The re-read after the INSERT MUST be a LOCKING read (FOR SHARE). Under REPEATABLE READ, a plain SELECT reads
     * this transaction's snapshot, taken at its first read. If a concurrent transaction created the account after
     * that, our INSERT hits the duplicate and does nothing, and a plain SELECT would STILL not see the row.
     * Locking reads always see the latest committed version. (Found by the live stress test; see
     * LedgerServiceTest.accountCreatedByAConcurrentTransactionIsStillFound.)
     */
    private Map<Long, AccountKey> create(List<AccountKey> keys) {
        batches.batchUpdate("INSERT INTO accounts (owner, asset, kind) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE id = id",
                keys.stream().map(k -> new Object[]{k.owner(), k.asset(), k.kind().name()}).toList());
        Map<Long, AccountKey> created = find(keys, " FOR SHARE");
        if (created.size() != keys.size()) {
            throw new LedgerInvariantException("accounts " + keys + " missing right after insert");
        }
        return created;
    }

    private Map<Long, AccountKey> find(Collection<AccountKey> keys, String lockClause) {
        Map<Long, AccountKey> found = new HashMap<>();
        jdbc.sql("SELECT id, owner, asset, kind FROM accounts WHERE (owner, asset, kind) IN (:keys)" + lockClause)
                .param("keys", keys.stream().map(k -> new Object[]{k.owner(), k.asset(), k.kind().name()}).toList())
                .query((rs, n) -> found.put(rs.getLong("id"), new AccountKey(rs.getString("owner"), rs.getString("asset"),
                        AccountKind.valueOf(rs.getString("kind"))))).list();
        return found;
    }

    /**
     * Claims a reference WITHOUT moving any value: a tombstone that says "this will never happen".
     *
     * @return true if claimed now, false if the reference already exists
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claim(String reference, EntryType type) {
        try {
            jdbc.sql("INSERT INTO journal_entries (reference, entry_type) VALUES (:ref, :type)")
                    .param("ref", reference).param("type", type.name()).update();
            return true;
        } catch (DuplicateKeyException taken) {
            return false;
        }
    }

    /** Money is never created or destroyed: the amounts of each asset in an entry must sum to zero. */
    private static void requireBalanced(String reference, EntryType type, List<Posting> postings) {
        if (postings.isEmpty() && type != EntryType.NOTE) {
            throw new IllegalArgumentException("entry " + reference + " has no postings");
        }
        Map<String, Long> sums = postings.stream()
                .collect(Collectors.groupingBy(Posting::asset, Collectors.summingLong(Posting::amount)));
        sums.forEach((asset, sum) -> {
            if (sum != 0) {
                throw new IllegalArgumentException("entry " + reference + " is unbalanced for " + asset + ": " + sum);
            }
        });
    }

    public enum EntryType {
        DEPOSIT, HOLD, SETTLE, RELEASE, VOID,
        /** One thing for another at an agreed price, without the order book (options). */
        EXCHANGE,
        /** An option has expired and is paid out. */
        REDEEM,
        /** Happened, but moved nothing: an order to buy back borrowed shares, or the end of one. */
        NOTE
    }
}
