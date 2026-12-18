package com.stocks.marketdata;

import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

/**
 * Builds candles from the trades in Kafka. No database: on startup we rewind a few hours and replay, the same trick
 * the engine uses. The log is the truth; candles are just a view of it.
 *
 * Note the RANDOM consumer group. In one shared group, Kafka would split the partitions between our instances and
 * each would only know some symbols. Every instance needs all trades, so every instance is its own group.
 */
@Component
class TradeFeed implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(TradeFeed.class);

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final Markets markets;
    private final Duration history;

    TradeFeed(Markets markets, @Value("${market.history}") Duration history) {
        this.markets = markets;
        this.history = history;
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        // Far enough for the charts AND for today's high, low and volume, which need every trade since midnight.
        // A bit more than that, to meet yesterday's last price.
        Instant midnight = LocalDate.now(INDIA).atStartOfDay(INDIA).toInstant();
        Instant from = midnight.minus(history);
        callback.seekToTimestamp(assignments.keySet(), from.toEpochMilli());
        log.info("replaying trades since {} from {}", from, assignments.keySet());
    }

    @KafkaListener(topics = Topics.EXECUTIONS, groupId = "market-data-#{T(java.util.UUID).randomUUID()}")
    void onEvent(ConsumerRecord<String, String> record) {
        Object event;
        try {
            event = MessageCodec.decodeEvent(record.value());
        } catch (RuntimeException unreadable) {
            log.warn("skipping unreadable event at {}-{}", record.partition(), record.offset());
            return; // a missing dot on a chart is fine. The ledger, reading the same event, must not be this relaxed.
        }
        if (event instanceof TradeExecuted t) {
            // record.timestamp(), not now(): a replayed trade belongs in the candle of when it HAPPENED
            markets.findOrCreate(t.symbol()).onTrade(t.sequence(), record.timestamp(), t.pricePaise(), t.quantity(),
                    t.aggressorSide().name());
        }
    }
}
