# transaction-service — design & how-to

The **money-movement saga orchestrator**. It is a gRPC **server** for
`TransactionService` and a gRPC **client** of `AccountService` and `FraudService`. It
owns the Postgres schema `ledger` and publishes `TransactionCompleted` to the Kafka topic
`securebank.transactions`.

- HTTP: `8083` · gRPC: `9093` · DB schema: `ledger`
- Root package: `com.securebank.transaction`

## Why a saga?

A transfer touches three independently-owned services (fraud, account ×2 calls, this
ledger) across separate databases. There is **no distributed ACID transaction**. Instead
we use an **orchestrated saga**: a central coordinator
(`TransferSagaOrchestrator`) drives ordered local steps and, if a later step fails, runs
a **compensating action** to semantically undo the earlier one.

## Transfer saga — happy path + compensation

```mermaid
sequenceDiagram
    autonumber
    participant FE as Frontend (mfe-payments)
    participant GW as api-gateway
    participant TX as transaction-service<br/>(saga orchestrator)
    participant FR as fraud-service (gRPC)
    participant AC as account-service (gRPC)
    participant DB as ledger DB
    participant K as Kafka<br/>securebank.transactions

    FE->>GW: POST /api/transactions/transfer
    GW->>TX: POST /api/transactions/transfer<br/>(X-User-Id trusted header)

    Note over TX: reference = TXN-<uuid><br/>(idempotency key)

    TX->>FR: Score(from,to,amount,customer)
    FR-->>TX: ScoreResult{score, decision}
    alt decision == BLOCK
        TX->>DB: save REJECTED (FRAUD_BLOCK)
        TX-->>GW: 422 REJECTED
    else ALLOW / REVIEW
        TX->>AC: Debit(source, amount, ref)
        AC-->>TX: BalanceChangeResult{applied}
        alt not applied (INSUFFICIENT_FUNDS)
            TX->>DB: save REJECTED (reason)
            TX-->>GW: 422 REJECTED
        else applied
            TX->>AC: Credit(dest, amount, ref)
            alt credit OK
                AC-->>TX: applied=true
                TX->>DB: save COMPLETED + 2 ledger legs (DEBIT/CREDIT)
                Note over TX,K: publish AFTER commit
                TX->>K: TransactionCompleted (key = ref)
                TX-->>GW: 201 COMPLETED
            else credit FAILS (decline or error)
                Note over TX,AC: SAGA COMPENSATION
                TX->>AC: Credit(source, amount, ref+"-comp")
                AC-->>TX: refund applied
                TX->>DB: save FAILED (reason)
                TX-->>GW: 502 FAILED
            end
        end
    end
```

## Design patterns used

| Pattern | Where | Why |
|---|---|---|
| **Saga (orchestration)** | `TransferSagaOrchestrator` | coordinate a multi-service transaction without 2PC; compensate on partial failure |
| **Compensating transaction** | `compensate(...)` | the credit-back (`ref+"-comp"`) semantically undoes the debit when the destination credit fails |
| **Idempotency key** | the transaction `reference` passed as `transaction_ref` to Debit/Credit | a retry (ours or Resilience4j's) never double-applies a balance change; compensation uses a distinct `-comp` key |
| **Circuit Breaker + Retry** | `FraudClient`, `AccountClient` (Resilience4j) | absorb transient downstream blips; stop hammering a failing dependency |
| **Adapter / Anti-corruption layer** | the two gRPC client wrappers | keep generated stubs out of the saga; expose a small intention-revealing API |
| **Adapter (inbound)** | `TransactionController`, `TransactionGrpcService` | REST and gRPC are thin translators over the same saga |
| **Transactional outbox (lightweight)** | `@TransactionalEventListener(AFTER_COMMIT)` in `TransactionEventPublisher` | only emit the Kafka event for transfers that actually committed |
| **CQRS-lite** | `TransactionQueryService` vs. the saga writers | reads are separated from the write-side saga |
| **DTO ≠ entity** | `dto/*` vs `domain/*` | entities never leak over the wire |

> Note: a Strategy/Template-Method split for fraud scoring lives in **fraud-service**;
> here fraud is a single remote `Score` call, so this service does not re-implement it.

## Idempotency & consistency notes

- `reference` is unique in the DB and is the idempotency key downstream. Because
  account-service's Debit/Credit are idempotent on it, the Resilience4j **retry** is safe.
- The orchestrator method is **not** wrapped in a DB transaction — we never hold a JDBC
  connection across remote gRPC calls. The DB write is one short transaction after the
  money has moved.
- If the **compensating credit itself fails**, the transaction is still recorded `FAILED`
  with a `COMPENSATION_FAILED` reason for a reconciliation job to settle — the known
  "stuck saga" edge.

## Running locally

Prereqs: Postgres (`securebank`/`securebank`, DB `securebank`), Kafka on `localhost:29092`,
and account-service (`:9092`) + fraud-service (`:9094`) reachable over gRPC.

```bash
mvn -DskipTests package
java -jar target/securebank-transaction-service-1.0.0.jar
# REST:    http://localhost:8083/swagger-ui.html
# gRPC:    localhost:9093
# metrics: http://localhost:8083/actuator/prometheus
```

Docker profile (service-name hostnames):

```bash
docker build -t securebank/transaction-service:1.0.0 .
docker run -e SPRING_PROFILES_ACTIVE=docker -p 8083:8083 -p 9093:9093 \
  securebank/transaction-service:1.0.0
```

## REST surface (via gateway)

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/transactions/transfer` | run the Transfer saga |
| GET  | `/api/transactions/{reference}` | fetch one transaction |
| GET  | `/api/accounts/{id}/transactions` | account history from this ledger |
