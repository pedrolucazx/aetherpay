# Implementation Plan: Módulo accounting — contas, saldos, plano de contas e ledger append-only

**Branch**: `002-accounting-ledger` | **Date**: 2026-12-19 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/002-accounting-ledger/spec.md` (issue #2, RF-16; ADR 005, 006, 007, 012, 029; spec §3 e §4.0). **Risco: Crítico** (ledger, saldo, idempotência).

## Summary

Um módulo `accounting` de ponta a ponta, sem fluxo de pagamento: (1) migrations Flyway com `accounts`, `balance_records`, `ledger_entries` (spec §3, com o desvio FR-019), triggers que tornam o ledger append-only e seed das 5 contas `SYSTEM`; (2) domínio Java puro com a regra de sentido por tipo de conta, as invariantes de saldo/limite e a validação de lançamento; (3) `PostingService` (porta pública, `@Transactional`, lock `account_id ASC`, idempotência por `posting_key`) e `AccountService`; (4) mappers MyBatis com SQL explícito; (5) `POST /accounts`, `GET /accounts/{id}`, `GET /accounts/{id}/ledger` com Problem Details + `code`. Nenhuma dependência nova no `pom.xml`.

## Technical Context

**Language/Version**: Java 21, Spring Boot 4.2.0 Web MVC (`pom.xml`, ADR 001)
**Primary Dependencies**: as já presentes: `mybatis-spring-boot-starter` 4.1.0, `spring-boot-starter-flyway` + `flyway-mysql`, `mysql-connector-j`, `springdoc-openapi` 3.3.0. **Nenhuma nova.** Fora do pom e, portanto, **não usados**: Bean Validation, Spring Data, Redis, Kafka.
**Storage**: MySQL 8.0 InnoDB, `utf8mb4_bin`, `innodb_lock_wait_timeout=3`. Migrations em `src/main/resources/db/migration/`.
**Testing**: JUnit 5 + AssertJ (domínio, sem Spring); `@WebMvcTest` (contrato HTTP); `*IT` com Testcontainers MySQL 8 (mapper, lock, trigger, concorrência) no failsafe; ArchUnit A1–A6 já existentes no `./mvnw test`.
**Target Platform**: Linux server / Docker Compose; CI GitHub Actions
**Project Type**: web-service, monólito modular (um deployable)
**Performance Goals**: sem meta numérica na spec; critério é correção sob concorrência (SC-002, SC-004).
**Constraints**: dinheiro `long` centavos; transação curta, sem I/O externo; lock ordenado; `domain/` Java puro (A1).
**Scale/Scope**: 3 tabelas, 3 endpoints, 2 serviços, ~3 mappers, ~25 classes Java.

Sem `NEEDS CLARIFICATION` remanescente: as incertezas viraram **Conflicts** (decisão do desenvolvedor) ou **Decisões do plano** (default assumido, reversível) abaixo.

## Constitution Check

Fonte: `.specify/memory/constitution.md` v1.1.0 → `AGENTS.md` (regras inegociáveis) + decisões vinculantes (`docs/ARCHITECTURE.md`). **`docs/DESIGN_SYSTEM.md` não existe** → nenhuma restrição de design aplicada, nada inventado.

| Regra | Status |
|---|---|
| 1 dinheiro `long` centavos | OK — `*_cents BIGINT`, `long ...Cents`; sem `Money` VO (YAGNI; ver research D2). Soma com `Math.addExact` |
| 2 ledger append-only | OK — nenhum `UPDATE/DELETE` em mapper; trigger `BEFORE UPDATE/DELETE` com `SIGNAL` + IT. Teto: `TRUNCATE`/`DROP` ignoram trigger (research D6) |
| 3 débito = crédito; `posting_key` único | OK — validação no domínio + `UNIQUE` no banco; teste de invariante Σ DEBIT = Σ CREDIT e saldo = Σ pernas |
| 4 lock `account_id ASC` | OK — `lockBalancesForUpdate` em tabela única, PK, `ORDER BY account_id ASC` (research D4) |
| 5 sem I/O externo em `@Transactional` | OK — só MySQL. `innodb_lock_wait_timeout=3` já travado em `DatasourceCompatibilityIT`; ITs novos reusam |
| 6 estado + evento no mesmo commit | N/A nesta feature (accounting não publica evento). `PostingService.post` junta-se à transação do chamador (`REQUIRED`), então o chamador grava ledger + outbox no mesmo commit |
| 7 mutação idempotente | OK — `posting_key` (plena) e `external_id` UNIQUE em `POST /accounts` (ADR 032, até o filtro da Onda 2) |
| 8 transição só pelas máquinas da spec §2 | N/A — nenhuma máquina de estado desta feature; nenhuma API muda `status` da conta |
| 9 MyBatis SQL explícito | OK — mapper XML, só `#{}`, nenhum `${}` |
| 10 fiscal nunca bloqueia | N/A |
| 11 segredo só em env | OK — nada novo; erro nunca expõe SQL/stack |
| 12 código + teste; sem dependência nova | OK — zero dependência; ver Conflicts #2 |
| 13 domain puro / dependência para dentro | OK — A1/A2 travam; enums de contrato espelhados em `service/` (Conflicts #1) |
| 14 fronteiras de módulo | OK — A3/A6 travam; ver Conflicts #1 e #3 |

**Gate de risco Crítico (AGENTS.md "Consult gate")**: este plano só é aceito após (a) revisão humana dos Conflicts e (b) consulta ao tier forte (`opus`) com este `plan.md`, `data-model.md` e o diff de contrato. Implementação com `tdd-gate` (RED antes do código). Review independente por agente que não escreveu o código; reviewer em tier diferente do implementador.

Re-check pós-design: sem violação nova; os 5 itens abaixo seguem pendentes para o desenvolvedor.

## Conflicts / Decisões pendentes para o desenvolvedor

**Decididos no review-plan (2026-12-19) pelo Pedro: todos os defaults abaixo foram aceitos** e registrados nos ADR 032, 033 e 034 (`docs/DECISIONS.md`). A idempotência do lançamento mudou depois do analyze (achado E1): ver research D5 / ADR 034.

1. **Tipos do contrato público vs ArchUnit A3.** `ARCHITECTURE.md`/ADR 030: a superfície pública entre módulos é `<módulo>/service/`; `domain/` de outro módulo é bloqueado (A3) e `dto/` não existe (A6). A porta do FR-016 precisa de tipos de entrada/saída e de quatro enums (`EntryType`, `OperationType`, `AccountKind`, `SystemCode`) que o domínio também usa; `domain/` não pode importar `service/` (A2). Se os enums ficarem só em `domain/`, o futuro `payment` quebra A3 ao chamar `PostingService`.
   - **Default**: records de comando/resultado **e enums espelho** em `accounting/service/`; o serviço mapeia por `name()`; um teste garante paridade de constantes entre os dois enums. Custo: 4 enums duplicados.
   - **Alternativa**: ADR liberando A3 para `accounting.domain` (shared kernel, que o ADR 030 já prevê "por ADR").
   - Impacto agora: nenhum teste quebra (ainda não há 2º módulo consumidor), mas a escolha define o contrato que `payment`/`settlement` vão consumir.
2. **Bean Validation ausente do `pom.xml`.** Não há `spring-boot-starter-validation` nem `jakarta.validation`. **Default**: validar em construtores/fábricas do `domain/` (Java puro), lançando `AccountingException(code)`; JSON malformado cai no `ProblemDetail` nativo do Spring. **Alternativa**: adicionar o starter (dependência nova → justificar no PR, regra 12).
3. **`@RestControllerAdvice` global em `infrastructure/` vs A5.** `ARCHITECTURE.md`/spec §5.1 põem o advice em `infrastructure/`, mas A5 proíbe `infrastructure` de importar `accounting`; um advice global não consegue mapear `AccountingException` → `code`. **Decisão final (T042):** `accounting/web/AccountExceptionHandler` com `@RestControllerAdvice` **sem escopo** (não `basePackageClasses`): advice restrito por pacote não é consultado quando `HandlerMethod == null` (405/415), então os handlers de método/mídia precisam de escopo global; de quebra cobre `AccountingException` da porta pública lançada por controllers de outros módulos, sem `infrastructure/` importar módulo. O advice global da `infrastructure` continua disponível para erros transversais futuros. **Alternativa**: exceção-base de contrato num shared kernel (ADR).
4. **Registro das decisões e docs.** FR-019 (sem FK) e FR-013 (trigger) alteram o modelo da spec §3, e ADR 032/033 são citados na spec mas **não existem** (`DECISIONS.md` termina no 031). Esta feature precisa escrever: ADR 032 (idempotência natural de `POST /accounts`), ADR 033 (Problem Details + `code`), e **ADR 034** (itens 5, 6 e 7 abaixo). Também: nota em `docs/requirements/03-spec.md` §3 (ledger sem FK + trigger; `CHECK amount_cents > 0`), `docs/API.md` (endpoints, formato de erro; remover "Em aberto: formato do corpo de erro"), `docs/DECISIONS.md` ("Pendentes": remover a linha do formato de erro), `docs/ARCHITECTURE.md` (estado atual + advice por módulo), `docs/SECURITY.md` (endpoints sem credencial até a Onda 2), `README.md` se mudar como rodar.
5. **Contradição na spec: quais operações permitem `MERCHANT` negativo.** §4.0: "saldo negativo ... em `MERCHANT` por `CHARGEBACK_CLAWBACK`/`REFUND`". §4.4 passo 4 e a tabela: a taxa de 1500 (`CHARGEBACK_FEE`) é debitada do `MERCHANT` primário e "a conta pode ficar negativa". **Default**: conjunto `{CHARGEBACK_CLAWBACK, CHARGEBACK_FEE, REFUND}`, como constante isolada no domínio. Precisa de decisão (AGENTS.md: contradição → pergunta) e atualização da spec §4.0.
6. **Regra de `BLOCKED`/`SUSPENDED` (delegada ao plano pela spec).** **Default**: conta bloqueada/suspensa **recusa pernas `DEBIT` em `CHECKING` e `CREDIT_CARD`** (o cliente como pagador, `ACCOUNT_NOT_ACTIVE`); aceita qualquer `CREDIT` (estorno/devolução precisa chegar) e **aceita todo lançamento em `MERCHANT` e `SYSTEM`**, inclusive `REFUND`/`CHARGEBACK_CLAWBACK` contra lojista bloqueado, senão o clawback fica impossível justamente onde mais importa. Sem endpoint que mude `status`; a regra só vale para o estado gravado.
7. **Lacunas de interpretação (defaults a confirmar).**
   - `GET /accounts/{id}` e `/ledger` usam **`external_id`** no path; o `BIGINT` interno nunca sai do módulo pela HTTP (sem auth na Onda 1, id sequencial é enumerável). A porta Java usa o `BIGINT`.
   - `balance_after_cents` de `CREDIT_CARD` = `credit_used` após a perna (spec silencia).
   - `CREDIT_CARD`: `credit_used` nunca fica < 0 (crédito maior que o usado → `CREDIT_EXCEEDS_USED`, 422).
   - `posting_id` = UUID gerado no 1º gravar; a repetição devolve o original. Chave de idempotência do chamador = `eventId` + `legKey` por perna → `posting_key = eventId:legKey` (spec §3/ADR 012).
   - Origem (`transaction_id` XOR `pix_receipt_id`) e `description` são do **lançamento**, copiados nas pernas; `operation_type` é **por perna** (repasse mistura `SETTLEMENT_PAYOUT` e `FEE_DEDUCTION`).
   - `GET .../ledger?page=&size=`: `size` padrão 50, máximo 200; offset é estável porque o ledger só cresce no fim; resposta traz `hasNext` (sem `COUNT`).
   - Reserva/liberação de crédito (`credit_reserved`) **não** está na porta desta feature: não há autorização ainda; entra na feature de `payment` (que precisará de `reserveCredit/releaseCredit` no serviço, regra 14).

## Project Structure

### Documentation (this feature)

```text
specs/002-accounting-ledger/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   ├── accounts-http.md        # 3 endpoints + Problem Details + códigos
│   └── posting-port.md         # porta Java pública do módulo (FR-016)
└── tasks.md                    # /speckit-tasks (não criado aqui)
```

### Source Code (repository root)

```text
pom.xml                                              # SEM mudança
src/main/resources/
├── application.properties                           # + mybatis.configuration.map-underscore-to-camel-case=true,
│                                                    #   + mybatis.mapper-locations=classpath:mappers/**/*.xml
├── db/migration/
│   ├── V1__accounting_schema.sql                    # accounts, balance_records, ledger_entries, CHECKs
│   ├── V2__ledger_append_only_triggers.sql          # BEFORE UPDATE / BEFORE DELETE + SIGNAL
│   └── V3__seed_system_accounts.sql                 # 5 contas SYSTEM + balance_records zerados
└── mappers/accounting/{AccountMapper,BalanceMapper,LedgerMapper}.xml
src/main/java/dev/pedrolucazx/aetherpay/accounting/
├── domain/        # Java puro
│   ├── Account, AccountKind, SystemCode, AccountStatus
│   ├── Balance                 # estado + apply(kind, side, amount, op) com as invariantes
│   ├── EntryType, OperationType, LedgerEntry
│   ├── Posting, Leg            # validação: ≥2 pernas, valor>0, Σ DEBIT = Σ CREDIT, origem XOR
│   └── AccountingException, ErrorCode
├── service/       # superfície pública + casos de uso
│   ├── PostingService          # @Transactional: lock → duplicata → aplica → insere → atualiza
│   ├── AccountService          # criar (idempotente), consultar, extrato, systemAccountId
│   └── PostingCommand, PostingResult, AccountView, LedgerPage, EntryType/OperationType/AccountKind/SystemCode (espelhos)
├── repository/    # @Mapper interfaces: AccountMapper, BalanceMapper, LedgerMapper
└── web/
    ├── AccountController       # @Tag/@Operation em português
    ├── AccountExceptionHandler # @RestControllerAdvice do módulo (Conflicts #3)
    └── CreateAccountRequest, AccountResponse, LedgerEntryResponse, LedgerPageResponse (records)
src/test/java/dev/pedrolucazx/aetherpay/accounting/
├── domain/*Test            # unitário, sem Spring
├── web/AccountControllerWebTest      # @WebMvcTest, @MockitoBean AccountService
├── LedgerAppendOnlyIT, PostingServiceIT, PostingConcurrencyIT, AccountServiceIT, SystemSeedIT
└── MySqlIntegrationIT (base abstrata do container)
src/test/java/dev/pedrolucazx/aetherpay/AetherpayApplicationTests.java   # ajuste obrigatório (abaixo)
docs/: API.md, ARCHITECTURE.md, DECISIONS.md, SECURITY.md, requirements/03-spec.md
```

**Structure Decision**: exatamente `<módulo>/{domain,service,repository,web}` (A6; sem `kafka/`, sem pacote extra). Mapper em XML sob `resources/mappers/accounting/` (spec §5.2 mostra XML com `FOR UPDATE`). Sem interface por serviço, sem `Money`, sem repositório genérico.

### Armadilhas do gate que o plano já codifica

- **`./mvnw test` quebra sem ajuste.** `application-test.properties` exclui DataSource/Flyway/MyBatis; `AetherpayApplicationTests` (`@SpringBootTest` completo) passará a falhar por falta dos beans `*Mapper` consumidos por `AccountService`/`PostingService`. Tarefa obrigatória: `@MockitoBean` dos três mappers nesse teste (preserva os asserts de configuração). Testes de banco **sempre `*IT`** (failsafe roda sem o profile `test`).
- **Trigger no container.** Single-statement `SIGNAL` (sem `DELIMITER`, Flyway aceita). Verificar criação com o usuário não-root do Testcontainers MySQL 8 com binlog ligado; se vier ERRO 1419, acrescentar `--log-bin-trust-function-creators=1` ao `withCommand` do IT e ao serviço MySQL do `compose.yaml` (research D6). `SchemaConstraintsIT` migra banco novo via Flyway como `aetherpay` (não-root) e confere os dois triggers.
- **Cleanup de teste.** O trigger bloqueia `DELETE FROM ledger_entries`: testes usam `external_id`/`eventId` únicos por teste e afirmam **deltas por conta**, nunca limpam o ledger.
- **Idempotência sem gap lock.** `INSERT` multi-linha primeiro; só em `DuplicateKeyException` lê as `posting_key` (já existentes) com `FOR UPDATE` e classifica duplicata/conflito; a verificação exige o **conjunto completo** de pernas do `posting_id` original (`findEntriesByPostingIdForShare`, leitura corrente), não só as chaves pedidas. Se `Balance.apply` lançar `AccountingException` (replay após saldo/status mudarem), resolve antes de relançar o erro. Só `ledger_entries.posting_key` é traduzida; outra constraint é relançada com causa, e anomalias internas (saldo ausente para conta existente, contagem de linhas divergente, duplicata sem registro visível) são `IllegalStateException` logadas. Nunca leitura travante de chave inexistente antes do insert (research D5/D6/D9, ADR 034).

## Complexity Tracking

Sem violações de Constitution. Os desvios aparentes estão em **Conflicts** acima, não aqui.
