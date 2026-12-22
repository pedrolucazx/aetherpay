# Implementation Plan: Pagamento no débito com captura imediata

**Branch**: `003-debit-payment` | **Date**: 2026-12-22 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/003-debit-payment/spec.md` (issue #3; RF-02, RF-04, RF-05; ADR 007, 010, 011, 029; spec §1.3, §2.1, §4.0, §4.1). **Risco: Crítico** (saldo, ledger, máquina de estados, idempotência).

## Summary

Primeiro caso de uso do módulo `payment`: `POST /payments` no débito. Numa única transação de banco, o serviço trava os saldos de `CHECKING` e `ACQUIRER_CLEARING` em ordem de `account_id`, decide sob o lock e grava a transação **já no estado final**. Se `CAPTURED`, grava também o lançamento (porta `PostingService`) e o evento em `transactional_outbox`. Se `REJECTED`, grava só a transação e faz commit. A chave de idempotência é o `UNIQUE` de `transactions.idempotency_key`; a repetição devolve o resultado gravado. Nenhuma dependência nova no `pom.xml`.

## Technical Context

**Language/Version**: Java 21, Spring Boot 4.2.0 Web MVC (`pom.xml`, ADR 001)
**Primary Dependencies**: só as presentes: `mybatis-spring-boot-starter` 4.1.0, Flyway + `flyway-mysql`, `mysql-connector-j`, Jackson 3 (via `webmvc`), `springdoc-openapi` 3.3.0. **Não usados**: Redis, Kafka, Bean Validation (fora do `pom.xml`)
**Storage**: MySQL 8.0 InnoDB, `utf8mb4_bin`, `REPEATABLE READ`, `innodb_lock_wait_timeout=3`, sessão em UTC
**Testing**: JUnit 5 + AssertJ (domínio); `@WebMvcTest` (contrato HTTP); `*IT` com Testcontainers MySQL 8 (failsafe); ArchUnit A1–A6
**Target Platform**: Linux server / Docker Compose; CI GitHub Actions
**Project Type**: web-service, monólito modular (um deployable)
**Performance Goals**: sem meta numérica; o critério é correção sob concorrência (SC-003, SC-004). Vazão fica para a #17
**Constraints**: dinheiro em `long` centavos; transação curta e sem I/O externo; lock ordenado; `domain/` Java puro
**Scale/Scope**: 1 endpoint, 3 migrations, 2 mappers novos, 2 métodos novos na porta de `accounting`

Sem `NEEDS CLARIFICATION`. As escolhas que divergem de um documento estão em **Conflicts**.

## Constitution Check

Fonte: `.specify/memory/constitution.md` v1.1.0 → `AGENTS.md` (regras inegociáveis) e `docs/ARCHITECTURE.md` (vinculante). `docs/DESIGN_SYSTEM.md` não existe: nenhuma restrição de design aplicada.

| Regra | Status |
|---|---|
| 1 dinheiro em `long` centavos | OK: `amountCents` `Long` no request (nulo é erro), `long` no domínio, `BIGINT` no banco |
| 2 ledger append-only | OK: só `PostingService.post`; os triggers da V2 continuam |
| 3 débito = crédito; `posting_key` único | OK: `capture-<transaction_uuid>:debit` e `:credit` |
| 4 lock em `account_id ASC` | OK: `lockBalances` ordena; `post()` retrava as mesmas linhas na mesma ordem |
| 5 sem I/O externo em `@Transactional` | OK: só MySQL |
| 6 estado + evento no mesmo commit | OK: `OutboxService.append` com `MANDATORY`. `REJECTED` não gera evento: a spec §5.4 não define tópico para recusa |
| 7 mutação idempotente | OK: header `Idempotency-Key` + `UNIQUE` (Conflict 2) |
| 8 transição só pela spec §2 | OK: `TransactionStatus.canTransitionTo` com a tabela inteira; teste de todos os pares |
| 9 MyBatis com SQL explícito | OK: XML, só `#{}` |
| 10 fiscal nunca bloqueia | N/A: o evento fica pendente até a #14 |
| 11 segredo e log | OK: loga uuid, estado e código; não loga a chave nem o corpo |
| 12 código + teste, sem dependência nova | OK |
| 13 domínio puro, dependência para dentro | OK: `payment/domain` sem framework (A1, A2) |
| 14 fronteiras de módulo | OK: `payment` usa só `accounting.service` e `infrastructure.service` (A3). Nenhum JOIN em tabela de outro módulo |

**Gate**: passa. **Re-check pós-design**: passa, sem violação nova.

**Ordem obrigatória** (`AGENTS.md`: decisão pendente vira ADR antes do código): decisão dos Conflicts → ADR 035 escrito em `docs/DECISIONS.md` → `/speckit-tasks`.

**Consult gate (risco Crítico)**: este plano só é aceito com revisão humana dos Conflicts e consulta ao tier forte. Review do código por agente que não o escreveu.

## Conflicts (decisão do desenvolvedor)

**Decididos em 2026-12-22: os seis defaults foram aceitos e registrados no ADR 035.** Consulta ao tier forte feita no mesmo dia; os ajustes dela já estão neste plano.

| # | Trechos em disputa | Default do plano | Alternativa |
|---|---|---|---|
| **1** | Spec 003 (Assumptions): "o registro de `REJECTED` precisa de transação própria" e "a porta precisará expor a recusa em `accounting/service`"; ADR 034: "`payment` registra DECLINED em transação própria". **×** `ARCHITECTURE.md`, fluxo de autorização, passo 2: trava → calcula capacidade → grava | Seguir `ARCHITECTURE.md`: decidir sob o lock e gravar a recusa na **mesma** transação, sem exceção nem rollback. O caminho das duas transações dá **deadlock com 3+ requisições na mesma chave**, reproduzido no MySQL 8.0 ([research D1](research.md)), e violaria SC-003 e SC-004. FR-007 continua atendido | Duas transações + retry limitado em deadlock. Mais código, e a corrida continua existindo |
| **2** | `ARCHITECTURE.md`, passo 1: filtro consulta Redis/MySQL (`idempotency_records`). **×** Spec 003: até a Onda 2, a unicidade da chave na transação garante a regra 7 | Seguir a spec: `UNIQUE` em `transactions.idempotency_key`, sem Redis nem `idempotency_records`. Vira **ADR 035** | Antecipar o filtro da #6 (fora de escopo) |
| **3** | `ARCHITECTURE.md`: `@RestControllerAdvice` global em `infrastructure/`. **×** ArchUnit A5: `infrastructure` não importa módulo | `payment/web/PaymentExceptionHandler`, restrito ao `PaymentController` e com `@Order` explícito à frente do `AccountExceptionHandler`, que é global e trata alguns dos mesmos erros. Mesmo caminho do ADR 033 | Shared kernel de exceção, por ADR |
| **4** | Nenhum documento diz quem **escreve** em `transactional_outbox`; `ARCHITECTURE.md` só põe o `OutboxPublisherJob` em `infrastructure/` | Tabela, mapper e `OutboxService.append` em `infrastructure/`. A tabela serve a vários módulos e o publisher da #14 já nasce ao lado. A3 permite importar `infrastructure.service` | Mapper em `payment/repository`; a #14 e os outros módulos precisariam mover ou duplicar |
| **5** | FR-017 exige falha técnica distinguível de recusa, mas nenhum documento define status e código | `503 SERVICE_UNAVAILABLE` para falha transitória (lock, deadlock, conexão), repetível com a mesma chave; `500 INTERNAL_ERROR` para o resto. Os dois em Problem Details | Outro par de status e código |
| **6** | O DDL da spec §3 não tem `CHECK` em `transactions` nem índice nomeado para a FK do ledger | Acrescentar 4 `CHECK`s de valor e motivo e o índice ([data-model](data-model.md)). A spec §3 é atualizada junto, como na #2 | DDL literal, com a regra só no domínio |

### Defaults menores (mudar é barato)

- Captura responde `201` sem `Location`, porque `GET /payments/{id}` não existe. A repetição também responde `201`: a spec pede o status original, diferente do `200` de `POST /accounts`.
- O estado sai como `transactionStatus` no sucesso e na recusa, porque `status` no Problem Details já é o código HTTP.
- `Idempotency-Key` aceita 1–128 caracteres ASCII visíveis, sem espaço. `utf8mb4_bin` ignora espaço final na comparação, então `"k"` e `"k "` colidiriam.
- Chave já usada tem precedência sobre conta inexistente ou tipo errado: responde `409`.
- `installments` é opcional e só aceita `1`. Sem o campo no request, `installments: 3` seria ignorado em silêncio.

## Fluxo

```text
PaymentController → PaymentService.pay  (SEM @Transactional)
  1. valida entrada                                        → 400
  2. findReference(comprador), findReference(lojista)      (porta; Optional)
  3. busca pela chave: existe? conteúdo igual → resultado original | diferente → 409
  4. conta ausente → 404 | tipo errado → 400
     resolve o id de ACQUIRER_CLEARING (systemAccountId) e passa adiante
  5. DebitCaptureService.execute  (@Transactional, outro bean)
       a. lockBalances([CHECKING, ACQUIRER_CLEARING])      ← PRIMEIRO comando SQL
       b. domínio decide: status das contas → saldo → CAPTURED | REJECTED
       c. INSERT transactions já no estado final; relê a linha
       d. só CAPTURED: PostingService.post + OutboxService.append
     COMMIT (também quando REJECTED)
  6. DuplicateKeyException → tx já desfeita; relê pela chave → passo 3 (não achou → relança)
  7. REJECTED → lança PaymentRejectedException depois do commit → 422
```

Invariantes que a implementação não pode quebrar:

1. **Saldo é travado antes do `INSERT` em `transactions`**, e nada desfaz a transação por regra de negócio depois desse `INSERT`. É isso que evita o deadlock da D1. Vale também para #4 e #5.
2. **Recusa é valor de retorno dentro da transação.** Lançar exceção ali apagaria a linha `REJECTED`.
3. **Dois beans.** Autoinvocação ignora `@Transactional`.
4. **A resposta sai da linha relida**, com `capturedAt` em `LocalDateTime` UTC truncado para segundos antes do `INSERT` ([research D7](research.md)).
5. **`DebitCaptureService` não faz leitura antes de `lockBalances`.** Ids e status chegam prontos do `PaymentService`, inclusive o id de `ACQUIRER_CLEARING`.

## Project Structure

### Documentation (this feature)

```text
specs/003-debit-payment/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   ├── payments-http.md          # POST /payments, erros, repetição
│   ├── accounting-port.md        # acréscimos à porta de accounting
│   └── payment-captured-event.md # linha e payload no outbox
└── tasks.md                      # /speckit-tasks (não criado aqui)
```

### Source Code (repository root)

```text
src/main/resources/
├── db/migration/
│   ├── V4__payment_transactions.sql
│   ├── V5__transactional_outbox.sql
│   └── V6__ledger_transaction_fk.sql
└── mappers/
    ├── payment/TransactionMapper.xml
    └── infrastructure/OutboxMapper.xml
src/main/java/dev/pedrolucazx/aetherpay/
├── accounting/service/            # acréscimos; nada muda no comportamento atual
│   ├── AccountReference           # NOVO record (accountId, kind, active)
│   ├── AccountService             # + findReference(externalId): Optional
│   └── PostingService             # + lockBalances(ids): List<BalanceView>, MANDATORY
├── infrastructure/
│   ├── service/OutboxService      # append(...), MANDATORY
│   └── repository/OutboxMapper
└── payment/
    ├── domain/      # Transaction, TransactionStatus, PaymentMethod,
    │                # PaymentException, PaymentRejectedException, PaymentErrorCode
    ├── service/     # PaymentService, DebitCaptureService, PayCommand, PaymentCapturedEvent
    ├── repository/  # TransactionMapper
    └── web/         # PaymentController, PaymentExceptionHandler, PaymentRequest, PaymentResponse
src/test/java/dev/pedrolucazx/aetherpay/
├── payment/domain/{TransactionStatusTest,TransactionTest}
├── payment/web/PaymentControllerWebTest
├── payment/{DebitPaymentIT,PaymentIdempotencyIT,PaymentConcurrencyIT}
└── accounting/ e AetherpayApplicationTests   # ajustes abaixo
```

**Structure Decision**: `<módulo>/{domain,service,repository,web}` (ADR 029, A6). Sem `kafka/`, sem interface de uma implementação, sem `Money` (mesmo critério da #2).

## Testes

Os ITs que verificam status e corpo passam pelo HTTP com `MockMvc` (`@AutoConfigureMockMvc` na classe; a base não configura).

| Prova | Onde |
|---|---|
| **RED inicial (C2.2)**: 2500 com saldo 2000 → `422` + `REJECTED`; depois 2000 → `CAPTURED`, saldo 0, um lançamento de duas pernas | `DebitPaymentIT` |
| Saldo de `MERCHANT` intacto; evento `PENDING` só na captura | `DebitPaymentIT` |
| `BLOCKED`/`SUSPENDED` no comprador e no lojista; status prevalece sobre saldo | `DebitPaymentIT` |
| Após uma recusa, chave nova dentro do saldo captura e a linha `REJECTED` não muda (US2-4) | `DebitPaymentIT` |
| Comprador ou lojista inexistente → `404`; tipo errado de cada lado → `400`; nenhuma linha para a chave (FR-009) | `DebitPaymentIT` |
| `captured_at` e `created_at` a poucos segundos um do outro, comparados **em SQL**, com o fuso padrão da JVM fora de UTC | `DebitPaymentIT` |
| Ledger com `transaction_id` inexistente é rejeitado por `fk_ledger_transaction` (FR-020); os 4 `CHECK`s novos rejeitam linha inválida | `SchemaConstraintsIT` |
| Falha depois do `INSERT` (outbox falhando) não deixa transação, saldo nem ledger | `DebitPaymentIT` |
| Todos os pares de `TransactionStatus` contra a spec §2.1 (SC-006) | `TransactionStatusTest` |
| Repetição de captura e de recusa com status e corpo iguais; recusa mantida após a conta receber saldo; conteúdo diferente → `409` | `PaymentIdempotencyIT` |
| **8 threads, mesma chave, saldo insuficiente**: 1 linha `REJECTED`, 8 respostas iguais, nenhum 5xx. É o teste que pega o deadlock da D1 | `PaymentConcurrencyIT` |
| 8 threads, mesma chave, saldo suficiente: 1 débito | `PaymentConcurrencyIT` |
| Mesma chave com compradores diferentes ao mesmo tempo: 1 resultado, 1 `409` | `PaymentConcurrencyIT` |
| Saldo 5000, dois pagamentos de 3000: 1 `CAPTURED`, 1 `REJECTED`, saldo 2000 | `PaymentConcurrencyIT` |
| `lockBalances` com ids fora de ordem e repetidos: o mapper recebe a lista em `account_id ASC` e sem repetição. Necessário porque todo débito trava `ACQUIRER_CLEARING` e os ITs concorrentes passariam mesmo com a ordem errada | teste unitário de `PostingService` |
| Chave usada em `400`/`404` continua livre: corrigido o pedido, a mesma chave captura (FR-013) | `PaymentIdempotencyIT` |
| Vários compradores em paralelo: 0 deadlock, saldo = Σ ledger, Σ `DEBIT` = Σ `CREDIT` | `PaymentConcurrencyIT` |
| Lock retido por mais de 3 s: `503`, nenhuma linha; repetir com a mesma chave captura | `PaymentConcurrencyIT` |
| Contrato HTTP: header ausente, valor zero/negativo/decimal/nulo, `PIX`, `installments: 2`, `code` em todo erro | `PaymentControllerWebTest` |

### Impacto nos testes existentes

- `MySqlIntegrationIT`: a FK do ledger quebra todo IT que usa `transaction_id = 1` (`PostingServiceIT`, `PostingConcurrencyIT`, `PostingReplayLockIT`, `AccountServiceIT`, `LedgerAppendOnlyIT`, `SchemaConstraintsIT`). Correção única na base: semear `transactions` com `id = 1`, usando contas `SYSTEM` como origem e destino. A classe passa a `public` para os ITs de `payment`.
- `SchemaConstraintsIT`: `migrationsExecuted` passa de 3 para 6.
- `AetherpayApplicationTests`: `@MockitoBean` para `TransactionMapper` e `OutboxMapper`; o perfil `test` não tem DataSource.
- ITs de `payment` contam linhas pela chave ou pelo uuid, nunca pelo total da tabela.

## Documentação a atualizar na implementação

O ADR 035, a correção da spec 003 e o gatilho de `REJECTED` na `03-spec.md` §2.1 já foram feitos, antes de `/speckit-tasks`.

- `docs/requirements/03-spec.md` §3: `CHECK`s, índice e FK do ledger (sai o comentário "Sem FK para transactions"); §5.1: advice por módulo e escrita do outbox (ADR 035).
- `docs/API.md`: `POST /payments`, nome do header e os códigos novos.
- `docs/ARCHITECTURE.md`: estado atual, idempotência até a Onda 2, escrita do outbox.
- `docs/SECURITY.md`: `POST /payments` sem credencial até a Onda 2.

## Limites conhecidos

- Todo débito trava `ACQUIRER_CLEARING`, então as capturas são serializadas; sob carga alta parte vira `503`. Medição na #17.
- O status das contas é lido antes do lock, como na #2 (ADR 034). Hoje nada muda status. Quando existir essa operação, a leitura precisa ir para dentro do lock. Sem isso, `post()` poderia recusar depois de o domínio aprovar, e o advice de `accounting` devolveria `422` sem `transactionId` e sem linha `REJECTED`.
- Um `AccountingException` lançado pela porta depois da decisão (conta `SYSTEM` ausente, overflow em `ACQUIRER_CLEARING`) desfaz tudo, mas sai com o `4xx` do advice de `accounting`, não como `500`. É caso anômalo, sem efeito financeiro; `payment` não pode capturar o tipo (A3).
- Exceção fora de `DataAccessException`, `TransactionException` e `IllegalStateException` sai no formato padrão do Spring, sem `code`. Um handler de `Exception` engoliria a `AccountingException`.
- Sem entrada de saldo pela API (FR-022): a captura só é demonstrável por teste.

## Complexity Tracking

Sem violação da constitution a justificar.
