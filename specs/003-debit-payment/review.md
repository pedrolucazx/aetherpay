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
| T027 (US2, FR-006, FR-007, FR-023, SC-002) | `DebitPaymentIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='DebitPaymentIT'` | `c2_2_recusa...` e `contaNaoAtiva...`: `NullPointerException` em `rejectJson.get("transactionId")` (422 sem `transactionId` vindo do `AccountingException`) | `./mvnw verify`: `DebitPaymentIT` (6/6), Failsafe 68/68 (`BUILD SUCCESS`) |
| T028 (US2, FR-006) | `TransactionTest` | `./mvnw test -Dtest='TransactionTest,PaymentControllerWebTest'` | `decisaoDebito...`: `expected: REJECTED but was: INITIATED` | `./mvnw verify`: `TransactionTest` (3/3), Surefire 226/226 |
| T029 (US2, FR-008, FR-010) | `PaymentControllerWebTest` | `./mvnw test -Dtest='TransactionTest,PaymentControllerWebTest'` | `recusaRetorna422...`: `No value at JSON path "$.transactionId"` | `./mvnw verify`: `PaymentControllerWebTest` (6/6), Surefire 226/226 |
| T035 (US3, FR-009, FR-013..015) | `PaymentIdempotencyIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='PaymentIdempotencyIT,PaymentConcurrencyIT'` | 5/6 falharam (`expected: 201/422/409 but was: 500/404`); `chaveUsadaEm400Ou404ContinuaLivreParaCapturarDepois` verde (caracterização FR-013) | `./mvnw verify`: `PaymentIdempotencyIT` (6/6), Failsafe 77/77 (`BUILD SUCCESS`) |
| T036 (US3, FR-014, SC-003) | `PaymentConcurrencyIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='PaymentIdempotencyIT,PaymentConcurrencyIT'` | `Tests run: 3, Failures: 3` (`expected: 201/422/409 but was: 500`) | `./mvnw verify`: `PaymentConcurrencyIT` (3/3), Failsafe 77/77 (`BUILD SUCCESS`) |
| T037 (US3, FR-015) | `TransactionTest` | `./mvnw test -Dtest='TransactionTest'` | `sameContent...`: `Expecting value to be true but was false` | `./mvnw verify`: `TransactionTest` (4/4), Surefire 227/227 |
| T041 (US4, FR-016, FR-017, SC-004, SC-005) | `PaymentConcurrencyIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='PaymentConcurrencyIT'` | caracterização (sem RED: lock existe desde a US1; provada por mutação em T042) | `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`) |
| T042 (Mutação `FOR UPDATE`) | `PaymentConcurrencyIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='PaymentConcurrencyIT'` | Mutação sem `FOR UPDATE` em `BalanceMapper.xml`: `[rodada 0] Expecting actual: [201, 500] to contain exactly in any order: [201, 422]` e `variosCompradores...` `500` | Mutação desfeita e confirmada com `git diff src/main/resources/mappers/accounting/BalanceMapper.xml` vazio |

## Validação da suíte completa (T047)

- Comando: `./mvnw verify`
- Resultado: `BUILD SUCCESS` — Surefire: `Tests run: 227, Failures: 0, Errors: 0, Skipped: 0`; Failsafe: `Tests run: 80, Failures: 0, Errors: 0, Skipped: 0` (incluindo `ArchitectureRulesTest` A1–A6: 6/6).
- `pom.xml`: sem alterações (`git diff main -- pom.xml` vazio).

## Verificação manual `quickstart.md` §4 (T048)

Executada contra `docker compose --profile dev up -d --wait` + `./mvnw spring-boot:run`:

| Passo | Esperado | Observado |
|---|---|---|
| `POST /accounts` (`demo-buyer`, `demo-shop`) | Contas criadas | `HTTP 201` para ambas |
| `POST /payments` (`Idempotency-Key: demo-1`, `amountCents: 2500`) | `422`, `INSUFFICIENT_FUNDS_OR_LIMIT`, `transactionStatus: REJECTED` | `HTTP/1.1 422`, `code: INSUFFICIENT_FUNDS_OR_LIMIT`, `transactionId: e755671f-f11a-4a7b-bfa3-d22b7d98a12b`, `transactionStatus: REJECTED` |
| Repetir igual | mesmo corpo, mesmo `transactionId` | `HTTP/1.1 422`, mesmo JSON e mesmo `transactionId: e755671f-f11a-4a7b-bfa3-d22b7d98a12b` |
| Mesma chave com `amountCents: 1` | `409 IDEMPOTENCY_KEY_CONFLICT` | `HTTP/1.1 409`, `code: IDEMPOTENCY_KEY_CONFLICT` |
| Sem header `Idempotency-Key` | `400 VALIDATION_ERROR` | `HTTP/1.1 400`, `code: VALIDATION_ERROR` |
| `GET /accounts/demo-buyer/ledger` | `items: []` | `HTTP 200`, `{"items":[],"page":0,"size":50,"hasNext":false}` |

## Review independente (T049)

Seis revisões sobre `06f8fbe`, nenhuma pelo modelo que escreveu o código (Gemini): cinco papéis em Opus e uma segunda leitura de lógica em Kimi. Três aprovaram e três pediram mudanças; nenhuma encontrou perda ou duplicação de dinheiro no servidor.

| Achado | Sev. | Correção | Prova |
|---|---|---|---|
| Queda de conexão no meio da transação ou no `COMMIT` respondia `500` (CR-1, SF-1) | alta | `TransactionSystemException` → `503` | RED: `expected 503 but was 500` no teste web e, com `KILL` no MySQL real, corpo `INTERNAL_ERROR` em `conexaoDerrubadaNoMeioDaTransacao...`; GREEN nos dois |
| `Accept` incompatível respondia `406` depois de capturar (SF-2) | alta | `produces` no `@PostMapping` | RED: `pay()` era chamado; GREEN: `verifyNoInteractions` |
| Teste da corrida não provava recusa registrada sob lock (TA-1) | alta | confere uuid, status, linha única e ledger vazio; 8 capturas e 4 recusas | mutação: `lockBalances` sem lock derruba os dois testes |
| Tipos JSON coagidos (`paymentMethod: 2`, `"100"`) (S2, CR-2) | baixa | propriedades do Jackson, válidas também para `/accounts` | RED: chamava o serviço; GREEN: `400` |
| devtools podia logar valores do corpo (S1) | baixa | `spring.mvc.log-resolved-exception=false` | RED/GREEN sobre a propriedade |
| Vazamento de chave e contas no log sem teste efetivo (TA-2, TA-3) | média | asserções em `PaymentConcurrencyIT` e `DebitPaymentIT` | mutação: logs inseridos derrubam os testes |
| Corrida da chave no `catch` sem teste determinístico (TA-8) | baixa | `PaymentServiceTest` | mutação: sem comparar conteúdo, falha |
| Precedência com lojista inativo e sem saldo (TA-4) | baixa | caso em `TransactionTest` | mutação: ordem trocada, falha |
| `404`/`409` sem `transactionId`, textos do contrato, `capturedAt` real (TA-5 a TA-7) | baixa | asserções exatas | caracterização, sem mutação |
| Contratos e docs desatualizados (INT-1, INT-2, S3) | baixa | contratos, README e SECURITY; IT da FK | `transactionIdInexistenteFalhaPelaFk...` (caracterização) |

`./mvnw verify` depois das correções: Surefire 232, Failsafe 82, 0 falhas. As mutações foram desfeitas e o diff conferido como idêntico.

Avisos para outras issues: #4 precisa de idempotência própria em captura e cancelamento; #7 deve travar saldos antes da linha de `transactions`; #14 não pode segurar gap lock na faixa `PENDING`. `POST /accounts` tem o mesmo comportamento de `Accept` incompatível (sem efeito financeiro), fora do escopo. A URL JDBC não define `socketTimeout`.

**Revisão das correções** (`06f8fbe..d0d8969`, escritas pelo Claude): Kimi K3.1 Pro, aprovado, sem achados. Limite: o teste com `KILL` derruba a conexão durante a espera do lock; a queda exatamente no `COMMIT` só foi verificada por leitura e no teste web com a exceção simulada.

**Converge** (`d0d8969`): convergido, FR-001 a FR-023 e SC-001 a SC-006 atendidos. Ressalva para o T050: o `406` sai sem `code`, exceção ao FR-010 documentada no contrato.

**Papéis da T049** (situação em `f0b6c71`; o review de banco rodou depois, ver abaixo): `code-reviewer`, `security-review`, `silent-failure-hunter` e `pr-test-analyzer` rodaram como previsto. `adr-compliance-checker` e `database-optimizer` não rodaram como revisões separadas: ADRs foram cobertos pelo review de integração; locks, isolamento e migrations, pelo `code-reviewer`. Plano de execução e desempenho de consultas não tiveram revisão própria.

## Decisões e aprovação do desenvolvedor (T050)

Consult ao tier forte sobre `f0b6c71`: código aprovado; pediu o review de banco e o `406` no `API.md`. Em 2026-12-22 o desenvolvedor aceitou:

- `406` sem `code`, com a exceção escrita no FR-010;
- a constitution 1.1.0 (`35e083b`) neste mesmo PR;
- dispensar o `adr-compliance-checker` (ADRs cobertos pelo review de integração);
- os limites do ADR 035: chave de idempotência global e sem expiração, e capturas serializadas em `ACQUIRER_CLEARING`.

Código aprovado pelo desenvolvedor em 2026-12-22, sobre `0a5d2e0`.

## Review de banco (T049)

`database-optimizer` em Opus, MySQL 8.0.46 descartável com 500 mil transações e 900 mil lançamentos: **aprovado**, sem mudança de código. Todas as consultas novas usam índice; `lockBalances` trava só as linhas pedidas, sem gap lock; carga com 8 sessões em SQL, 800 capturas e 0 deadlocks (sem passar por Spring).

- **DB-1 (baixa, futura):** quem criar bloqueio ou suspensão de conta deve travar `balance_records` antes de `accounts`. Na ordem inversa houve deadlock com o pagamento (`ERROR 1213`), porque o `INSERT` em `transactions` pega lock S em `accounts` pelas FKs.
- **DB-2 (informativa):** a V6 reconstrói `ledger_entries` e segura escritas enquanto roda (cerca de 19 s com 900 mil lançamentos). Aceito: não há dado de produção.
- **DB-3 (informativa):** `idx_tx_status` é prefixo de `idx_tx_auth_expiry`. Mantido, porque está na spec §3 e evita filesort em busca por status.
