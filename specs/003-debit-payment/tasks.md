# Tasks: Pagamento no débito com captura imediata

**Input**: `/specs/003-debit-payment/` (spec.md, plan.md, research.md, data-model.md, contracts/, quickstart.md)

**Prerequisites**: Conflicts 1–6 aceitos e registrados no ADR 035 (`docs/DECISIONS.md`). Risco **Crítico**.

**Tests**: OBRIGATÓRIOS (`AGENTS.md` regra 12 + `tdd-gate`). O teste vem antes do código e precisa falhar (RED). A evidência RED/GREEN vai para `specs/003-debit-payment/review.md`.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: arquivos diferentes, sem dependência de task incompleta
- **[Story]**: US1 a US4 da spec.md

## Regras para todas as tasks

- Caminhos relativos à raiz do repositório.
- **RED válido é falha de asserção, não erro de compilação.** Se o teste cita um tipo que ainda não existe, crie só a assinatura (corpo que lança `UnsupportedOperationException` ou devolve valor neutro), rode, registre a falha e só então implemente.
- Os ITs de `payment` usam apenas `MockMvc`, SQL e os helpers da base; assim compilam antes das classes de `payment`.
- Teste que já nasce verde é **caracterização**: registre com esse nome e prove com uma mutação temporária. Não declare RED.
- ITs contam linhas pela chave, pelo uuid ou por conta, nunca pelo total da tabela.
- Dinheiro em `long`/`BIGINT` centavos. MyBatis só com `#{}`. `payment/domain` sem Spring, MyBatis ou Jackson. Nenhuma dependência nova no `pom.xml`. Nunca `UPDATE`/`DELETE` em `ledger_entries`.
- Não alterar `spec.md`, `plan.md`, ADRs nem `checklists/`. Contradição nova: parar e perguntar.
- Rodar um IT: `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='<Classe>'`.

---

## Phase 1: Setup

- [X] T001 Rodar `./mvnw verify` (Docker ligado) e confirmar a base verde antes de qualquer mudança. Criar `specs/003-debit-payment/review.md` com uma tabela de evidência: task, teste, critério (FR/SC), RED (comando e falha), GREEN (comando e resultado).

---

## Phase 2: Foundational (bloqueia todas as stories)

**Purpose**: esquema, acréscimos à porta de `accounting`, estados e outbox.

- [X] T002 Escrever o RED em `src/test/java/dev/pedrolucazx/aetherpay/accounting/SchemaConstraintsIT.java`:
  - `migrationsExecuted` passa de 3 para 6;
  - `INSERT` em `ledger_entries` com `transaction_id` inexistente é rejeitado por `fk_ledger_transaction` (FR-020);
  - uma linha inválida em `transactions` para cada `CHECK`: `ck_tx_amount`, `ck_tx_captured`, `ck_tx_refunded`, `ck_tx_rejection` (este nos dois sentidos: `REJECTED` sem código e `CAPTURED` com código);
  - banco novo migrado até a V5 (`Flyway.configure().target("5")`) com um lançamento órfão: a V6 falha e o lançamento continua lá, sem correção de dados (FR-020).
- [X] T003 Criar `src/main/resources/db/migration/V4__payment_transactions.sql`: tabela `transactions` com o DDL completo de `docs/requirements/03-spec.md` §3 (todas as colunas, `fk_tx_source`, `fk_tx_target`, `fk_tx_parent`, índices, InnoDB, `utf8mb4_bin`), mais:
  - `CONSTRAINT ck_tx_amount CHECK (amount_cents > 0)`
  - `CONSTRAINT ck_tx_captured CHECK (captured_amount_cents BETWEEN 0 AND amount_cents)`
  - `CONSTRAINT ck_tx_refunded CHECK (refunded_amount_cents BETWEEN 0 AND captured_amount_cents)`
  - `CONSTRAINT ck_tx_rejection CHECK ((status = 'REJECTED') = (rejection_code IS NOT NULL))`
- [X] T004 Criar `src/main/resources/db/migration/V5__transactional_outbox.sql` com o DDL de `transactional_outbox` de `docs/requirements/03-spec.md` §3, sem alteração.
- [X] T005 Criar a V6 e ajustar a base de testes **na mesma task**, porque a FK quebra todo IT da #2 que usa `transaction_id = 1`:
  - `src/main/resources/db/migration/V6__ledger_transaction_fk.sql`: um único `ALTER TABLE ledger_entries` com `ADD INDEX idx_ledger_transaction (transaction_id)` e `ADD CONSTRAINT fk_ledger_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(id)`, sem `ON DELETE`/`ON UPDATE` (research D9);
  - `src/test/java/dev/pedrolucazx/aetherpay/accounting/MySqlIntegrationIT.java`: classe `public abstract`; `@BeforeEach` que semeia `transactions` com `id = 1` se ainda não existir, usando duas contas `SYSTEM` como origem e destino e valores que passam nos `CHECK`s (sem `INSERT IGNORE`, que esconderia a violação);
  - na mesma classe, dois helpers `protected`: um devolve o `external_id` de uma conta pelo id; o outro credita uma `CHECKING` por lançamento balanceado (`DEBIT PIX_CLEARING` / `CREDIT` conta, `PIX_RECEIPT`, `transactionId = 1`) via `PostingService`. Escolher nomes que não colidam com métodos das subclasses.

  Deixa T002 verde. Rodar todos os `*IT` da #2.
- [X] T006 [P] Escrever o RED de `lockBalances`:
  - `src/test/java/dev/pedrolucazx/aetherpay/accounting/service/PostingServiceTest.java`: ids fora de ordem e repetidos chegam ao `BalanceMapper` em `account_id ASC` e sem repetição; o retorno segue a mesma ordem; saldo ausente → `IllegalStateException`;
  - `src/test/java/dev/pedrolucazx/aetherpay/accounting/PostingServiceIT.java`: chamada fora de transação → `IllegalTransactionStateException`.
- [X] T007 Implementar `List<BalanceView> lockBalances(Collection<Long> accountIds)` em `src/main/java/dev/pedrolucazx/aetherpay/accounting/service/PostingService.java`, com `@Transactional(propagation = Propagation.MANDATORY)`, reaproveitando `BalanceMapper.lockBalancesForUpdate` e o tratamento de saldo ausente de `post()`. O comportamento de `post()` não muda; timeout de lock sobe sem tradução. Deixa T006 verde.
- [X] T008 [P] Escrever o RED de `findReference` em `src/test/java/dev/pedrolucazx/aetherpay/accounting/service/AccountServiceTest.java`: conta existente → id, tipo e `active = true`; `BLOCKED` e `SUSPENDED` → `active = false`; inexistente → `Optional.empty()`; `externalId` fora do padrão → `AccountingException(VALIDATION_ERROR)`.
- [X] T009 Criar `src/main/java/dev/pedrolucazx/aetherpay/accounting/service/AccountReference.java` (`record AccountReference(long accountId, AccountKind kind, boolean active)`, com o `AccountKind` de `service`) e `Optional<AccountReference> findReference(String externalId)`, `@Transactional(readOnly = true)`, em `src/main/java/dev/pedrolucazx/aetherpay/accounting/service/AccountService.java`. Deixa T008 verde.
- [X] T010 [P] Escrever o RED em `src/test/java/dev/pedrolucazx/aetherpay/payment/domain/TransactionStatusTest.java`: teste parametrizado com os 100 pares (10 × 10) contra a tabela da spec §2.1 escrita no próprio teste, incluindo os cinco estados finais sem saída (FR-011, SC-006).
- [X] T011 Implementar `src/main/java/dev/pedrolucazx/aetherpay/payment/domain/TransactionStatus.java`: os 10 estados e `canTransitionTo(TransactionStatus next)`, com a tabela inteira de `specs/003-debit-payment/data-model.md`. Deixa T010 verde.
- [X] T012 [P] Criar em `src/main/java/dev/pedrolucazx/aetherpay/payment/domain/`:
  - `PaymentMethod.java`: `PIX, CREDIT_CARD, DEBIT_CARD`;
  - `PaymentErrorCode.java`: `VALIDATION_ERROR, ACCOUNT_NOT_FOUND, INSUFFICIENT_FUNDS_OR_LIMIT, ACCOUNT_NOT_ACTIVE, IDEMPOTENCY_KEY_CONFLICT, SERVICE_UNAVAILABLE, INTERNAL_ERROR`;
  - `PaymentException.java`: `RuntimeException` com `PaymentErrorCode code()`; a mensagem não contém a chave de idempotência.
- [X] T013 [P] Escrever o RED em `src/test/java/dev/pedrolucazx/aetherpay/infrastructure/OutboxServiceIT.java` (estende `MySqlIntegrationIT`): dentro de uma transação, `append` grava uma linha `PENDING` com `event_id`, `aggregate_type`, `aggregate_id`, `event_type` e `payload` JSON; com rollback do chamador, nenhuma linha fica; fora de transação → `IllegalTransactionStateException`.
- [X] T014 Implementar a escrita do outbox (depende de T004). Deixa T013 verde:
  - `src/main/java/dev/pedrolucazx/aetherpay/infrastructure/repository/OutboxMapper.java` e `src/main/resources/mappers/infrastructure/OutboxMapper.xml`: um `INSERT`, com parâmetros simples (`@Param`), porque A2 proíbe `repository` de importar `service`;
  - `src/main/java/dev/pedrolucazx/aetherpay/infrastructure/service/OutboxService.java`: `append(String eventId, String aggregateType, String aggregateId, String eventType, Object payload)`, `Propagation.MANDATORY`, serializando com o `JsonMapper` do Spring; falha de serialização → `IllegalStateException`; linhas afetadas ≠ 1 → `IllegalStateException`;
  - `src/test/java/dev/pedrolucazx/aetherpay/AetherpayApplicationTests.java`: `@MockitoBean OutboxMapper`.

**Checkpoint**: `./mvnw verify` verde, com todos os ITs da #2 e A1–A6.

---

## Phase 3: User Story 1 - Pagar no débito com saldo suficiente (Priority: P1) 🎯 MVP (com US2)

**Goal**: `POST /payments` captura na hora e grava transação, saldos, ledger e evento no mesmo commit.

**Independent Test**: `CHECKING` com saldo 2000 paga 2000 → `201 CAPTURED`, saldo 0, um lançamento balanceado de 2000.

**Limite de propósito**: esta fase implementa só o caminho da captura. Não antecipar recusa (US2) nem repetição (US3), senão os testes dessas stories nascem verdes. O estado intermediário não vai para o `main`: tudo sai em um único PR.

### Tests for User Story 1 (escrever primeiro; devem FALHAR)

- [X] T015 [US1] Criar `src/test/java/dev/pedrolucazx/aetherpay/payment/DebitPaymentIT.java` (estende `MySqlIntegrationIT`, `@AutoConfigureMockMvc`) e registrar o RED:
  - C2.2, segunda metade: saldo 2000, paga 2000 → `201` com o corpo de `specs/003-debit-payment/contracts/payments-http.md`, linha `CAPTURED` com `captured_amount_cents = 2000`, saldo 0 (US1-1, SC-001);
  - ledger: um único `posting_id` com duas pernas `PURCHASE_CAPTURE` de 2000, `DEBIT` em `CHECKING` e `CREDIT` em `ACQUIRER_CLEARING`, ligadas à transação, `posting_key` = `capture-<transaction_uuid>:debit` e `:credit` (US1-2, FR-003);
  - saldo do `MERCHANT` não muda (US1-3);
  - outbox: uma linha `PENDING` com as colunas e o `payload` de `specs/003-debit-payment/contracts/payment-captured-event.md`; nem o payload nem a resposta HTTP trazem id interno (FR-008, FR-019);
  - comprador ou lojista inexistente → `404 ACCOUNT_NOT_FOUND`; tipo errado de cada lado → `400 VALIDATION_ERROR`; uma conta inexistente e a outra de tipo errado → `404`; nenhuma linha para a chave (FR-009);
  - `buyerAccountId` ou `merchantAccountId` fora do formato de `external_id` (ex.: com espaço) → `400 VALIDATION_ERROR` em `application/problem+json`, sem linha para a chave. Só o IT prova isso, porque quem valida é `accounting` e o advice global dele responde;
  - atomicidade (FR-004): com `transactional_outbox` renomeada durante o teste (`RENAME TABLE`, restaurada em `finally`) → `500 INTERNAL_ERROR`, sem transação, sem ledger e com saldo intacto;
  - datas (research D7): `TIMESTAMPDIFF(SECOND, created_at, captured_at)` entre −5 e 5, calculado **em SQL**. Trocar o fuso padrão da JVM para `Asia/Tokyo` em `@BeforeAll`, antes de o contexto abrir conexões, e restaurar em `@AfterAll`;
  - log (FR-023): com `OutputCaptureExtension`, a saída traz uuid e estado e não traz a chave nem o corpo.
- [X] T016 [US1] Criar `src/test/java/dev/pedrolucazx/aetherpay/payment/domain/TransactionTest.java` e registrar o RED: nasce `INITIATED`; captura leva a `CAPTURED` com `capturedAmountCents = amountCents` e `capturedAt`; capturar uma transação `REJECTED` ou já `CAPTURED` lança `IllegalStateException` e não altera o original.
- [X] T017 [US1] Criar `src/test/java/dev/pedrolucazx/aetherpay/payment/web/PaymentControllerWebTest.java` (`@WebMvcTest(PaymentController.class)`, `@MockitoBean PaymentService`), com as assinaturas mínimas de `PaymentController`, `PaymentService` e `PayCommand`, e registrar o RED:
  - `201` com o corpo do contrato, sem `Location`; `installments` ausente equivale a `1`;
  - `400 VALIDATION_ERROR`, sem chamar o serviço: header ausente, vazio, com espaço, com caractere não ASCII e com 129 caracteres; `amountCents` nulo, zero, negativo e decimal; conta ausente; meio ausente, `PIX`, `CREDIT_CARD` e desconhecido; `installments: 2`; JSON malformado;
  - chave com 1 e com 128 caracteres é aceita;
  - falha técnica: `CannotAcquireLockException`, `DataAccessResourceFailureException`, `RecoverableDataAccessException`, `CannotCreateTransactionException` e `MyBatisSystemException` causada por `CannotGetJdbcConnectionException` → `503 SERVICE_UNAVAILABLE`; outra `DataAccessException` e `IllegalStateException` → `500 INTERNAL_ERROR` (FR-017);
  - `DuplicateKeyException` cuja mensagem contém a chave → `500`, e o log capturado **não** contém a chave (FR-023);
  - todo erro é `application/problem+json` com `code`, sem SQL, stack trace ou nome de classe (FR-010).

### Implementation for User Story 1

- [X] T018 [US1] Implementar `src/main/java/dev/pedrolucazx/aetherpay/payment/domain/Transaction.java`: record imutável com as colunas usadas no débito (`id` nulo antes do `INSERT`), criação em `INITIATED`, `capture(LocalDateTime capturedAt)` e um único método privado de mudança de estado que consulta `canTransitionTo`. Deixa T016 verde.
- [X] T019 [US1] Criar `src/main/java/dev/pedrolucazx/aetherpay/payment/repository/TransactionMapper.java` e `src/main/resources/mappers/payment/TransactionMapper.xml`: `insert(Transaction)` e `findByIdempotencyKey(String)`, com `resultMap` explícito e sem JOIN em tabela de `accounting`. O id gerado vem da releitura, não de `useGeneratedKeys` (o record é imutável). Acrescentar `@MockitoBean TransactionMapper` em `src/test/java/dev/pedrolucazx/aetherpay/AetherpayApplicationTests.java`.
- [X] T020 [P] [US1] Implementar `src/main/java/dev/pedrolucazx/aetherpay/payment/service/PayCommand.java`: record cujo construtor compacto valida e lança `PaymentException(VALIDATION_ERROR)`. Regras: `Idempotency-Key` "obrigatória, `[\x21-\x7E]{1,128}`"; `buyerAccountId` e `merchantAccountId` obrigatórios (o formato é validado por `accounting`); `amountCents` "obrigatório, inteiro `> 0`"; `paymentMethod` "obrigatório, `DEBIT_CARD`"; `installments` "ausente ou `1`", normalizado para `1`. A validação fica aqui para o controller recusar a entrada antes do serviço.
- [X] T021 [P] [US1] Criar `src/main/java/dev/pedrolucazx/aetherpay/payment/service/PaymentCapturedEvent.java`: record com os campos de `specs/003-debit-payment/contracts/payment-captured-event.md`; `capturedAt` é `Instant`, obtido da linha relida com `toInstant(ZoneOffset.UTC)`.
- [X] T022 [US1] Implementar `src/main/java/dev/pedrolucazx/aetherpay/payment/service/DebitCaptureService.java` (`execute`, `@Transactional`, bean próprio). Recebe o `PayCommand` (os `external_id` do evento) e os ids internos. Ordem obrigatória:
  1. `PostingService.lockBalances([CHECKING, ACQUIRER_CLEARING])` é o **primeiro comando SQL**; os ids chegam prontos do `PaymentService`, inclusive o de `ACQUIRER_CLEARING`;
  2. cria a `Transaction` e captura no domínio, com `LocalDateTime.now(ZoneOffset.UTC)` truncado para segundos;
  3. `INSERT` já no estado final e releitura pela chave; linhas afetadas ≠ 1 ou linha não encontrada → `IllegalStateException`;
  4. `PostingService.post` com `eventId = capture-<transaction_uuid>`, descrição `Captura débito`, o id relido e as pernas `debit` e `credit` de `specs/003-debit-payment/contracts/accounting-port.md`;
  5. `OutboxService.append` com o mesmo `eventId`;
  6. devolve a linha relida. Sem I/O externo (FR-018).
- [X] T023 [US1] Implementar `src/main/java/dev/pedrolucazx/aetherpay/payment/service/PaymentService.java`: `Transaction pay(PayCommand)`, **sem** `@Transactional`. Faz `findReference` do comprador e do lojista; ausente → `ACCOUNT_NOT_FOUND`; comprador que não é `CHECKING` ou lojista que não é `MERCHANT` → `VALIDATION_ERROR`; resolve `systemAccountId(ACQUIRER_CLEARING)`; chama `DebitCaptureService.execute`; depois do commit, loga só uuid e estado.
- [X] T024 [US1] Implementar `src/main/java/dev/pedrolucazx/aetherpay/payment/web/PaymentRequest.java`, `src/main/java/dev/pedrolucazx/aetherpay/payment/web/PaymentResponse.java` e `src/main/java/dev/pedrolucazx/aetherpay/payment/web/PaymentController.java`: `POST /payments`, header `Idempotency-Key` obrigatório, `amountCents` como `Long` e `installments` como `Integer`, `201` sem `Location`, `@Tag` e `@Operation` em português. O `external_id` das contas na resposta vem do pedido.
- [X] T025 [US1] Implementar `src/main/java/dev/pedrolucazx/aetherpay/payment/web/PaymentExceptionHandler.java`: `@RestControllerAdvice(assignableTypes = PaymentController.class)` com `@Order(Ordered.HIGHEST_PRECEDENCE)`. Deixa T015 e T017 verdes:
  - `PaymentException` → status por código (`400`, `404`, `409`, `422`, `503`, `500`), com `title` e `detail` fixos por código;
  - header ausente e corpo ilegível → `400 VALIDATION_ERROR`;
  - `503` se a exceção ou alguma causa for `TransientDataAccessException`, `RecoverableDataAccessException`, `DataAccessResourceFailureException` ou `CannotCreateTransactionException`. Percorrer as causas é necessário: fora de transação, o MyBatis embrulha a falha de conexão em `MyBatisSystemException`;
  - demais `DataAccessException`, `TransactionException` e `IllegalStateException` → `500`;
  - logar a falha técnica com a causa, **exceto** `DuplicateKeyException`: dela, só a classe, sem mensagem nem causa (FR-023);
  - sem handler de `Exception`, e sem tratar `AccountingException` (A3; o advice de `accounting` a traduz).
- [X] T026 [US1] Rodar `./mvnw verify` e gravar RED/GREEN de T015–T017 em `specs/003-debit-payment/review.md`.

**Checkpoint**: captura funciona de ponta a ponta.

---

## Phase 4: User Story 2 - Recusar pagamento sem capacidade (Priority: P1) 🎯 MVP (com US1)

**Goal**: recusa com motivo, gravada como `REJECTED` na mesma transação, sem mover dinheiro.

**Independent Test**: saldo 2000, tenta 2500 → `422`, `REJECTED` persistida, saldo 2000 e nenhum lançamento.

### Tests for User Story 2 (escrever primeiro; devem FALHAR)

- [ ] T027 [US2] Estender `src/test/java/dev/pedrolucazx/aetherpay/payment/DebitPaymentIT.java` e registrar o RED:
  - **C2.2 completo, o menor teste que falha da issue**: saldo 2000; 2500 → `422 INSUFFICIENT_FUNDS_OR_LIMIT` com `transactionId` e `transactionStatus: REJECTED`, linha com `rejection_code` e `captured_amount_cents = 0`, saldo 2000, zero ledger e zero outbox; depois 2000 com chave nova → `CAPTURED` e a linha recusada não muda (US2-1, US2-2, US2-4, SC-002);
  - comprador `BLOCKED` e `SUSPENDED` com saldo, e lojista `BLOCKED` e `SUSPENDED` → `422 ACCOUNT_NOT_ACTIVE`, `REJECTED`, nada se move (US2-3);
  - comprador `BLOCKED` e sem saldo → `ACCOUNT_NOT_ACTIVE` (FR-006);
  - o log da recusa traz uuid, estado e código, sem a chave (FR-023).
- [ ] T028 [P] [US2] Estender `src/test/java/dev/pedrolucazx/aetherpay/payment/domain/TransactionTest.java` e registrar o RED da decisão do débito: comprador ou lojista não ativo → `ACCOUNT_NOT_ACTIVE`; `available < amount` → `INSUFFICIENT_FUNDS_OR_LIMIT`; os dois juntos → `ACCOUNT_NOT_ACTIVE`; `available == amount` → `CAPTURED`; recusa tem `capturedAmountCents = 0` e `capturedAt` nulo.
- [ ] T029 [P] [US2] Estender `src/test/java/dev/pedrolucazx/aetherpay/payment/web/PaymentControllerWebTest.java` e registrar o RED: `PaymentRejectedException` com cada motivo → `422` com `title`, `detail`, `code`, `transactionId` e `transactionStatus` do contrato; nenhum outro erro traz `transactionId`.

### Implementation for User Story 2

- [ ] T030 [US2] Acrescentar a decisão do débito a `src/main/java/dev/pedrolucazx/aetherpay/payment/domain/Transaction.java`, nesta ordem: status das contas → saldo → captura; `INITIATED → REJECTED` passa pelo mesmo método de mudança de estado. Deixa T028 verde.
- [ ] T031 [US2] Criar `src/main/java/dev/pedrolucazx/aetherpay/payment/domain/PaymentRejectedException.java` (estende `PaymentException`; leva uuid e estado) e tratá-la em `src/main/java/dev/pedrolucazx/aetherpay/payment/web/PaymentExceptionHandler.java`, com as propriedades `transactionId` e `transactionStatus`. Deixa T029 verde.
- [ ] T032 [US2] Alterar `src/main/java/dev/pedrolucazx/aetherpay/payment/service/DebitCaptureService.java`: `execute` passa a receber se cada conta está ativa (ajustar a chamada em `src/main/java/dev/pedrolucazx/aetherpay/payment/service/PaymentService.java`) e decide com esses status e o saldo devolvido por `lockBalances`; `REJECTED` grava só a transação e **retorna** normalmente, para o commit ocorrer. Lançar exceção ali apagaria a linha. Nenhuma regra de negócio desfaz a transação depois do `INSERT` (ADR 035).
- [ ] T033 [US2] Alterar `src/main/java/dev/pedrolucazx/aetherpay/payment/service/PaymentService.java`: **depois do commit**, logar uuid, estado e código e lançar `PaymentRejectedException` se o resultado for `REJECTED`. Deixa T027 verde.
- [ ] T034 [US2] Rodar `./mvnw verify` e gravar RED/GREEN de T027–T029 em `specs/003-debit-payment/review.md`.

**Checkpoint**: MVP (US1 + US2) completo e testável.

---

## Phase 5: User Story 3 - Repetir a requisição sem pagar duas vezes (Priority: P2)

**Goal**: mesma chave e conteúdo devolvem o resultado original; conteúdo diferente dá `409`.

**Independent Test**: enviar o mesmo pagamento duas vezes, em sequência e em paralelo → uma transação, um lançamento, um débito e respostas iguais.

US3-5 (sem chave → `400`) já está coberto em T017, porque `idempotency_key` é `NOT NULL` desde a US1.

### Tests for User Story 3 (escrever primeiro; devem FALHAR)

- [ ] T035 [P] [US3] Criar `src/test/java/dev/pedrolucazx/aetherpay/payment/PaymentIdempotencyIT.java` (estende `MySqlIntegrationIT`, `@AutoConfigureMockMvc`) e registrar o RED:
  - repetir uma captura → `201` com corpo idêntico; uma transação, um lançamento, um evento e um débito (US3-1);
  - repetir uma recusa depois de a conta receber saldo → `422` com corpo idêntico (US3-2);
  - mesma chave mudando comprador, lojista ou valor → `409 IDEMPOTENCY_KEY_CONFLICT`, sem gravar nada (US3-4, FR-015). Meio e parcelas diferentes dão `400` nesta feature, porque o formato tem precedência;
  - mesma chave com `installments` ausente e depois `1` → repetição, não conflito;
  - chave já usada com conta inexistente ou de tipo errado → `409`; chave já usada com conta em formato inválido → `400` (precedência do FR-009);
  - chave usada em `400` e em `404` continua livre: corrigido o pedido, a mesma chave captura (FR-013).
- [ ] T036 [P] [US3] Criar `src/test/java/dev/pedrolucazx/aetherpay/payment/PaymentConcurrencyIT.java` (estende `MySqlIntegrationIT`, `@AutoConfigureMockMvc`, threads liberadas juntas por `CountDownLatch`, espera com limite de tempo) e registrar o RED:
  - 8 threads, mesma chave, saldo **insuficiente**: uma linha `REJECTED`, 8 respostas iguais e nenhum 5xx. É o teste do deadlock da research D1;
  - 8 threads, mesma chave, saldo suficiente: 8 respostas iguais, uma transação e um débito (US3-3, SC-003);
  - mesma chave com dois compradores ao mesmo tempo: um resultado e um `409`.
- [ ] T037 [US3] Estender `src/test/java/dev/pedrolucazx/aetherpay/payment/domain/TransactionTest.java` e registrar o RED da comparação de conteúdo: igual só quando origem, destino, valor, meio e parcelas coincidem; um caso por campo diferente, incluindo meio e parcelas.

### Implementation for User Story 3

- [ ] T038 [US3] Acrescentar a comparação de conteúdo a `src/main/java/dev/pedrolucazx/aetherpay/payment/domain/Transaction.java`, sem hash (research D3). Deixa T037 verde.
- [ ] T039 [US3] Alterar `src/main/java/dev/pedrolucazx/aetherpay/payment/service/PaymentService.java`. Deixa T035 e T036 verdes:
  - depois dos dois `findReference` e **antes** de avaliar conta ausente ou tipo, buscar pela chave: conteúdo igual → resultado original (se `REJECTED`, `PaymentRejectedException` com os dados gravados); diferente, ou com conta ausente → `IDEMPOTENCY_KEY_CONFLICT`;
  - capturar `DuplicateKeyException` em volta de `DebitCaptureService.execute`, já fora da transação desfeita, e reler pela chave: achou → mesma regra acima; não achou → relançar a exceção original. Não interpretar a mensagem do MySQL nem registrá-la em log.
- [ ] T040 [US3] Rodar `./mvnw verify` e gravar RED/GREEN de T035–T037 em `specs/003-debit-payment/review.md`.

**Checkpoint**: repetição segura, em sequência e em paralelo.

---

## Phase 6: User Story 4 - Pagamentos simultâneos disputando o mesmo saldo (Priority: P2)

**Goal**: provar que o lock ordenado impede saldo negativo, débito perdido e deadlock.

**Independent Test**: saldo 5000, dois pagamentos simultâneos de 3000 → um `CAPTURED`, um `REJECTED`, saldo 2000.

O lock existe desde a US1, então estes testes são de **caracterização** e a prova é a mutação de T042. Se algum falhar, a correção vai em `src/main/java/dev/pedrolucazx/aetherpay/payment/service/DebitCaptureService.java`, sem retry automático.

- [ ] T041 [US4] Estender `src/test/java/dev/pedrolucazx/aetherpay/payment/PaymentConcurrencyIT.java`:
  - saldo 5000, dois pagamentos de 3000 com chaves diferentes: um `201`, um `422 INSUFFICIENT_FUNDS_OR_LIMIT`, saldo 2000 (US4-1). Repetir em 20 rodadas com contas novas, porque um único par pode se serializar por acaso;
  - pelo menos 8 pagamentos simultâneos de vários compradores, com contas compartilhadas: nenhum 5xx, nenhum deadlock, nenhuma `CHECKING` negativa; saldo de cada conta = resultado das suas pernas, e Σ `DEBIT` = Σ `CREDIT` por `posting_id` (US4-2, SC-004, SC-005);
  - outra conexão retém `SELECT ... FOR UPDATE` no saldo do comprador até a resposta chegar: `503 SERVICE_UNAVAILABLE` e nenhuma linha para a chave; liberado o lock, a mesma chave captura (FR-017).
- [ ] T042 [US4] Provar que T041 detecta regressão: remover temporariamente o `FOR UPDATE` de `lockBalancesForUpdate` em `src/main/resources/mappers/accounting/BalanceMapper.xml`, confirmar que o teste do saldo 5000 falha (sintoma esperado: `500` no lugar do `422`, porque `BalanceMapper.update` confere `version`), desfazer a mutação e conferir com `git diff` que o arquivo voltou ao original. Registrar o resultado em `specs/003-debit-payment/review.md`.

**Checkpoint**: as quatro stories passam em `./mvnw verify`.

---

## Phase 7: Polish & Cross-Cutting Concerns

- [ ] T043 [P] Atualizar `docs/requirements/03-spec.md` §3: os quatro `CHECK`s de `transactions`, `idx_ledger_transaction` e `fk_ledger_transaction`. O comentário "Sem FK" passa a valer só para `pix_receipts`, até a #5. Na §5.1: `@RestControllerAdvice` por módulo e escrita do outbox em `infrastructure/` (ADR 035).
- [ ] T044 [P] Atualizar `docs/API.md`: `POST /payments`, header `Idempotency-Key`, regra de repetição e os códigos `IDEMPOTENCY_KEY_CONFLICT`, `SERVICE_UNAVAILABLE` e `INTERNAL_ERROR`.
- [ ] T045 [P] Atualizar `docs/ARCHITECTURE.md`: estado atual do módulo `payment`, idempotência por `UNIQUE` até a Onda 2, advice por módulo e escrita do outbox em `infrastructure/`.
- [ ] T046 [P] Atualizar `docs/SECURITY.md`: `POST /payments` sem credencial até a Onda 2, com a condição de não expor a API publicamente, e a regra de não logar a chave de idempotência.
- [ ] T047 Rodar `./mvnw verify` completo. Conferir que o `pom.xml` não mudou e que nenhum arquivo fora do escopo foi alterado. Se falhar duas vezes no mesmo ponto, acionar o consult gate.
- [ ] T048 Executar a verificação manual de `specs/003-debit-payment/quickstart.md` §4 e registrar o resultado em `specs/003-debit-payment/review.md`.
- [ ] T049 Reviews independentes, por agentes que não escreveram o código: `adr-compliance-checker`, `code-reviewer`, `security-review`, `database-optimizer`, `silent-failure-hunter` e `pr-test-analyzer`. Salvar os achados em `specs/003-debit-payment/review.md`, corrigir os procedentes e repetir T047.
- [ ] T050 Consult ao tier forte e **revisão humana obrigatória** (risco Crítico), registrados em `specs/003-debit-payment/review.md`. Só depois disso, um único `git push`, e só com o pedido do desenvolvedor.

---

## Dependencies & Execution Order

```text
T001 → T002 → T003 → T004 → T005 ─┬─ T006 → T007 ─┐
                                  ├─ T008 → T009 ─┤
                                  ├─ T010 → T011 ─┼→ US1 (T015–T026) → US2 (T027–T034)
                                  ├─ T012 ────────┤       → US3 (T035–T040) → US4 (T041–T042) → Polish
                                  └─ T013 → T014 ─┘
```

- **As stories são sequenciais.** US2 e US3 estendem `PaymentService` e `Transaction` da US1; a US4 usa captura e recusa. Cada uma é testável sozinha no seu checkpoint, mas não dá para implementá-las em paralelo.
- US1: T015–T017 (RED) → T018 → T019 → T020 e T021 → T022 → T023 → T024 → T025 → T026. T017 cria as assinaturas que T020, T023 e T024 completam.
- US2: T027–T029 (RED) → T030 → T031 → T032 → T033 → T034.
- US3: T035–T037 (RED) → T038 → T039 → T040.
- Arquivos editados em mais de uma story, sem paralelismo entre fases: `DebitPaymentIT`, `PaymentConcurrencyIT`, `PaymentControllerWebTest`, `TransactionTest`, `Transaction`, `PaymentService`, `DebitCaptureService` e `PaymentExceptionHandler`.

## Parallel Opportunities

Os ITs sobem containers e o Maven usa o mesmo `target/`: paralelize a escrita, não a execução no mesmo checkout.

```text
Foundational (depois de T005): T006, T008, T010, T012, T013
US1 (depois de T019):          T020, T021
US2 (depois de T027):          T028, T029
US3 (depois de T034):          T035, T036
US4:                           nenhuma (T042 depende de T041)
Polish (depois de T042):       T043, T044, T045, T046
```

## Cobertura

| Requisito | Tasks |
|---|---|
| FR-001, FR-005 | T017, T020, T024 |
| FR-002, FR-003 | T015, T018, T022 |
| FR-004 | T013, T015, T022 |
| FR-006, FR-007 | T027, T028, T030, T032 |
| FR-008, FR-010 | T015, T017, T025, T029, T031 |
| FR-009 | T015, T017, T023, T035, T039 |
| FR-011, FR-012 | T010, T011, T016, T018, T022, T030 |
| FR-013, FR-014, FR-015 | T017, T020, T035, T036, T037, T038, T039 |
| FR-016 | T006, T007, T022, T041, T042 |
| FR-017 | T017, T025, T041 |
| FR-018 | T022, T049 |
| FR-019 | T013, T014, T015, T021, T022 |
| FR-020 | T002, T005 |
| FR-021 | A1–A6 em todo `./mvnw test`; T047 |
| FR-022 | T005 (crédito só no helper de teste), T047 |
| FR-023 | T015, T017, T025, T027, T039 |
| SC-001 a SC-006 | T015; T027; T036; T041; T041; T010 |

## Implementation Strategy

1. **MVP = Setup + Foundational + US1 + US2.** As duas stories são P1: captura sem recusa registrada não atende à issue.
2. **US3 é obrigatória antes do PR**, apesar de P2: a regra inegociável 7 exige mutação idempotente.
3. US4 prova a concorrência; depois, Polish.
4. Commits locais pequenos, por task ou grupo lógico, sem push parcial e sem coautoria de IA. Um PR para a feature inteira.

## Notes

- `OutboxServiceIT` não está na árvore de arquivos do plano. Entrou para provar `MANDATORY` e o rollback do outbox, que servirão também à #14.
- `RecoverableDataAccessException` não está na lista da research D8. Entrou no `503` porque o ADR 035 classifica falha de conexão como repetível, e o Connector/J pode sinalizar queda de conexão com `SQLRecoverableException`.
- `DuplicateKeyException` é logada sem mensagem nem causa. A research D8 manda logar toda falha técnica com a causa, mas o FR-023 prevalece: a mensagem do MySQL traz a chave.
- CHK010 e CHK025 de `specs/003-debit-payment/checklists/payment-integrity.md` seguem abertos e são decisão do desenvolvedor. `/speckit-implement` lê o estado dos checklists como gate. Se o CHK010 mudar o contrato da recusa, ajustar T027, T029 e T031.
- Fora do escopo: crédito, Pix, filtro geral de idempotência, estorno, publicação no Kafka, `GET /payments/{id}`, autenticação e entrada de saldo.
