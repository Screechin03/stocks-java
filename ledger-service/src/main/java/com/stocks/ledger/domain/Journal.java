package com.stocks.ledger.domain;

import com.stocks.ledger.domain.LedgerExceptions.InsufficientFundsException;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import com.stocks.ledger.domain.Posting.AccountKey;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The ONE way value moves in this system: {@link #post}. Every deposit, hold, settlement and release goes through it.
 * Having a single choke point is what lets us state the ledger's guarantees with confidence.
 */
@Repository
public class Journal {

    private final JdbcClient jdbc;

    public Journal(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
        requireBalanced(reference, postings);

        // 1. Claim the reference. The UNIQUE constraint makes a second attempt fail: that's our idempotency check.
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

        // 2. Find (or create) every account involved.
        Map<AccountKey, Long> accountIds = new LinkedHashMap<>();
        for (Posting p : postings) {
            accountIds.computeIfAbsent(p.account(), this::accountId);
        }

        // 3. Lock all of them, ALWAYS IN ASCENDING ID ORDER. If transaction A locked account 5 then 9 while B locked
        //    9 then 5, each would wait for the other forever: a deadlock. A global lock order prevents that.
        //    One exception: accounts created just now in step 2 are already locked, in creation order. Two first
        //    orders of a new trader can still deadlock there; LedgerService retries the one MySQL rolls back.
        jdbc.sql("SELECT id FROM accounts WHERE id IN (:ids) ORDER BY id FOR UPDATE")
                .param("ids", accountIds.values().stream().distinct().sorted().toList())
                .query(Long.class).list();

        // 4. Apply each posting with a CONDITIONAL update: it only succeeds if the balance stays non-negative.
        //    0 rows updated = not enough money. This one statement is what prevents double spending.
        for (Posting p : postings) {
            long accountId = accountIds.get(p.account());
            int updated = jdbc.sql("""
                            UPDATE accounts SET balance = balance + :amount
                            WHERE id = :id AND (kind = 'EXTERNAL' OR balance + :amount >= 0)""")
                    .param("amount", p.amount()).param("id", accountId)
                    .update();
            if (updated == 0) {
                throw new InsufficientFundsException(p.owner(), p.asset());
            }
            jdbc.sql("INSERT INTO postings (entry_id, account_id, amount) VALUES (:entry, :account, :amount)")
                    .param("entry", entryId).param("account", accountId).param("amount", p.amount())
                    .update();
        }
        return true;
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

    public boolean exists(String reference) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entries WHERE reference = :ref")
                .param("ref", reference).query(Long.class).single() > 0;
    }

    /** Money is never created or destroyed: the amounts of each asset in an entry must sum to zero. */
    private static void requireBalanced(String reference, List<Posting> postings) {
        if (postings.isEmpty()) {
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

    /**
     * Plain SELECT first (no lock, fast path); INSERT only the first time an account is needed.
     *
     * The re-read after the INSERT MUST be a LOCKING read (FOR SHARE). Under REPEATABLE READ, a plain SELECT reads
     * this transaction's snapshot, taken at its first read. If a concurrent transaction created the account after
     * that, our INSERT hits the duplicate and does nothing, and a plain SELECT would STILL not see the row.
     * Locking reads always see the latest committed version. (Found by the live stress test; see
     * LedgerServiceTest.accountCreatedByAConcurrentTransactionIsStillFound.)
     */
    private long accountId(AccountKey key) {
        return findAccountId(key, "").orElseGet(() -> {
            jdbc.sql("""
                            INSERT INTO accounts (owner, asset, kind) VALUES (:owner, :asset, :kind)
                            ON DUPLICATE KEY UPDATE id = id""")
                    .param("owner", key.owner()).param("asset", key.asset()).param("kind", key.kind().name())
                    .update();
            return findAccountId(key, " FOR SHARE").orElseThrow(
                    () -> new LedgerInvariantException("account " + key + " missing right after insert"));
        });
    }

    private java.util.Optional<Long> findAccountId(AccountKey key, String lockClause) {
        return jdbc.sql("SELECT id FROM accounts WHERE owner = :owner AND asset = :asset AND kind = :kind" + lockClause)
                .param("owner", key.owner()).param("asset", key.asset()).param("kind", key.kind().name())
                .query(Long.class).optional();
    }

    public enum EntryType {
        DEPOSIT, HOLD, SETTLE, RELEASE, VOID
    }
}
