package com.stocks.ledger.domain;

import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.ledger.domain.LedgerService.Balance;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * One trader's holdings with average cost and realised profit, derived from their fills.
 *
 * Derived, not stored: we replay the trader's fills in order. That is simple and always right, but costs
 * O(number of fills) per call. When that hurts, keep a running `positions` row updated inside settle() instead.
 */
@Service
public class Portfolio {

    private static final int RECENT_FILLS = 30;

    private final LedgerService ledger;
    private final ShortRepository shorts;
    private final JdbcClient jdbc;

    public Portfolio(LedgerService ledger, ShortRepository shorts, JdbcClient jdbc) {
        this.shorts = shorts;
        this.ledger = ledger;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true) // one snapshot: balances and fills can't disagree with each other
    public View of(String owner) {
        long cashAvailable = 0;
        long cashHeld = 0;
        long cashMargin = 0;
        Map<String, Balance> shares = new TreeMap<>();
        for (Balance b : ledger.balances(owner)) {
            if (b.asset().equals(Hold.CASH)) {
                cashAvailable = b.available();
                cashHeld = b.held();
                cashMargin = b.margin();
            } else {
                shares.put(b.asset(), b);
            }
        }

        List<Fill> fills = fillsOf(owner);
        Map<String, CostBasis> costs = new TreeMap<>();
        Map<String, Proceeds> proceeds = new TreeMap<>();
        fills.forEach(f -> {
            if (f.purpose() == Purpose.NORMAL) costs.computeIfAbsent(f.symbol(), s -> new CostBasis()).apply(f);
            else proceeds.computeIfAbsent(f.symbol(), s -> new Proceeds()).apply(f);
        });

        Map<String, ShortPosition> borrowed = shorts.of(owner).stream()
                .collect(Collectors.toMap(ShortPosition::symbol, Function.identity()));

        List<Position> positions = new ArrayList<>();
        long realised = 0;
        for (Map.Entry<String, CostBasis> e : costs.entrySet()) {
            CostBasis cost = e.getValue();
            realised += cost.realised;
            Balance b = shares.getOrDefault(e.getKey(), new Balance(e.getKey(), 0, 0));
            // Borrowed, but in an open order to sell them: held, and still not theirs.
            long lent = b.borrowed() - (borrowed.containsKey(e.getKey()) ? borrowed.get(e.getKey()).quantity() : 0);
            long held = b.held() - lent;
            if (b.available() + held > 0) {
                positions.add(new Position(e.getKey(), b.available(), held, cost.cost));
            }
        }
        realised += proceeds.values().stream().mapToLong(p -> p.realised).sum();
        List<Short> owed = borrowed.values().stream().sorted(Comparator.comparing(ShortPosition::symbol))
                .map(s -> new Short(s.symbol(), s.quantity(), s.closing(), proceeds.get(s.symbol()).left, s.collateral(), s.limitPaise()))
                .toList();
        List<Fill> recent = fills.reversed().stream().limit(RECENT_FILLS).toList();
        return new View(owner, cashAvailable, cashHeld, cashMargin, realised, positions, owed, recent);
    }

    private List<Fill> fillsOf(String owner) {
        return jdbc.sql("""
                        SELECT trade_id, order_id, symbol, side, purpose, quantity, price_paise, created_at
                        FROM fills WHERE owner = :owner ORDER BY id""")
                .param("owner", owner)
                .query((rs, n) -> new Fill(rs.getString("trade_id"), rs.getLong("order_id"), rs.getString("symbol"),
                        Side.valueOf(rs.getString("side")), Purpose.valueOf(rs.getString("purpose")), rs.getLong("quantity"), rs.getLong("price_paise"),
                        rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
    }

    /** Average-cost accounting: buys add cost; a sell removes its proportional share of it and realises the rest. */
    static final class CostBasis {
        long quantity;
        long cost;
        long realised;

        void apply(Fill f) {
            long value = Math.multiplyExact(f.quantity(), f.pricePaise());
            if (f.side() == Side.BUY) {
                quantity += f.quantity();
                cost += value;
                return;
            }
            long tracked = Math.min(f.quantity(), quantity); // shares that were deposited, not bought, have no cost
            long removed = quantity == 0 ? 0 : Math.round((double) cost * tracked / quantity);
            quantity -= tracked;
            cost -= removed;
            realised += value - removed;
        }
    }

    /** The mirror image for borrowed shares: first comes the money, and giving shares back costs some of it. */
    static final class Proceeds {
        long quantity;
        long left;
        long realised;

        void apply(Fill f) {
            long value = Math.multiplyExact(f.quantity(), f.pricePaise());
            if (f.side() == Side.SELL) {
                quantity += f.quantity();
                left += value;
                return;
            }
            long removed = Math.round((double) left * f.quantity() / quantity);
            quantity -= f.quantity();
            left -= removed;
            realised += removed - value;
        }
    }

    /** Amounts in paise. */
    public record View(String trader, long cashAvailable, long cashHeld, long cashMargin, long realisedPnl,
                       List<Position> positions, List<Short> shorts, List<Fill> recentFills) {
    }

    /**
     * Borrowed and sold.
     *
     * @param closing    of those: being bought back right now
     * @param proceeds   total paise received for them; average price = proceeds / quantity
     * @param collateral the proceeds plus the deposit, locked until the shares are back
     * @param limitPaise at this price the exchange buys them back on its own
     */
    public record Short(String symbol, long quantity, long closing, long proceeds, long collateral, long limitPaise) {
    }

    /** @param cost total paise paid for the shares still held; average price = cost / (available + held) */
    public record Position(String symbol, long available, long held, long cost) {
    }

    public record Fill(String tradeId, long orderId, String symbol, Side side, Purpose purpose, long quantity, long pricePaise,
                       Instant at) {
    }
}
