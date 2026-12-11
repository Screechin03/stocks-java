package com.stocks.engineservice;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.stereotype.Component;

/**
 * A custom actuator health check: the engine is only healthy if it is actually consuming orders.
 * Shows up in /actuator/health as "engine". An orchestrator (Docker, Kubernetes) restarts a DOWN service.
 */
@Component("engine")
public class EngineHealth implements HealthIndicator {

    private final KafkaListenerEndpointRegistry registry;

    public EngineHealth(KafkaListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    @Override
    public Health health() {
        MessageListenerContainer container = registry.getListenerContainer(OrderCommandListener.LISTENER_ID);
        if (container == null || !container.isRunning()) {
            return Health.down().withDetail("reason", "order consumer is stopped; restart to rebuild books").build();
        }
        // TopicPartition has no JSON-friendly getters, so render it as "orders-2"
        return Health.up()
                .withDetail("assignedPartitions", container.getAssignedPartitions().stream().map(Object::toString).sorted().toList())
                .build();
    }
}
