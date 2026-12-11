package com.stocks.contracts;

import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MessageCodecTest {

    @Test
    void commandsRoundTripWithALogicalTypeName() {
        NewOrder order = new NewOrder(7, "TCS", Side.BUY, OrderType.LIMIT, 350_000, 10);
        String json = MessageCodec.encode(order);

        assertTrue(json.contains("\"command\":\"NEW\""), json);
        assertFalse(json.contains("com.stocks"), "Java class names must not leak into the wire format");
        assertEquals(order, MessageCodec.decodeCommand(json));

        CancelOrder cancel = new CancelOrder(7, "TCS");
        assertEquals(cancel, MessageCodec.decodeCommand(MessageCodec.encode(cancel)));
    }

    @Test
    void eventsRoundTrip() {
        EngineEvent trade = new TradeExecuted("TCS-1", "TCS", 1, "TCS-1", 350_000, 4, 2, 1, Side.BUY, 0, 6);
        EngineEvent update = new OrderUpdated("TCS-2", "TCS", 2, 2, OrderState.FILLED, 0, 0, null);

        assertEquals(trade, MessageCodec.decodeEvent(MessageCodec.encode(trade)));
        assertEquals(update, MessageCodec.decodeEvent(MessageCodec.encode(update)));
    }

    @Test
    void unknownFieldsFromANewerProducerAreIgnored() {
        String fromTheFuture = """
                {"command":"CANCEL","orderId":7,"symbol":"TCS","clientTag":"added-in-v2"}""";
        assertEquals(new CancelOrder(7, "TCS"), MessageCodec.decodeCommand(fromTheFuture));
    }
}
