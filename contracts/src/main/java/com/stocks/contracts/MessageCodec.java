package com.stocks.contracts;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON encoding for every Kafka message. Both sides use this exact class, so the format can't drift.
 *
 * Why plain JSON strings and not Spring Kafka's JsonSerializer? That serializer puts the Java class name in a
 * message header by default, which couples every consumer to the producer's package names.
 */
public final class MessageCodec {

    private static final JsonMapper JSON = JsonMapper.builder()
            // Schema evolution: an old consumer must tolerate fields added by a newer producer.
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private MessageCodec() {
    }

    public static String encode(OrderCommand command) {
        return JSON.writerFor(OrderCommand.class).writeValueAsString(command);
    }

    public static String encode(EngineEvent event) {
        return JSON.writerFor(EngineEvent.class).writeValueAsString(event);
    }

    public static String encode(FillRecorded fill) {
        return JSON.writeValueAsString(fill);
    }

    public static String encode(ShortChanged change) {
        return JSON.writeValueAsString(change);
    }

    public static ShortChanged decodeShort(String json) {
        return JSON.readValue(json, ShortChanged.class);
    }

    public static FillRecorded decodeFill(String json) {
        return JSON.readValue(json, FillRecorded.class);
    }

    public static OrderCommand decodeCommand(String json) {
        return JSON.readValue(json, OrderCommand.class);
    }

    public static EngineEvent decodeEvent(String json) {
        return JSON.readValue(json, EngineEvent.class);
    }
}
