package com.stocks.engineservice;

import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.event.ConsumerStoppedEvent;
import org.springframework.kafka.event.ConsumerStoppedEvent.Reason;
import org.springframework.kafka.listener.AfterRollbackProcessor;
import org.springframework.kafka.listener.ContainerProperties.EOSMode;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * What happens when a batch could not be committed, for whatever reason: the books are thrown away and built again.
 *
 * Kafka's transaction covers the events and the offset. It does NOT cover our memory. After a failed commit the books
 * contain orders whose events nobody will ever see. Going on would lose them for good, and trying the same batch again
 * would not help either: the engine has seen those orders and ignores them as duplicates. (Both really happened, when
 * the laptop went to sleep during a transaction and Kafka aborted it.)
 *
 * So there is one way to recover from everything, and it is the way we start every day: newest snapshot, replay up to
 * the committed offset, go on from there. "Crash-only" design: a path that is used daily is a path that works.
 */
@Component
class StartOver implements AfterRollbackProcessor<Object, Object> {

    private static final Logger log = LoggerFactory.getLogger(StartOver.class);

    /** Looked up late: Kafka's listener setup needs this bean, and this bean needs Kafka's listener setup. */
    private final ObjectProvider<OrderCommandListener> engines;
    private final ObjectProvider<KafkaListenerEndpointRegistry> registry;
    private final Duration pause;
    private final AtomicBoolean asked = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("start-over").daemon().factory());

    StartOver(ObjectProvider<OrderCommandListener> engines, ObjectProvider<KafkaListenerEndpointRegistry> registry,
              @Value("${engine.restart-pause}") Duration pause) {
        this.engines = engines;
        this.registry = registry;
        this.pause = pause;
    }

    /** The listener threw, or the commit failed. Runs on the consumer thread, before it can ask for the next batch. */
    @Override
    public void process(List<ConsumerRecord<Object, Object>> records, Consumer<Object, Object> consumer,
                        MessageListenerContainer container, Exception failure, boolean recoverable, EOSMode mode) {
        records.stream().map(ConsumerRecord::partition).distinct().forEach(engines.getObject()::distrust);
        ask(failure.toString());
    }

    /** A consumer thread ended by itself, e.g. because Kafka had "fenced" it (see KafkaConfig), or rebuilding failed. */
    @EventListener
    void onStopped(ConsumerStoppedEvent event) {
        if (event.getReason() != Reason.NORMAL) {
            ask("a consumer stopped: " + event.getReason());
        }
    }

    private void ask(String why) {
        if (!asked.compareAndSet(false, true)) {
            return; // three consumers can fail at once, and one restart is enough for all of them
        }
        log.error("the books can't be trusted any more, building them again. Reason: {}", why);
        worker.execute(() -> {
            MessageListenerContainer container = registry.getObject().getListenerContainer(OrderCommandListener.LISTENER_ID);
            container.stop(); // waits for the consumer threads
            try {
                Thread.sleep(pause); // if the cause is still there (Kafka down), don't spin
            } catch (InterruptedException shutdown) {
                Thread.currentThread().interrupt();
                return;
            }
            asked.set(false); // before the start: if that fails, we want to hear about it
            container.start();
        });
    }

    @PreDestroy
    void close() {
        worker.shutdownNow();
    }
}
