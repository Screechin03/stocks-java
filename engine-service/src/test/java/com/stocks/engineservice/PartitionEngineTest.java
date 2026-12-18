package com.stocks.engineservice;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Commands in, events out. No Spring, no Kafka. */
class PartitionEngineTest {

    private final PartitionEngine engine = new PartitionEngine();

    private static NewOrder limit(long id, Side side, long price, long qty) {
        return new NewOrder(id, "TCS", side, OrderType.LIMIT, price, qty);
    }

    @Test
    void restingOrderProducesOneOpenEvent() {
        List<EngineEvent> events = engine.handle(limit(1, Side.BUY, 10_000, 5));

        OrderUpdated open = (OrderUpdated) events.getFirst();
        assertEquals(1, events.size());
        assertEquals(OrderState.OPEN, open.state());
        assertEquals(5, open.remainingQuantity());
        assertEquals("TCS-1", open.eventId());
        assertEquals(1, open.sequence());
    }

    @Test
    void quizScenarioProducesTradesThenTheIncomingOrdersFinalState() {
        engine.handle(limit(1, Side.BUY, 10_000, 5));       // A: seq 1
        engine.handle(limit(2, Side.BUY, 10_000, 3));       // B: seq 2
        engine.handle(limit(3, Side.BUY, 9_900, 10));       // C: seq 3

        List<EngineEvent> events = engine.handle(new NewOrder(10, "TCS", Side.SELL, OrderType.MARKET, 0, 7));

        assertEquals(3, events.size());
        TradeExecuted first = (TradeExecuted) events.get(0);
        TradeExecuted second = (TradeExecuted) events.get(1);
        OrderUpdated done = (OrderUpdated) events.get(2);

        assertEquals(1, first.buyOrderId());
        assertEquals(0, first.buyRemaining(), "A fully filled");
        assertEquals(2, second.buyOrderId());
        assertEquals(1, second.buyRemaining(), "B has 1 left: this is how B learns it was partly filled");
        assertEquals(OrderState.FILLED, done.state());
        assertEquals(List.of(4L, 5L, 6L), events.stream().map(EngineEvent::sequence).toList(),
                "sequence numbers continue per symbol, one per event");
    }

    @Test
    void marketOrderWithoutLiquidityExpiresAndReleasesTheRest() {
        engine.handle(limit(1, Side.SELL, 10_000, 2));

        List<EngineEvent> events = engine.handle(new NewOrder(2, "TCS", Side.BUY, OrderType.MARKET, 0, 5));

        OrderUpdated expired = (OrderUpdated) events.getLast();
        assertEquals(OrderState.EXPIRED, expired.state());
        assertEquals(3, expired.releasedQuantity(), "the ledger must release the hold on the 3 that never traded");
    }

    @Test
    void invalidCommandBecomesARejectedEventNotAnException() {
        List<EngineEvent> events = engine.handle(limit(1, Side.BUY, 10_000, 0));

        OrderUpdated rejected = (OrderUpdated) events.getFirst();
        assertEquals(OrderState.REJECTED, rejected.state());
        assertNotNull(rejected.reason());
    }

    @Test
    void cancelPublishesReleasedQuantityAndUnknownCancelPublishesNothing() {
        engine.handle(limit(1, Side.BUY, 10_000, 5));

        OrderUpdated cancelled = (OrderUpdated) engine.handle(new CancelOrder(1, "TCS")).getFirst();
        assertEquals(OrderState.CANCELLED, cancelled.state());
        assertEquals(5, cancelled.releasedQuantity());

        assertTrue(engine.handle(new CancelOrder(1, "TCS")).isEmpty());
        assertTrue(engine.handle(new CancelOrder(99, "TCS")).isEmpty());
    }

    @Test
    void duplicateNewOrderIsIgnoredEvenAfterItFilled() {
        engine.handle(limit(1, Side.SELL, 10_000, 5));
        NewOrder buy = limit(2, Side.BUY, 10_000, 5);
        assertEquals(2, engine.handle(buy).size(), "trade + FILLED");
        engine.handle(limit(3, Side.SELL, 10_000, 5));       // fresh liquidity a duplicate could wrongly hit

        assertTrue(engine.handle(buy).isEmpty(), "the outbox re-sent it: must not trade twice");
        assertEquals(5, engine.snapshot("TCS", 10).asks().getFirst().quantity());
    }

    @Test
    void replayingTheSameCommandsProducesIdenticalEvents() {
        List<OrderCommand> commands = List.of(
                limit(1, Side.BUY, 10_000, 5), limit(2, Side.SELL, 10_100, 5),
                limit(3, Side.SELL, 10_000, 8), new CancelOrder(2, "TCS"),
                new NewOrder(4, "TCS", Side.BUY, OrderType.MARKET, 0, 10));

        List<EngineEvent> firstRun = new ArrayList<>();
        commands.forEach(c -> firstRun.addAll(engine.handle(c)));
        PartitionEngine rebuilt = new PartitionEngine();
        List<EngineEvent> replay = new ArrayList<>();
        commands.forEach(c -> replay.addAll(rebuilt.handle(c)));

        assertEquals(firstRun, replay, "same IDs, same sequences, same everything: this is why replay is safe");
        assertEquals(engine.snapshot("TCS", 10), rebuilt.snapshot("TCS", 10));
    }
}
