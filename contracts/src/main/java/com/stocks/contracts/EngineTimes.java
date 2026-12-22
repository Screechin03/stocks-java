package com.stocks.contracts;

import java.nio.ByteBuffer;

/**
 * How long the engine needed, sent along as a Kafka HEADER of its events.
 *
 * Why not a field of EngineEvent? Because an event must be a pure function of the commands: the same commands give the
 * same events, byte for byte, also when they are replayed next year. A measured time is different on every run. So it
 * travels beside the event, like a postmark on an envelope.
 *
 * @param receivedAtMicros when the engine got the command, microseconds since 1970
 * @param handledInNanos   how long matching it took
 */
public record EngineTimes(long receivedAtMicros, long handledInNanos) {

    public static final String HEADER = "engine-times";

    public byte[] toBytes() {
        return ByteBuffer.allocate(16).putLong(receivedAtMicros).putLong(handledInNanos).array();
    }

    public static EngineTimes fromBytes(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new EngineTimes(buffer.getLong(), buffer.getLong());
    }
}
