package com.securebank.transaction;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the SecureBank transaction-service.
 *
 * <p>This service is the SAGA orchestrator for money movement. It runs:
 * <ul>
 *   <li>a gRPC server exposing {@code TransactionService} (Transfer / GetTransaction);</li>
 *   <li>gRPC clients of account-service (Debit/Credit) and fraud-service (Score);</li>
 *   <li>a REST surface for the gateway;</li>
 *   <li>a Kafka producer that publishes {@code TransactionCompleted}.</li>
 * </ul>
 *
 * <p>Virtual threads are enabled in application.yml
 * ({@code spring.threads.virtual.enabled=true}) so each blocking gRPC/JDBC call in a
 * saga gets a cheap carrier-thread-friendly virtual thread (Java 21).
 */
@SpringBootApplication
public class TransactionServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(TransactionServiceApplication.class, args);
    }
}
