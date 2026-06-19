# securebank-transaction-service

The **money-movement saga orchestrator** for the SecureBank microservices platform.

- gRPC **server**: `TransactionService` (`Transfer`, `GetTransaction`) on port **9093**
- gRPC **client**: `AccountService.Debit/Credit` (account-service `:9092`) and
  `FraudService.Score` (fraud-service `:9094`)
- REST surface for the gateway on port **8083**
- Owns Postgres schema **`ledger`** (Flyway-managed; double-entry)
- Kafka **producer** → topic `securebank.transactions` (`TransactionCompleted`)
- Root package `com.securebank.transaction`

See **[docs/transaction-service.md](docs/transaction-service.md)** for the saga sequence
diagram (incl. the compensation path) and the design-pattern catalogue.

## What it does — the Transfer saga

1. **Fraud score** via `FraudService.Score`. If `decision == BLOCK` → `REJECTED`, stop.
2. **Debit** the source via `AccountService.Debit(reference)`. If not applied
   (e.g. `INSUFFICIENT_FUNDS`) → `REJECTED`, stop.
3. **Credit** the destination via `AccountService.Credit(reference)`. If it fails →
   **compensate**: `Credit(source, reference + "-comp")` and mark `FAILED`.
4. On success → persist the transaction + a balanced **DEBIT/CREDIT** ledger pair, status
   `COMPLETED`, then publish `TransactionCompleted` to Kafka **after** the DB commit.

The transaction `reference` is the **idempotency key** forwarded to account-service, so a
retry never double-applies. The gRPC calls are wrapped with **Resilience4j** retry +
circuit breaker.

## Tech stack

Java 21 (virtual threads) · Spring Boot 3.3 · Spring Web · Spring Data JPA · Flyway ·
PostgreSQL · Spring for Kafka · Resilience4j · `net.devh` gRPC server + client starters ·
Lombok · springdoc · Micrometer/Prometheus.

## Proto strategy

This repo **vendors** `common.proto`, `transaction.proto`, `account.proto`, `fraud.proto`
into `src/main/proto/` (copied from `securebank-contracts`) and generates Java + gRPC
stubs locally via `protobuf-maven-plugin` + `os-maven-plugin`. It does **not** depend on
the contracts jar, so it builds independently.

## Build & run

```bash
mvn -q -DskipTests package
java -jar target/securebank-transaction-service-1.0.0.jar
```

- Swagger UI: `http://localhost:8083/swagger-ui.html`
- Prometheus: `http://localhost:8083/actuator/prometheus`

### Docker

```bash
docker build -t securebank/transaction-service:1.0.0 .
docker run -e SPRING_PROFILES_ACTIVE=docker -p 8083:8083 -p 9093:9093 \
  securebank/transaction-service:1.0.0
```

### Kubernetes

```bash
kubectl apply -f k8s/   # configmap, secret, deployment, service
```

## REST endpoints

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/transactions/transfer` | run the Transfer saga (reads `X-User-Id`) |
| GET  | `/api/transactions/{reference}` | fetch a transaction by reference |
| GET  | `/api/accounts/{id}/transactions` | account ledger history |

Example:

```bash
curl -X POST http://localhost:8083/api/transactions/transfer \
  -H 'Content-Type: application/json' \
  -H 'X-User-Id: user-123' \
  -d '{"fromAccountId":"acc-1","toAccountId":"acc-2","amount":250.00,"currency":"INR","description":"rent"}'
```

## Configuration

| Profile | account-service | fraud-service | Kafka | Postgres |
|---|---|---|---|---|
| default | `localhost:9092` | `localhost:9094` | `localhost:29092` | `localhost:5432` |
| `docker` | `account-service:9092` | `fraud-service:9094` | `kafka:29092` | `postgres:5432` |
