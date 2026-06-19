package com.securebank.transaction.event;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Publishes {@link TransactionCompletedEvent} to Kafka.
 *
 * <p><b>Publish-AFTER-commit</b> (a lightweight transactional-outbox-style guarantee):
 * the saga raises a Spring application event inside the DB transaction, but this listener
 * fires on {@link TransactionPhase#AFTER_COMMIT}. So we only ever put an event on Kafka
 * for a transfer that actually persisted — no "ghost" notifications if the commit rolls
 * back. The Kafka message key is the transaction reference, giving per-transfer ordering
 * and natural log compaction.
 */
@Slf4j
@Component
public class TransactionEventPublisher {

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final String topic;

    public TransactionEventPublisher(KafkaTemplate<String, Object> kafkaTemplate,
                                     @Value("${securebank.kafka.transactions-topic:securebank.transactions}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.topic = topic;
    }

    /**
     * Fires only after the saga's DB transaction commits successfully.
     * Keyed by reference so all events for one transfer land on the same partition.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTransactionCompleted(TransactionCompletedEvent event) {
        kafkaTemplate.send(topic, event.reference(), event)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        // Best-effort: the money already moved & committed. We log loudly;
                        // a real system would reconcile via an outbox table + replayer.
                        log.error("Failed to publish TransactionCompleted ref={} to topic {}",
                                event.reference(), topic, ex);
                    } else {
                        log.info("Published TransactionCompleted ref={} to topic {}",
                                event.reference(), topic);
                    }
                });
    }
}
