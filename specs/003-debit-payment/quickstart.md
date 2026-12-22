# Quickstart: validação de 003 debit-payment

Contrato em [payments-http.md](contracts/payments-http.md); gravações esperadas em [data-model.md](data-model.md#gravações-por-resultado).

## Pré-requisitos

- Java 21 e Docker rodando (os `*IT` usam Testcontainers com MySQL 8).
- `.env` com `MYSQL_PASSWORD`, só para subir a aplicação.

## 1. Gate rápido, sem Docker

```bash
./mvnw test
```

Esperado: `TransactionStatusTest`, `TransactionTest`, `PaymentControllerWebTest`, ArchUnit A1–A6 e `AetherpayApplicationTests` verdes.

## 2. Só os ITs desta feature

```bash
./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test='DebitPaymentIT,PaymentIdempotencyIT,PaymentConcurrencyIT'
```

| Critério | Prova |
|---|---|
| US1, US2, C2.2 | `DebitPaymentIT` |
| US3, SC-003 | `PaymentIdempotencyIT` e 8 threads com a mesma chave em `PaymentConcurrencyIT` |
| US4, SC-004, SC-005 | `PaymentConcurrencyIT` |
| FR-017 | lock retido por mais de 3 s em `PaymentConcurrencyIT` |

## 3. Gate completo

```bash
./mvnw verify
```

Os ITs da #2 também precisam passar: a FK nova do ledger os afeta (plan.md, "Impacto nos testes existentes").

## 4. Verificação manual da recusa

A captura **não** é demonstrável pela API, porque não existe entrada de saldo (FR-022).

```bash
docker compose --profile dev up -d
./mvnw spring-boot:run

curl -s -X POST localhost:8080/accounts -H 'Content-Type: application/json' \
  -d '{"externalId":"demo-buyer","ownerExternalId":"cli-1","kind":"CHECKING"}'
curl -s -X POST localhost:8080/accounts -H 'Content-Type: application/json' \
  -d '{"externalId":"demo-shop","ownerExternalId":"loja-1","kind":"MERCHANT"}'

curl -si -X POST localhost:8080/payments \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-1' \
  -d '{"buyerAccountId":"demo-buyer","merchantAccountId":"demo-shop","amountCents":2500,"paymentMethod":"DEBIT_CARD"}'
```

| Passo | Esperado |
|---|---|
| Pagamento acima | `422`, `INSUFFICIENT_FUNDS_OR_LIMIT`, `transactionStatus: REJECTED` |
| Repetir igual | mesmo corpo, mesmo `transactionId` |
| Mesma chave com `amountCents: 1` | `409 IDEMPOTENCY_KEY_CONFLICT` |
| Sem o header | `400 VALIDATION_ERROR` |
| `GET /accounts/demo-buyer/ledger` | `items: []` |

## 5. Antes do PR

`./mvnw verify` verde → review independente (`adr-compliance-checker`, `code-reviewer`, `security-review`, `database-optimizer`) → revisão humana (risco Crítico) → `git push`.
