package com.stocks.order.messaging;

import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.Topics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publishes commands to the "orders" topic.
 *
 * KEY = SYMBOL is the most important line in this phase. Kafka sends all messages with the same key to the same
 * partition, and a partition is strictly ordered and read by exactly one engine thread. So every order for TCS
 * is processed in the exact order it was accepted, and a cancel can never overtake the order it cancels.
 *
 * We WAIT for the broker's acknowledgement (acks=all: written to all in-sync replicas) before telling the client
 * "202 Accepted". Without waiting, we could say "accepted" for an order Kafka never stored.
 */
@Component
public class KafkaEngineGateway implements EngineGateway {

    private final KafkaTemplate<String, String> kafka;

    public KafkaEngineGateway(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void submit(NewOrder command) {
        publish(command);
    }

    @Override
    public void cancel(CancelOrder command) {
        publish(command);
    }

    private void publish(OrderCommand command) {
        try {
            // Longer than the producer's delivery.timeout.ms, so the send always finishes as success OR failure.
            kafka.send(Topics.ORDERS, command.symbol(), MessageCodec.encode(command)).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EngineUnavailableException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new EngineUnavailableException(e);
        }
    }
}
