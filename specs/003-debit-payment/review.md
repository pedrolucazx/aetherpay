# Review & Evidência TDD — 003-debit-payment

**Feature**: `specs/003-debit-payment` (Issue #3 — Pagamento no débito com captura imediata)  
**Risco**: Crítico

## Evidência TDD

| Task / Critério | Teste | Comando | RED (saída real) | GREEN (saída real) |
|---|---|---|---|---|
| T001 (Setup) | Base existente | `./mvnw verify` | sem RED: verificação da base antes de qualquer mudança | `BUILD SUCCESS` — Surefire: `Tests run: 110, Failures: 0, Errors: 0, Skipped: 0`; Failsafe: `Tests run: 55, Failures: 0, Errors: 0, Skipped: 0` |
| T002–T005 (FR-020, Schema) | `SchemaConstraintsIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='SchemaConstraintsIT'` | `expected: 6 but was: 3`; `fkDeLedgerRejeitaTransactionInexistente`: `Expecting code to raise a throwable`; `checksDeTransactionsRejeitamLinhasInvalidas`: tabela `transactions` inexistente; `v6FalhaComLancamentoOrfaoSemCorrigirDados`: `No migration with a target version 5 could be found` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false`: `Tests run: 58, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`) |
| T006–T007 (FR-016, `lockBalances`) | `PostingServiceTest`, `PostingServiceIT` | `./mvnw verify -Dtest='PostingServiceTest' -Dit.test='PostingServiceIT'` | `PostingServiceTest`: `UnsupportedOperationException` e `Expecting IllegalStateException`; `PostingServiceIT`: `Expecting IllegalTransactionStateException but was UnsupportedOperationException` | `./mvnw verify`: `PostingServiceTest` (19/19), `PostingServiceIT` (18/18) |
| T008–T009 (`findReference`) | `AccountServiceTest` | `./mvnw test -Dtest='AccountServiceTest'` | `UnsupportedOperationException` (3 testes) e `Expecting AccountingException but was UnsupportedOperationException` | `./mvnw verify`: `AccountServiceTest` (15/15) |
| T010–T011 (FR-011, SC-006) | `TransactionStatusTest` | `./mvnw test -Dtest='TransactionStatusTest'` | `Tests run: 101, Failures: 16` (`expected: true but was: false`) | `./mvnw verify`: `TransactionStatusTest` (101/101) |
| T013–T014 (FR-004, FR-019, Outbox) | `OutboxServiceIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='OutboxServiceIT'` | `UnsupportedOperationException` (2 testes) e `Expecting IllegalTransactionStateException but was UnsupportedOperationException` | `./mvnw verify`: `OutboxServiceIT` (3/3), Surefire 217/217, Failsafe 62/62 (`BUILD SUCCESS`) |
| T015 (US1, FR-002..004, FR-008, FR-009, FR-019, FR-023, SC-001) | `DebitPaymentIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='DebitPaymentIT'` | `Tests run: 4, Failures: 4` (`expected: 201/404/400/500 but was: 501`) | `./mvnw verify`: `DebitPaymentIT` (4/4), Failsafe 66/66 (`BUILD SUCCESS`) |
| T016 (US1, FR-011, FR-012) | `TransactionTest` | `./mvnw test -Dtest='TransactionTest,PaymentControllerWebTest'` | `expected: CAPTURED but was: INITIATED`; `Expecting code to raise a throwable` (2 falhas) | `./mvnw verify`: `TransactionTest` (2/2), Surefire 224/224 |
| T017 (US1, FR-001, FR-005, FR-010, FR-017, FR-023) | `PaymentControllerWebTest` | `./mvnw test -Dtest='TransactionTest,PaymentControllerWebTest'` | `Tests run: 5, Failures: 5` (`expected: 201/400/503/500 but was: 501`) | `./mvnw verify`: `PaymentControllerWebTest` (5/5), Surefire 224/224 |
