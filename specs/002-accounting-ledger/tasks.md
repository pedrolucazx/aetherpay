# Tasks: Módulo accounting — contas, saldos, plano de contas e ledger append-only

**Input**: `/specs/002-accounting-ledger/` (spec.md, plan.md, research.md, data-model.md, contracts/, quickstart.md)

**Prerequisites**: plan.md aceito (Conflicts #1–#7 decididos ou defaults confirmados; consult gate `opus` — risco **Crítico**).

**Tests**: OBRIGATÓRIOS (AGENTS.md regra 12 + `tdd-gate`). Em cada story, os testes vêm primeiro e **devem falhar (RED)** antes do código; gravar a evidência RED/GREEN em `specs/002-accounting-ledger/review.md`.

**Organization**: por user story (US1 P1 → US2 P2 → US3 P3). Testes de banco são sempre `*IT` (Testcontainers MySQL 8, failsafe); `*Test` roda no `./mvnw test` sem Docker.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: arquivos diferentes, sem dependência de tarefa incompleta
- **[Story]**: US1, US2, US3

## Path Conventions

- `MAIN` = `src/main/java/dev/pedrolucazx/aetherpay/accounting`
- `TEST` = `src/test/java/dev/pedrolucazx/aetherpay/accounting`
- `RES` = `src/main/resources`
- Dinheiro: `long ...Cents` / `BIGINT`; `Math.addExact`/`subtractExact` em todo cálculo de saldo. `domain/` = Java puro (zero Spring/MyBatis/Jackson). MyBatis só com `#{}`, nunca `${}`. Nenhuma dependência nova no `pom.xml`.

---

## Phase 1: Setup

- [X] T001 Acrescentar a `RES/application.properties`: `mybatis.configuration.map-underscore-to-camel-case=true` e `mybatis.mapper-locations=classpath:mappers/**/*.xml` (research D8); não tocar em `application-test.properties`.

---

## Phase 2: Foundational (bloqueia todas as stories)

**⚠️ Nenhuma story começa antes deste checkpoint.**

- [X] T003 Criar `RES/db/migration/V1__accounting_schema.sql` (InnoDB, `utf8mb4`, `utf8mb4_bin`) e remover `RES/db/migration/.gitkeep`:
  - `accounts`: `id BIGINT PK AI`, `external_id VARCHAR(64) NOT NULL UNIQUE`, `owner_external_id VARCHAR(64) NULL`, `kind ENUM('CHECKING','CREDIT_CARD','MERCHANT','SYSTEM') NOT NULL`, `system_code ENUM('ACQUIRER_CLEARING','PIX_CLEARING','PIX_SUSPENSE','FEE_REVENUE','SETTLEMENT_DIFFERENCES') NULL UNIQUE`, `status ENUM('ACTIVE','BLOCKED','SUSPENDED') NOT NULL DEFAULT 'ACTIVE'`, `statement_closing_day TINYINT NULL`, `statement_due_day TINYINT NULL`, `created_at`/`updated_at TIMESTAMP`; CHECKs `ck_account_card_days CHECK (kind = 'CREDIT_CARD' OR (statement_closing_day IS NULL AND statement_due_day IS NULL))`, `ck_account_card_range CHECK (statement_closing_day IS NULL OR statement_closing_day BETWEEN 1 AND 28)` e idem para `statement_due_day`, `ck_account_system CHECK ((kind = 'SYSTEM') = (system_code IS NOT NULL))`.
  - `balance_records`: `account_id BIGINT PK` + `fk_balance_account → accounts(id)`, `available_balance BIGINT NOT NULL DEFAULT 0` (**sem** CHECK `>= 0`), `credit_limit`, `credit_used`, `credit_reserved BIGINT NOT NULL DEFAULT 0`, `version BIGINT NOT NULL DEFAULT 0`, `updated_at`; `ck_balance_credit CHECK (credit_used >= 0 AND credit_reserved >= 0 AND credit_limit >= 0 AND credit_used + credit_reserved <= credit_limit)`.
  - `ledger_entries`: colunas da spec §3 (`id` PK AI, `entry_uuid VARCHAR(64) UNIQUE`, `posting_id VARCHAR(64)`, `posting_key VARCHAR(160) UNIQUE`, `transaction_id BIGINT NULL`, `pix_receipt_id BIGINT NULL`, `account_id`, `entry_type ENUM('DEBIT','CREDIT')`, `operation_type ENUM` com os 9 valores da spec §3, `amount_cents BIGINT`, `balance_after_cents BIGINT`, `description VARCHAR(255)`, `created_at`), **sem** `fk_ledger_tx`/`fk_ledger_receipt` (FR-019), com `fk_ledger_account`, `ck_ledger_ref CHECK ((transaction_id IS NULL) <> (pix_receipt_id IS NULL))`, `ck_ledger_amount CHECK (amount_cents > 0)`, índices `idx_ledger_account_created (account_id, created_at)` e `idx_ledger_posting (posting_id)`. Sem `updated_at`.
- [X] T004 Criar `RES/db/migration/V2__ledger_append_only_triggers.sql`: `ledger_entries_no_update` (`BEFORE UPDATE`) e `ledger_entries_no_delete` (`BEFORE DELETE`), `FOR EACH ROW`, **instrução única** `SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entries é append-only'` (sem `BEGIN…END`/`DELIMITER`). Se o IT (T016) falhar com ERRO 1419, acrescentar `--log-bin-trust-function-creators=1` ao container do `MySqlIntegrationIT` e ao serviço MySQL do `compose.yaml`.
- [X] T005 Criar `RES/db/migration/V3__seed_system_accounts.sql`: 5 `INSERT accounts` (`external_id = 'SYSTEM:<CODE>'`, `kind='SYSTEM'`, `system_code`, `owner_external_id` NULL, `status` ACTIVE) + 5 `INSERT balance_records` com todos os saldos 0, para `ACQUIRER_CLEARING`, `PIX_CLEARING`, `PIX_SUSPENSE`, `FEE_REVENUE`, `SETTLEMENT_DIFFERENCES`.
- [X] T006 [P] Criar em `MAIN/domain/`: enums `AccountKind` (`CHECKING, CREDIT_CARD, MERCHANT, SYSTEM`), `SystemCode` (os 5), `AccountStatus` (`ACTIVE, BLOCKED, SUSPENDED`), `EntryType` (`DEBIT, CREDIT`), `OperationType` (os 9 da spec §3); `ErrorCode` (`VALIDATION_ERROR, ACCOUNT_NOT_FOUND, EXTERNAL_ID_CONFLICT, POSTING_KEY_CONFLICT, UNBALANCED_POSTING, INVALID_POSTING, INSUFFICIENT_FUNDS_OR_LIMIT, CREDIT_EXCEEDS_USED, ACCOUNT_NOT_ACTIVE, AMOUNT_OVERFLOW`); `AccountingException extends RuntimeException` com `ErrorCode code` (não verificada, mensagem sem SQL/stack/classe).
- [X] T007 [P] Criar em `MAIN/service/` os enums espelho `AccountKind`, `SystemCode`, `EntryType`, `OperationType` (mesmas constantes, mesma ordem dos de `domain/`; Conflicts #1).
- [X] T008 [P] Criar `MAIN/repository/AccountMapper.java` (`@Mapper`) + `RES/mappers/accounting/AccountMapper.xml`: `insert`, `findByExternalId`, `findById`, `findKindAndStatusByIds(List<Long>)` (sem lock), `findSystemAccountId(systemCode)`; `resultMap` explícito, só `#{}`.
- [X] T009 [P] Criar `MAIN/repository/BalanceMapper.java` + `RES/mappers/accounting/BalanceMapper.xml`: `insert` (zerado ou com `credit_limit`), `lockBalancesForUpdate(List<Long> ids)` = `SELECT … FROM balance_records WHERE account_id IN (…) ORDER BY account_id ASC FOR UPDATE` (tabela única, **sem JOIN**; research D4), `findByAccountId`, `update` = `UPDATE balance_records SET available_balance, credit_used, credit_reserved, version = version + 1 WHERE account_id = #{id} AND version = #{version}` (retorna linhas afetadas).
- [X] T010 [P] Criar `MAIN/repository/LedgerMapper.java` + `RES/mappers/accounting/LedgerMapper.xml`: `insertEntries(List)` (**um `INSERT` multi-linha** por lançamento), `lockEntriesByPostingKeys(List<String>)` (`SELECT … WHERE posting_key IN (…) FOR UPDATE`, chamado **só depois** de `DuplicateKeyException`, quando as chaves já existem; ADR 034), `findByPostingId`, `findPage(accountId, limit, offset)` com `ORDER BY created_at ASC, id ASC` (LIMIT size+1). **Nenhum** `UPDATE`/`DELETE` neste mapper (FR-013, SC-005).
- [X] T011 Ajustar `src/test/java/dev/pedrolucazx/aetherpay/AetherpayApplicationTests.java`: `@MockitoBean` de `AccountMapper`, `BalanceMapper`, `LedgerMapper` (preservando os asserts de configuração) para o `./mvnw test` não quebrar, já que `application-test.properties` exclui DataSource/Flyway/MyBatis. Rodar `./mvnw test` e confirmar verde.
- [X] T002 Criar a base abstrata `TEST/MySqlIntegrationIT.java`: container Testcontainers `mysql:8.0` (`utf8mb4_bin`, `innodb_lock_wait_timeout=3`, reaproveitar o padrão de `DatasourceCompatibilityIT`), `@SpringBootTest` com Flyway rodando `db/migration` (sem `application-test.properties`), `@DynamicPropertySource` para a URL. Incluir helper `newAccount(kind, ...)` que insere via `AccountMapper`+`BalanceMapper` (usa T008/T009) com `external_id` único por chamada (o trigger proíbe limpar o ledger: testes afirmam **deltas por conta**). Roda depois de T003–T011 (usa migrations e mappers).

**Checkpoint**: schema, mappers e tipos base prontos; `./mvnw test` verde.

---

## Phase 3: User Story 1 — Lançamento em partidas dobradas, idempotente (P1) 🎯 MVP

**Goal**: gravar lançamentos balanceados atomicamente, atualizar saldos, ser idempotente por `posting_key`.

**Independent Test**: gravar o mesmo lançamento 2× → 1 cópia das pernas, saldos mudam 1×, Σ DEBIT = Σ CREDIT por `posting_id`.

### Tests for US1 (escrever primeiro; devem FALHAR)

- [X] T012 [P] [US1] `TEST/domain/BalanceTest.java` (unitário, sem Spring): `CHECKING` débito/crédito e barreira `available >= 0` (`INSUFFICIENT_FUNDS_OR_LIMIT`); `SYSTEM` negativo aceito; `MERCHANT` negativo só com `CHARGEBACK_CLAWBACK`/`CHARGEBACK_FEE`/`REFUND`, caso contrário `INSUFFICIENT_FUNDS_OR_LIMIT`; `CREDIT_CARD` débito soma `credit_used`, crédito subtrai, `credit_used + credit_reserved > credit_limit` → `INSUFFICIENT_FUNDS_OR_LIMIT`, `credit_used < 0` → `CREDIT_EXCEEDS_USED`; `Math.addExact` estourando (`Long.MAX_VALUE`) → `AMOUNT_OVERFLOW`; `balance_after` do cartão = `credit_used`; regra de status (Conflicts #6): `BLOCKED`/`SUSPENDED` recusa `DEBIT` em `CHECKING`/`CREDIT_CARD` (`ACCOUNT_NOT_ACTIVE`), aceita `CREDIT` e tudo em `MERCHANT`/`SYSTEM`.
- [X] T013 [P] [US1] `TEST/domain/PostingTest.java`: < 2 pernas, valor ≤ 0, `legKey` repetido, origem ausente/dupla (`transactionId` XOR `pixReceiptId`), `eventId`/`description` vazios, `posting_key` > 160 → `INVALID_POSTING`; Σ DEBIT ≠ Σ CREDIT → `UNBALANCED_POSTING`; soma estourando → `AMOUNT_OVERFLOW`; lançamento válido passa.
- [X] T014 [P] [US1] `TEST/service/EnumParityTest.java`: para cada par (`service.X` × `domain.X`) de `AccountKind`, `SystemCode`, `EntryType`, `OperationType`, as constantes (nomes e ordem) são idênticas.
- [X] T015 [US1] `TEST/PostingServiceIT.java` (extends `MySqlIntegrationIT`): (a) balanceado grava todas as pernas com o mesmo `posting_id`, cada saldo muda pelo valor da perna, `balance_after` por perna correto; (b) repetir → `duplicate = true`, zero linhas novas, saldos inalterados; (c) desbalanceado/perna única/valor ≤ 0 → nada gravado; (d) `CHECKING` ficaria negativo e `credit_used + credit_reserved > credit_limit` → nada gravado (todas as pernas ou nenhuma); (e) débito de `SYSTEM` além do saldo aceito; (f) várias pernas na mesma conta → saldo final e `balance_after` coerentes na ordem; (g) mesma `posting_key` com conta/valor diferente, parcial ou `posting_id` misto → `POSTING_KEY_CONFLICT`; (h) conta inexistente → `ACCOUNT_NOT_FOUND`; (i) invariante SC-001: Σ DEBIT = Σ CREDIT por `posting_id` e saldo da conta = Σ das suas pernas. (j) conta `CHECKING` `BLOCKED` (inserida via mapper com status) recusa `DEBIT` com `ACCOUNT_NOT_ACTIVE` e aceita `CREDIT`; `MERCHANT` `BLOCKED` aceita `CHARGEBACK_CLAWBACK` (ADR 034); (k) `MERCHANT` pode ficar negativo por `CHARGEBACK_FEE`. Saldo inicial só por lançamento (`DEBIT PIX_CLEARING`/`CREDIT checking`, `PIX_RECEIPT`), nunca `UPDATE` direto.
- [X] T016 [P] [US1] `TEST/LedgerAppendOnlyIT.java`: `UPDATE ledger_entries …` e `DELETE FROM ledger_entries …` por SQL cru falham com `SQLSTATE 45000`; `INSERT` continua funcionando; `INSERT` com `amount_cents = 0` e com `transaction_id` e `pix_receipt_id` ambos nulos/ambos preenchidos falha nos CHECKs.
- [X] T017 [P] [US1] `TEST/PostingConcurrencyIT.java` (N threads + `CountDownLatch`): (a) mesmo lançamento N vezes concorrentemente → exatamente 1 cópia no ledger, 1 efeito nos saldos, as demais `duplicate = true` (SC-002); (b) lançamentos sobre contas sobrepostas em ordens opostas (A→B e B→A, centenas de iterações) → 0 deadlock, 0 atualização perdida: saldo final = Σ pernas (SC-004); (c) **contas disjuntas com chaves novas em ledger quase vazio** (pares de contas diferentes por thread, `eventId` sequenciais, rodar logo após o seed) → 0 deadlock, todos gravados (ADR 034, achado E1: prova que não há gap lock antes do insert).

### Implementation for US1

- [X] T018 [P] [US1] `MAIN/domain/Balance.java`: estado (`availableCents`, `creditLimitCents`, `creditUsedCents`, `creditReservedCents`, `version`) e `apply(kind, status, side, amountCents, operation)` conforme research D3 e Conflicts #5/#6 (conjunto `{CHARGEBACK_CLAWBACK, CHARGEBACK_FEE, REFUND}` como constante isolada); `addExact`/`subtractExact` → `AMOUNT_OVERFLOW`; devolve `balanceAfterCents`. Faz T012 passar.
- [X] T019 [P] [US1] `MAIN/domain/Leg.java` (record: `legKey, accountId, side, amountCents, operation`) e `MAIN/domain/Posting.java` (`eventId, description ≤ 255, transactionId|pixReceiptId, legs`; validação de T013; `postingKey(leg) = eventId + ":" + legKey`) e `MAIN/domain/LedgerEntry.java`. Faz T013 passar.
- [X] T020 [P] [US1] Records em `MAIN/service/`: `PostingCommand`, `PostingCommand.Leg` (contrato `posting-port.md`, usando os enums espelho), `PostingResult`, `AppliedLeg`, `BalanceView` (saldo/limite/usado/reservado em centavos). Faz T014 passar junto com T007.
- [X] T021 [US1] `MAIN/service/PostingService.java` (`@Service`, `@Transactional` REQUIRED; **sem I/O externo**): ordem exata de research D5 — (1) validar `Posting` no domínio; (2) `lockBalancesForUpdate` com ids **ordenados ASC e deduplicados**, conferir `rows == ids.size()` senão `ACCOUNT_NOT_FOUND`; (3) carregar `kind`/`status`; (4) aplicar pernas na ordem via `Balance.apply` (em memória); (5) `insertEntries` num único `INSERT` multi-linha (`posting_id` = UUID novo, `entry_uuid` UUID por perna, origem e `description` copiadas do lançamento). **Sem leitura travante de `posting_key` antes do insert** (gap lock → deadlock, ADR 034); (6) se `DuplicateKeyException` (o MySQL reverte só a instrução): `lockEntriesByPostingKeys` (agora lock de registro): **todas** existem com mesmo `posting_id`, mesmo nº de pernas e mesmo conteúdo → `PostingResult(duplicate = true)` do original, sem tocar saldo; qualquer outra combinação → `POSTING_KEY_CONFLICT`; (7) só se o insert passou: `UPDATE` dos saldos (`rows != 1` → `IllegalStateException`, fora do `ErrorCode`). `CannotAcquireLockException` **não** é capturada. Mapear espelho↔domínio por `name()`. Faz T015/T016/T017 passarem.
- [X] T022 [US1] Rodar `./mvnw verify`; gravar em `specs/002-accounting-ledger/review.md` a evidência RED (falhou antes) e GREEN (passou depois) de T012–T017.

**Checkpoint**: US1 funcional e testável sozinha (MVP). Porta `PostingService` consumível pelos outros módulos.

---

## Phase 4: User Story 2 — Plano de contas e abertura de contas (P2)

**Goal**: contas `SYSTEM` semeadas; `POST /accounts` cria `CHECKING`/`CREDIT_CARD`/`MERCHANT` de forma idempotente por `externalId`.

**Independent Test**: banco novo tem as 5 contas `SYSTEM` ativas, saldo 0; criar uma conta de cada tipo e repetir o `POST`.

### Tests for US2 (escrever primeiro; devem FALHAR)

- [X] T023 [P] [US2] `TEST/domain/AccountTest.java`: `Account.open` rejeita `kind = SYSTEM`, `externalId` fora de `[A-Za-z0-9._:-]{1,64}`, `ownerExternalId` vazio/ > 64, `CREDIT_CARD` sem limite/dias, dia fora de 1–28, limite negativo, campos de cartão em `CHECKING`/`MERCHANT` → `VALIDATION_ERROR`; casos válidos passam.
- [X] T024 [P] [US2] `TEST/SystemSeedIT.java`: após Flyway em banco novo, existem exatamente 5 contas `SYSTEM`, uma por `system_code`, `ACTIVE`, `available_balance = 0`; `owner_external_id` nulo.
- [X] T025 [US2] `TEST/AccountServiceIT.java` (parte criação): `CHECKING`/`MERCHANT` nascem `ACTIVE`, saldo 0; `CREDIT_CARD` nasce com `credit_used = 0`, `credit_reserved = 0` e o limite; mesmo `externalId` + mesmo payload → conta existente (`created = false`); mesmo `externalId` + payload divergente → `EXTERNAL_ID_CONFLICT`; `external_id` com prefixo `SYSTEM:` já existente → conflito; corrida de 2 criações iguais → 1 conta (se o snapshot REPEATABLE READ esconder a linha na releitura, usar `FOR SHARE`; research D9); `systemAccountId(code)` devolve o id do seed.
- [X] T026 [P] [US2] `TEST/web/AccountControllerWebTest.java` (`@WebMvcTest`, `@MockitoBean AccountService`) — `POST /accounts`: `201` + `Location: /accounts/{externalId}`; `200` quando já existia; `409` `EXTERNAL_ID_CONFLICT`; `400` `VALIDATION_ERROR` (kind `SYSTEM`, JSON malformado, dia fora de 1–28, limite negativo); corpo `application/problem+json` com `code`; `detail` sem SQL/stack/nome de classe (FR-018). Confirmar no 1º teste o nome da propriedade `spring.mvc.problemdetails.enabled` no Boot 4.2.

### Implementation for US2

- [X] T027 [P] [US2] `MAIN/domain/Account.java`: fábrica `Account.open(externalId, ownerExternalId, kind, creditLimitCents, closingDay, dueDay)` com as validações de T023. Faz T023 passar.
- [X] T028 [P] [US2] Records em `MAIN/service/`: `CreateAccountCommand`, `AccountView` (inclui flag `created`), mais `AccountService.create` e `systemAccountId`/`balance` em `MAIN/service/AccountService.java` (`@Service`; `@Transactional`: `INSERT accounts` + `INSERT balance_records` na mesma transação; `DuplicateKeyException` em `external_id` → reler e comparar `(kind, ownerExternalId, creditLimitCents, closingDay, dueDay)`: igual → existente, diferente → `EXTERNAL_ID_CONFLICT`). Faz T024/T025 passarem.
- [X] T029 [P] [US2] `MAIN/web/CreateAccountRequest.java` e `MAIN/web/AccountResponse.java` (records; campos de saldo não aplicáveis ao tipo = `null`, contrato `accounts-http.md`).
- [X] T030 [US2] `MAIN/web/AccountController.java`: `POST /accounts` (`@Tag`/`@Operation` em português; `201` com `Location` ou `200`). Sem credencial (ADR 031).
- [X] T031 [US2] `MAIN/web/AccountExceptionHandler.java`: `@RestControllerAdvice(basePackageClasses = AccountController.class)` mapeando `AccountingException`, `HttpMessageNotReadableException` e `MethodArgumentTypeMismatchException` (as duas últimas → `VALIDATION_ERROR`) → `ProblemDetail` (RFC 9457) com propriedade `code` (ADR 033), tabela de status de research D10 (`VALIDATION_ERROR` 400, `ACCOUNT_NOT_FOUND` 404, `*_CONFLICT` 409, demais 422), `title`/`detail` em português sem vazamento. Faz T026 passar.

**Checkpoint**: US1 e US2 funcionam; contas criáveis via HTTP.

---

## Phase 5: User Story 3 — Consultar conta e extrato do ledger (P3)

**Goal**: `GET /accounts/{externalId}` e `GET /accounts/{externalId}/ledger` paginado, em ordem determinística.

**Independent Test**: com lançamentos gravados, o último `balance_after` do extrato = saldo da conta.

### Tests for US3 (escrever primeiro; devem FALHAR)

- [X] T032 [US3] Estender `TEST/AccountServiceIT.java` (parte consulta): `get` devolve tipo/status/saldos corretos por tipo (cartão: limite/usado/reservado; demais: disponível); `ledger` em ordem `created_at ASC, id ASC`, paginado (`size` + `hasNext` sem `COUNT`), cada item com tipo da perna, valor, operação, `balanceAfterCents` e `postingId`; último `balance_after` = saldo; várias pernas no mesmo instante mantêm ordem estável pelo `id`; conta inexistente → `ACCOUNT_NOT_FOUND`; conta sem lançamentos → `items: []`.
- [X] T033 [P] [US3] Estender `TEST/web/AccountControllerWebTest.java`: `GET /accounts/{id}` `200` e `404 ACCOUNT_NOT_FOUND` sem detalhe interno; `GET …/ledger` `200` com `{items, page, size, hasNext}`; `page < 0`, `size < 1` ou `size > 200` ou não numérico → `400 VALIDATION_ERROR`; padrão `page=0`, `size=50`; resposta **não** expõe `transaction_id`/`pix_receipt_id` nem o `BIGINT` interno.

### Implementation for US3

- [X] T034 [P] [US3] Records `LedgerPage`/`LedgerEntryView` em `MAIN/service/` e `LedgerEntryResponse`/`LedgerPageResponse` em `MAIN/web/`.
- [X] T035 [US3] `AccountService.get(externalId)` e `AccountService.ledger(externalId, page, size)` (`@Transactional(readOnly = true)`; `size` 1–200, `page` 0–10000, senão `VALIDATION_ERROR`; `findPage` com `LIMIT size+1 OFFSET page*size`). Faz T032 passar.
- [X] T036 [US3] `AccountController`: `GET /accounts/{id}` e `GET /accounts/{id}/ledger?page=&size=` (`@Tag`/`@Operation` em português). Faz T033 passar.

**Checkpoint**: as 3 stories independentes e funcionando.

---

## Phase 6: Polish & Cross-Cutting

- [X] T037 [P] `docs/DECISIONS.md`: ADR 032, 033 e 034 **já escritos no review-plan** (antes do código). Só conferir que a implementação bate com eles; divergência legítima → atualizar o ADR na mesma mudança.
- [X] T038 [P] `docs/requirements/03-spec.md`: §3 (ledger sem FK para `transactions`/`pix_receipts` + trigger append-only + `CHECK amount_cents > 0`) e §4.0 (conjunto de operações com `MERCHANT` negativo incluindo `CHARGEBACK_FEE`).
- [X] T039 [P] `docs/API.md` (3 endpoints, Problem Details + `code`, `{id}` = `external_id`; remover "Em aberto: formato do corpo de erro"), `docs/ARCHITECTURE.md` (estado atual do módulo + advice por módulo), `docs/SECURITY.md` (endpoints sem credencial até a Onda 2), `README.md` somente se mudar como rodar.
- [X] T040 Gate local: `./mvnw verify` verde (inclui `*IT` e `ArchitectureRulesTest` A1–A6 sem regra nova; Docker rodando). Se falhar 2× no mesmo ponto → consult (AGENTS.md, máx. 3 tentativas).
- [X] T041 Executar a verificação manual do `quickstart.md` §3 (`POST`/`GET` via `curl`, repetir `POST` → `200`, divergente → `409`).
- [ ] T042 Reviews independentes (agentes que **não** escreveram o código; tier ≠ implementador): `adr-compliance-checker`, `code-reviewer`, `security-review`, `database-optimizer`, `silent-failure-hunter`, `pr-test-analyzer`; salvar achados em `specs/002-accounting-ledger/review.md`. **Revisão humana obrigatória (risco Crítico)** e consult `opus` antes de declarar pronto. Só então `git push`.

---

## Dependencies & Execution Order

- **Phase 1** → **Phase 2** (T003 → T004 → T005 em ordem de migration; T006–T010 [P] depois de T003; T011 depende de T008–T010) → stories → **Polish**.
- **US1** depende só da Foundational. T002 (helper de conta) usa T008/T009, então T002 fecha após eles.
- **US2** depende da Foundational; **não** depende de US1 (a conta é criada sem lançamento). `AccountService` é criado em US2 e **estendido** em US3 (mesmo arquivo → T035 após T028).
- **US3** depende de US2 (`AccountService`, `AccountController`, handler) e usa lançamentos de US1 nos testes.
- Dentro de cada story: testes (RED) → domínio → serviço → web.
- Mesmo arquivo = sem [P]: `AccountServiceIT` (T025→T032), `AccountControllerWebTest` (T026→T033), `AccountController` (T030→T036), `AccountService` (T028→T035).

## Parallel Opportunities

- Foundational: T006, T007, T008, T009, T010 em paralelo (após T003).
- US1 testes: T012, T013, T014, T016, T017 em paralelo (T015 é o IT principal, mesmo container). US1 impl: T018, T019, T020 em paralelo, depois T021.
- US2: T023, T024, T026 em paralelo; T027, T028, T029 em paralelo; depois T030 → T031.
- US3: T033 e T034 em paralelo.
- Polish: T037, T038, T039 em paralelo.

```bash
# Exemplo US1 (testes RED em paralelo):
Task: "BalanceTest em TEST/domain/BalanceTest.java"
Task: "PostingTest em TEST/domain/PostingTest.java"
Task: "EnumParityTest em TEST/service/EnumParityTest.java"
Task: "LedgerAppendOnlyIT em TEST/LedgerAppendOnlyIT.java"
Task: "PostingConcurrencyIT em TEST/PostingConcurrencyIT.java"
```

## Implementation Strategy

1. **MVP = Setup + Foundational + US1**: prova o coração contábil (partidas dobradas, idempotência, lock ordenado, append-only). Parar e validar com `./mvnw verify` e evidência RED/GREEN (T022).
2. Adicionar **US2** (contas via HTTP), validar; depois **US3** (leitura/extrato).
3. Polish (ADRs 032–034, docs, reviews, revisão humana) antes do único `git push` (1 PR = 1 passada de CI; sem push parcial).
4. Cada tarefa = 1 commit local pequeno; nunca `UPDATE`/`DELETE` em `ledger_entries` em código ou teste (limpeza por `external_id` único e deltas).

## Notes

- Fora do escopo (de propósito): `credit_reserved`/reserva de crédito, mudança de `status`, FK ledger→`transactions`/`pix_receipts`, filtro de idempotência HTTP e autenticação (Onda 2), qualquer fluxo de pagamento.
- Conflicts #1–#7 do plan.md estão aplicados com os **defaults provisórios**; se o desenvolvedor decidir diferente, ajustar T006/T007 (#1), T018 (#5), T012/T018 (#6) e a rota `{id}` (#7) antes de implementar.
