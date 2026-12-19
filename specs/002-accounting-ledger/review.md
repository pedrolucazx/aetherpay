# Review — 002-accounting-ledger

Evidência TDD (RED antes do código → GREEN depois) e resultados de verificação. Revisões
independentes da Phase 6 (T042) ficam nas seções finais quando executadas.

## TDD — US1 (T012–T022)

### RED — testes de domínio (T012, T013) e de conta (T023)

- Comando: `./mvnw -q test -Dtest='BalanceTest,PostingTest,AccountTest'`
- Resultado: **FALHA de compilação** — classes de domínio ainda inexistentes (`Balance`, `Leg`,
  `Posting`, `Account`, `LedgerEntry`, `AccountingException`, enums).

### GREEN — domínio (T018, T019, T027)

- Após implementar `domain/Balance`, `domain/Leg`, `domain/Posting`, `domain/Account`,
  `domain/LedgerEntry`, enums e `AccountingException`:
  `./mvnw -q test -Dtest='BalanceTest,PostingTest,AccountTest'` → exit 0.
- Correção aplicada durante o ciclo: `Balance.apply` passou a permitir negativo em `MERCHANT`
  só quando `operation ∈ {CHARGEBACK_CLAWBACK, CHARGEBACK_FEE, REFUND}` (constante isolada).

### RED — US1 integração (T014, T015, T016, T017)

- `./mvnw test` (2026-12-19T15:12:35-03:00):
  `maven-compiler-plugin:testCompile` **BUILD FAILURE** — `cannot find symbol: class PostingService`
  em `PostingServiceIT`/`PostingConcurrencyIT` (e `MySQLContainer<>` genérico no IT base, corrigido
  para tipo cru `MySQLContainer`).

### GREEN parcial → falha de mapeamento MyBatis → GREEN final

- Após implementar `service/PostingService` (T021) e corrigir `MySQLContainer`:
  `./mvnw verify` (15:13:49) → `Tests run: 17, Failures: 1, Errors: 13` — 13 erros
  `ReflectionException: NoSuchMethodException Balance.<init>(java.lang.Long,...)`: no MyBatis,
  o alias `long` é o wrapper `java.lang.Long`, não o primitivo. Corrigidos os `<arg>` primitivos em
  `AccountMapper.xml` (`AccountRef.id`), `BalanceMapper.xml` (6 campos) e `LedgerMapper.xml`
  (`account_id`, `amount_cents`, `balance_after_cents`) para `javaType="_long"`.
- `./mvnw verify` (15:14:38): **BUILD SUCCESS** — `Tests run: 17, Failures: 0, Errors: 0`:
  - `LedgerAppendOnlyIT`: 2/2 (triggers `SQLSTATE 45000`, CHECKs de valor/origem).
  - `PostingServiceIT`: 11/11 (balanceado, idempotência, inválidos atômicos, limites,
    `SYSTEM` negativo, múltiplas pernas/mesma conta, conflitos de `posting_key`, conta
    inexistente, invariante Σ DEBIT = Σ CREDIT e saldo = Σ pernas, status/bloqueio + clawback
    de `MERCHANT`, `CHARGEBACK_FEE` negativo).
  - `PostingConcurrencyIT`: 3/3 (chaves novas/contas disjuntas sem deadlock, mesmo lançamento
    8 threads com efeito único, ordens opostas sem deadlock/perda de atualização).
  - `DatasourceCompatibilityIT`: 1/1.
  - Não foi necessário `--log-bin-trust-function-creators=1` (usuário de teste criou os triggers
    sem ERRO 1419); `compose.yaml` não alterado.
- `./mvnw test` unitário: `Tests run: 54, Failures: 0, Errors: 0` (inclui `BalanceTest`,
  `PostingTest`, `AccountTest`, `EnumParityTest`, `ArchitectureRulesTest` 6/6).

## TDD — US2 (T024–T031)

### RED — testes de seed, conta e HTTP (T024, T025, T026)

- `./mvnw test` (2026-12-19T15:16, antes da implementação): `testCompile` **BUILD FAILURE** —
  `cannot find symbol: class AccountView / CreateAccountCommand / AccountService / AccountController`
  em `AccountServiceIT` e `AccountControllerWebTest`.

### GREEN — AccountService, controller e advice (T028–T031)

- `./mvnw test` (15:17): 2 falhas iniciais em `AccountControllerWebTest`:
  1. restub `when(...)` em `postDiaFora...` invocava o stub anterior (troca para `doThrow(...).when(...)`);
  2. `ProblemDetail` do Spring 7 não serializa `type` por padrão — handler passou a definir
     `type = about:blank` explicitamente (RFC 9457/contrato).
- `./mvnw test` (15:18): **BUILD SUCCESS** — `Tests run: 62, Failures: 0, Errors: 0`
  (inclui `AccountControllerWebTest` 8/8, `ArchitectureRulesTest` 6/6).
- Confirmado no Boot 4.2 (`spring-boot-webmvc-4.2.0.jar`): propriedade
  `spring.mvc.problemdetails.enabled` existe; o advice do módulo trata diretamente
  `HttpMessageNotReadableException` e `MethodArgumentTypeMismatchException` sem depender dela.
- `./mvnw verify` (15:19): **BUILD SUCCESS** — `Tests run: 28, Failures: 0, Errors: 0`
  - `SystemSeedIT`: 2/2 (5 contas SYSTEM ativas, uma por código, saldo zero, owner nulo).
  - `AccountServiceIT`: 9/9 (CHECKING/MERCHANT/CREDIT_CARD, idempotência por externalId,
    conflito 409 para payload divergente, prefixo `SYSTEM:` existente, `kind=SYSTEM` rejeitado,
    corrida de 2 criações → 1 conta/1 saldo, `systemAccountId`, `balance`).
  - ITs de US1 seguem verdes; `ArchitectureRulesTest` verde.

## TDD — US3 (T032–T036)

### RED — testes de consulta e extrato (T032, T033)

- `./mvnw test` (2026-12-19, antes da implementação): `testCompile` **BUILD FAILURE** —
  `cannot find symbol` para `LedgerEntryView`, `LedgerPage`, `AccountService.get/ledger`
  e `AccountControllerWebTest` (GET) em `AccountServiceIT` e `AccountControllerWebTest`.

### GREEN — records, AccountService.get/ledger e controller GET (T034–T036)

- `./mvnw test`: **BUILD SUCCESS** — `Tests run: 68, Failures: 0, Errors: 0`
  - `AccountControllerWebTest`: 14/14 (+6): `GET /accounts/{id}` 200/404 sem detalhe interno;
    `GET /accounts/{id}/ledger` 200 `{items,page,size,hasNext}` com `createdAt` ISO-8601 UTC,
    sem `transactionId`/`pixReceiptId`/`accountId`/`id`; padrão `page=0,size=50`; `page=2,size=10`
    encaminhados; `page=-1`, `size=0`, `size=201`, `page=abc`, `size=xyz` → 400 `VALIDATION_ERROR`;
    extrato de conta inexistente → 404 `ACCOUNT_NOT_FOUND`.
  - `ArchitectureRulesTest` 6/6; `EnumParityTest` 4/4; domínio inalterado.
- `./mvnw verify`: **BUILD SUCCESS** — `Tests run: 34, Failures: 0, Errors: 0`
  - `AccountServiceIT`: 15/15 (+6): extrato em ordem `created_at ASC, id ASC` com `amountCents` e
    `balanceAfterCents` por perna e `postingId`; paginação `size`+`hasNext` sem `COUNT`
    (concatenação das páginas = extrato completo); cartão usa `creditUsed` como `balanceAfterCents`
    e `get` expõe limite/usado/reservado; conta sem lançamentos → `items: []`; `get`/`ledger`
    de conta inexistente → `ACCOUNT_NOT_FOUND`; `page<0`/`size<1`/`size>200` → `VALIDATION_ERROR`.
  - `SystemSeedIT` 2/2, `PostingServiceIT` 11/11, `PostingConcurrencyIT` 3/3,
    `LedgerAppendOnlyIT` 2/2, `DatasourceCompatibilityIT` 1/1.

## Polish (T037–T041)

### T037 — ADRs 032–034

- **ADR 032** (idempotência por `external_id`): implementação bate — INSERT primeiro em
  `AccountService.create`, mesma carga devolve existente `200`/`created=false`, divergente
  `409 EXTERNAL_ID_CONFLICT`.
- **ADR 033** (Problem Details + `code`): implementação bate — `application/problem+json`,
  `type`, `title`, `status`, `detail`, `code`; JSON malformado e tipo inválido → `400 VALIDATION_ERROR`;
  advice próprio no módulo. Ajuste no ADR: exemplo `LEDGER_UNBALANCED` → `UNBALANCED_POSTING`
  (código real da porta/`ErrorCode`).
- **ADR 034** (ledger): implementação bate — saldo negativo só em `SYSTEM` e `MERCHANT` por
  `CHARGEBACK_CLAWBACK`/`CHARGEBACK_FEE`/`REFUND`; status `BLOCKED`/`SUSPENDED` recusa `DEBIT` em
  `CHECKING`/`CREDIT_CARD`; ledger sem FK de origem e com triggers; idempotência INSERT-first com
  classificação só em `DuplicateKeyException`; porta tipada em `service/` com `EnumParityTest`;
  `{id}` = `external_id`. Acrescentado ao ADR o registro do achado de T041:
  `--log-bin-trust-function-creators=1` no MySQL do Compose.

### T038 — docs/requirements/03-spec.md

- §3: removidas `fk_ledger_tx`/`fk_ledger_receipt` do DDL de `ledger_entries` (as FKs entram na
  feature de `payment`, ADR 034), adicionados `ck_ledger_amount CHECK (amount_cents > 0)` e as
  triggers `ledger_entries_no_update`/`ledger_entries_no_delete` (V2).
- §4.0 já estava atualizada na revisão do plano: negativo em `MERCHANT` inclui `CHARGEBACK_FEE`
  (além de `CHARGEBACK_CLAWBACK` e `REFUND`). Sem alteração necessária.

### T039 — docs

- `docs/API.md`: 3 endpoints de accounting (`POST /accounts`, `GET /accounts/{id}`,
  `GET /accounts/{id}/ledger`), `{id}` = `external_id`, corpos e status, regra de Problem Details
  + `code` e mapeamento status/código, idempotência natural do `POST /accounts` (ADR 032).
- `docs/PRD.md`: removida a pendência "Formato do corpo de erro" (fechada por ADR 033).
- `docs/ARCHITECTURE.md`: estado atual (módulo `accounting` completo, migrations V1–V3, mappers,
  services, controller, advice por módulo — ADR 033/ArchUnit A5, espelhos de enums ADR 034).
- `docs/SECURITY.md`: autenticação — endpoints da Onda 1 sem credencial; OAuth2 entra na Onda 2.
- `README.md`: status atualizado (3 endpoints de accounting); comandos de execução inalterados.

### T040 — gate local

- `./mvnw verify` (2026-12-19): **BUILD SUCCESS** — 68 unitários (inclui
  `AccountControllerWebTest` 14/14, `ArchitectureRulesTest` 6/6, `EnumParityTest` 4/4) e
  34 ITs (`AccountServiceIT` 15/15, `PostingServiceIT` 11/11, `PostingConcurrencyIT` 3/3,
  `SystemSeedIT` 2/2, `LedgerAppendOnlyIT` 2/2, `DatasourceCompatibilityIT` 1/1). Docker ativo.

### T041 — verificação manual do quickstart §3

- **Achado real no primeiro run** (Compose + `./mvnw spring-boot:run`): Flyway V2 falhou com
  MySQL **ERRO 1419** (`You do not have the SUPER privilege and binary logging is enabled`) porque
  o `MYSQL_USER` do Compose não tem `SUPER` e o MySQL 8.0 liga binlog por padrão. Os ITs não
  pegavam porque conectam como `root`. Corrigido com
  `--log-bin-trust-function-creators=1` no `command` do serviço `mysql` do `compose.yaml`
  (exatamente o caminho previsto em research D6); registrado em ADR 034.
- Após `docker compose --profile dev down -v` + `up -d --wait`, `POST /accounts` (demo-chk):
  `201` + `Location: /accounts/demo-chk`, saldo 0 e `location` ausente no repetido;
  repetição → `200` sem `Location`; `kind` divergente → `409` `application/problem+json`
  `{"type":"about:blank","title":"Conflito de identificador externo","status":409,
  "detail":"...","code":"EXTERNAL_ID_CONFLICT"}`; `GET /accounts/demo-chk` → `200`;
  `GET /accounts/demo-chk/ledger?page=0&size=50` → `200`
  `{"items":[],"page":0,"size":50,"hasNext":false}`; `GET /accounts/SYSTEM:FEE_REVENUE` → `200`
  `kind: "SYSTEM"`, `ownerExternalId: null`; conta inexistente → `404` `ACCOUNT_NOT_FOUND`;
  `size=0` → `400` `VALIDATION_ERROR`; `page=abc` → `400` `VALIDATION_ERROR`.
- `/v3/api-docs`: paths `/accounts`, `/accounts/{externalId}`, `/accounts/{externalId}/ledger`,
  `/health` com summaries em português. Containers e app encerrados (`down -v`).

## T042 — Reviews independentes e correções

### Revisores executados

- **security-review** (subagente `general` independente, skill `security-review`): `mudanças necessárias` — A1/A2 (Baixa).
- **database-optimizer** (subagente `general` independente, skill `database-optimizer`): `mudanças necessárias` — DB-01/DB-02 (Médio), DB-03..DB-06 (Baixo).
- **adr-compliance-checker** (agente independente): `mudanças necessárias` — A1 (Médio), A2–A4 (Baixo).
- **code-reviewer**, **silent-failure-hunter** e **pr-test-analyzer** (agentes nativos): falharam antes de produzir parecer com `OpenCode Go weekly usage limit reached`; substituídos por subagentes `general` independentes com os mesmos objetivos (ver seção abaixo).
- **consult** (tier forte): tentativa bloqueada pelo mesmo `OpenCode Go weekly usage limit reached`; pendente quando houver cota/modelo forte disponível (não declarar pronto sem ele e sem revisão humana).

### Achados e correções (commit `c6f3b2d`)

- **Security A1 (Baixa):** `sameContent` não comparava `description`, aceitando payload divergente como duplicata idempotente. Corrigido em `PostingService.sameContent`; `PostingServiceIT` caso (5) repete com `description` diferente e exige `POSTING_KEY_CONFLICT` com saldos inalterados. `research.md` D5 atualizado.
- **Security A2 / DB-04 (Baixa):** `posting_key = eventId + ":" + legKey` era ambíguo com `:` e sujeito a `PAD SPACE` do `utf8mb4_bin`. `Posting` passa a exigir `[A-Za-z0-9._-]+` em `eventId` e `legKey` (rejeita `:`, espaços e espaço à direita) e rejeita `side`/`operation` nulos (`INVALID_POSTING`); `PostingTest` cobre. Contrato `posting-port.md`, `research.md` D3 e `data-model.md` atualizados.
- **DB-01 (Médio):** `page` sem teto permitia `OFFSET` profundo em endpoint sem autenticação. `AccountService` valida `page` 0–10000 (`MAX_PAGE`) → `VALIDATION_ERROR`; coberto em `AccountServiceIT` e `AccountControllerWebTest`; `contracts/accounts-http.md`, `research.md` D11, `docs/API.md` e `tasks.md` T035 atualizados.
- **DB-02 / ADR A1 (Médio):** `createdAt` é convertido como UTC, mas servidor/sessão MySQL não eram fixados. `compose.yaml` e `MySqlIntegrationIT` passam a usar `--default-time-zone=+00:00`; `SchemaConstraintsIT` verifica `@@session.time_zone = +00:00` e que um `created_at` fixo (`2026-01-01 00:00:01`) é lido sem deslocamento. `research.md` D6 e ADR 034 atualizados.
- **DB-03 (Baixo):** collation default do Compose divergia dos ITs/spec. Adicionado `--collation-server=utf8mb4_bin` ao `compose.yaml`; `SchemaConstraintsIT` verifica `@@collation_server = utf8mb4_bin`. ADR 034 atualizado.
- **DB-05 / ADR A4 (Baixo):** V1 usava `CHAR(36)` para `entry_uuid`/`posting_id` contra `VARCHAR(64)` da spec §3. V1 alinhada a `VARCHAR(64)`; `SchemaConstraintsIT` confere `information_schema.COLUMNS` (`varchar`, 64) e `posting_key` 160; `data-model.md` e `tasks.md` T003 atualizados.
- **DB-06 (Baixo):** CHECKs de `accounts`/`balance_records` não tinham teste de banco e faltava CHECK de coerência de dono. Adicionado `ck_account_owner CHECK ((kind = 'SYSTEM') = (owner_external_id IS NULL))` em V1; novo `SchemaConstraintsIT` insere via SQL cru e exige violação de `ck_account_card_days`, `ck_account_card_range`, `ck_account_due_range`, `ck_account_system`, `ck_account_owner` e `ck_balance_credit` (incluindo `credit_used + credit_reserved > credit_limit`), aceitando o limite exato (`= credit_limit`). `data-model.md` atualizado.
- **ADR A2 (Baixo):** releitura após `DuplicateKeyException` em `AccountService.create` usava leitura consistente; com snapshot REPEATABLE READ antigo de uma transação chamadora, não veria o commit concorrente. Adicionados `AccountMapper.findByExternalIdForShare` e `BalanceMapper.findByAccountIdForShare` (`FOR SHARE`, leitura corrente), usados no caminho de duplicata; novo `AccountServiceIT.createIdempotenteDentroDeTransacaoComSnapshotAntigoVeContaCommitadaPorFora` prova o cenário com transação externa e commit concorrente. `research.md` D9 atualizado.
- **ADR A3 (Baixo):** `Posting` não validava `side`/`operation` nulos (classificava `null` como `CREDIT` e `MERCHANT` lançava NPE em `Set.of.contains`). Validação adicionada em `Posting` e defesa em `Balance.apply` (também `kind`/`status`); testes em `PostingTest` e `BalanceTest` esperam `INVALID_POSTING`.

### Gate após correções (`c6f3b2d`)

- `./mvnw test` + `./mvnw verify` (2026-12-19): **BUILD SUCCESS** — 72 unitários (`PostingTest` 12/12, `BalanceTest` 11/11, `AccountControllerWebTest` 14/14, `ArchitectureRulesTest` 6/6, `EnumParityTest` 4/4) e 40 ITs (`AccountServiceIT` 16/16, `PostingServiceIT` 11/11, `PostingConcurrencyIT` 3/3, `SchemaConstraintsIT` 5/5, `SystemSeedIT` 2/2, `LedgerAppendOnlyIT` 2/2, `DatasourceCompatibilityIT` 1/1). Docker ativo.
- `git diff --check` limpo.

### Segunda rodada independente (substitutos dos agentes nativos)

As sessões nativas de `code-reviewer`, `silent-failure-hunter` e `pr-test-analyzer` falharam
antes de emitir parecer com `OpenCode Go weekly usage limit reached`. Para não pular a T042,
foram abertas sessões independentes novas, em contexto limpo, com os mesmos objetivos e
briefings (subagentes `general` do harness, modelo `deepseek-v4.1-flash-free` — tier barato,
não o tier forte exigido para risco Crítico). Isso é uma **limitação registrada**: os três
revisores substitutos são independentes do implementador e entre si, mas compartilham o
provedor/modelo barato; a revisão de tier forte (`consult`) continua pendente.

- **code-reviewer substituto** — Status: `mudanças necessárias`.
  - **R1 (Alto)** `PostingService.post`: `Balance.apply` rodava em todas as pernas antes do
    `INSERT`; repetir um `PostingCommand` já gravado depois de o saldo cair ou a conta ser
    bloqueada lançava `INSUFFICIENT_FUNDS_OR_LIMIT`/`ACCOUNT_NOT_ACTIVE` em vez de devolver
    `duplicate = true` (viola FR-010 e `posting-port.md`). **Corrigido:** o laço de aplicação
    fica em `try/catch (AccountingException)` e chama `resolveExisting(..., mustResolve=false)`;
    se todas as `posting_key` pedidas existirem com o lançamento original completo e idêntico,
    devolve replay `duplicate = true` sem tocar saldos; senão relança o erro original.
    Cobertura: `PostingServiceIT.replayContinuaIdempotenteAposSaldoInsuficienteOuContaBloqueada`,
    `PostingServiceTest.erroDeAplicacaoSemChavesExistentesERelancadoOriginal`,
    `PostingServiceTest.erroDeAplicacaoComLancamentoOriginalDevolveDuplicata`.
  - **R2 (Baixo)** `Posting` chamava `List.copyOf(legs)` antes de validar pernas nulas, gerando
    `NullPointerException` fora do contrato. **Corrigido:** a cópia defensiva passou para depois
    da validação de perna nula; `PostingServiceTest.pernaNulaNoComandoRetornaInvalidPostingSemNullPointer`
    e `PostingTest` cobrem `INVALID_POSTING`.
  - **R3 (Baixo)** 405/415 não saíam como Problem Details porque o advice com
    `basePackageClasses` não é consultado quando `HandlerMethod == null`. **Corrigido:**
    `AccountExceptionHandler` agora é `@RestControllerAdvice` sem escopo, com handlers para
    `HttpRequestMethodNotSupportedException` (405) e `HttpMediaTypeNotSupportedException` (415)
    retornando `application/problem+json` + `code = VALIDATION_ERROR`, `detail` genérico (sem
    nome de método/classe). Cobertura: `AccountControllerWebTest` (405 `PUT /accounts/x`, 415
    `POST /accounts` com `text/plain`, seis códigos 422).
- **silent-failure-hunter substituto** — Status: `mudanças necessárias`.
  - **A1 (Médio)** Todo `DuplicateKeyException` era classificado como duplicata de negócio, sem
    distinguir constraint nem preservar causa/log. **Corrigido:** `DuplicateKeyConstraints.isOn`
    classifica apenas `accounts.external_id` ou `ledger_entries.posting_key`; outra constraint é
    logada em `error` e relançada com a causa original. `AccountServiceTest.duplicateKeyDeOutraConstraintERelancadaSemClassificar`
    e `PostingServiceTest.duplicateKeyInesperadaERelancadaSemResolver` cobrem; `AccountingException`
    ganhou construtor `(code, message, cause)` e os conflitos encadeiam a causa SQL.
  - **A2 (Médio)** Conta existente sem registro de saldo e duplicata sem registro visível viravam
    `ACCOUNT_NOT_FOUND`/`EXTERNAL_ID_CONFLICT` (erro de negócio), escondendo corrupção de dados.
    **Corrigido:** viraram `IllegalStateException` logada em `error` (5xx), com causa quando há
    exceção SQL; `AccountServiceTest`, `PostingServiceTest`, `AccountServiceIT` e
    `PostingServiceIT` cobrem saldo/conta ausentes após duplicata e `balance`/`get` de conta sem
    saldo. `research.md` D9/D10, `data-model.md`, `accounts-http.md` e `docs/API.md` atualizados.
  - **A3 (Médio)** A checagem de duplicata comparava só as `posting_key` pedidas; um subconjunto
    de pernas do lançamento original (ou sobra de pernas) era aceito como `duplicate = true`.
    **Corrigido:** `resolveExisting` lê todas as pernas do `posting_id` original com leitura
    corrente `FOR SHARE` (`LedgerMapper.findEntriesByPostingIdForShare`), exige o mesmo número,
    o mesmo conjunto de chaves, `posting_id` único e conteúdo idêntico (incluindo `description`,
    origem e operação); qualquer divergência/subconjunto vira `POSTING_KEY_CONFLICT` com causa.
    Cobertura: `PostingServiceIT.mesmaPostingKeyComConteudoDiferenteOuParcialOuPostingIdMistoEConflito`,
    `PostingServiceIT.subconjuntoDePernasDeLancamentoOriginalDeQuatroPernasEConflito`,
    `PostingServiceTest.duplicataDePostingKeyResolveReplayCompleto` e casos de tamanho/conteúdo
    divergente no mesmo teste.
  - **A4 (Baixo)** Contagens de linhas de `INSERT`/`UPDATE` não eram verificadas. **Corrigido:**
    `AccountMapper.insert`, `BalanceMapper.insert` e `LedgerMapper.insertEntries` passam a
    devolver `int`; `AccountService` e `PostingService` conferem `1`/`size` e lançam
    `IllegalStateException` logada em divergência. Cobertura: testes de serviço para zero linhas
    em conta, saldo, ledger e update de saldo.
  - **A5 (Baixo)** Advice restrito ao pacote `accounting.web` não cobriria `AccountingException`
    lançada via porta pública a partir de controller de outro módulo. **Corrigido:** o mesmo
    advice global (R3) resolve; ArchUnit A5 segue intacto (`infrastructure/` não importa módulo).
    `docs/API.md`, `docs/ARCHITECTURE.md` e ADR 033 atualizados.
  - **A6 (Baixo)** O `created_at` UTC dependia de defaults do servidor; configuração de sessão não
    era garantida pela aplicação. **Corrigido:** `spring.datasource.hikari.connection-init-sql=SET time_zone = '+00:00'`
    em `application.properties`; `compose.yaml` fixa `--innodb-lock-wait-timeout=3`,
    `--character-set-server=utf8mb4`, `--collation-server=utf8mb4_bin`, `--default-time-zone=+00:00`
    e `--log-bin-trust-function-creators=1`. O IT sobe o MySQL com `--default-time-zone=-03:00` e
    `SchemaConstraintsIT` prova `@@global.time_zone = -03:00` vs `@@session.time_zone = +00:00` e
    leitura de `created_at` sem deslocamento. `research.md` D6 e ADR 034 atualizados.
- **pr-test-analyzer substituto** — Status: `mudanças necessárias`.
  - **T-01 (Média)** Faltava teste de subset/sobra de pernas na duplicata; adicionado em
    `PostingServiceIT` (pernas parciais e `posting_id` misto → `POSTING_KEY_CONFLICT`).
  - **T-02 (Baixa)** Faltava replay idempotente com snapshot `REPEATABLE READ` antigo; adicionado
    `PostingServiceIT` cobrindo snapshot antigo e leitura corrente `FOR SHARE`.
  - **T-03 (Baixa)** Faltava concorrência com mesmo `eventId` e payloads divergentes; adicionado
    `PostingConcurrencyIT.mesmoEventIdComPayloadsDivergentesTemUmSucessoERestoConflito` (1 criado
    + replays do vencedor/divergentes conforme payload + conflitos) e caso análogo em
    `AccountServiceIT` para `externalId`.
  - **T-04 (Baixa)** Faltava timeout de lock de 3 s sem efeito parcial; adicionado
    `PostingServiceIT.lockWaitTimeoutNaoEVistoComoDuplicata` e coberto por
    `compose.yaml`/`MySqlIntegrationIT`.
  - **T-05 (Baixa)** Variantes de overflow (`subtractExact`, `credit_used`, `credit_used + credit_reserved`)
    adicionadas em `BalanceTest` e `PostingTest`.
  - **T-06 (Baixa)** Flyway como usuário não-root não era testado; `SchemaConstraintsIT` migra
    banco novo via Flyway como `aetherpay` e confere os dois triggers.
  - **T-07 (Baixa)** Cobertura de ramos públicos e mapeamento 422; `AccountControllerWebTest` cobre
    os seis códigos 422, 405/415 e vazamento de `detail`; testes de serviço cobrem ramos internos.
  - **T-08 (Baixa)** Evidência RED/GREEN e registro de achados em `review.md`/`tasks.md`.
    **Limitação honesta:** não foi capturado um RED separado desta segunda rodada (os testes
    novos e a correção evoluíram juntos no working tree; a primeira execução completa dos ITs
    falhou por expectativas de teste — saldo acumulado da conta `clearing` compartilhada e
    respostas de replay em corridas — não por bug de produção, e os testes foram ajustados); a
    evidência registrada é o GREEN final abaixo. `tasks.md` T042 permanece `[ ]` (revisão humana
    e `consult` forte pendentes).

### Documentação atualizada na segunda rodada

`specs/002-accounting-ledger/research.md` (D3–D6, D9–D12), `data-model.md` (anomalias,
constraints, replay completo, UTC), `plan.md` (Conflict #3, idempotência sem gap lock/T042),
`contracts/posting-port.md` (replay após `apply`, subset, anomalias, timeout),
`contracts/accounts-http.md` (405/415, 5xx interno), `docs/API.md` e `docs/DECISIONS.md`
(ADR 033/034), `docs/ARCHITECTURE.md` (advice global), `specs/002-accounting-ledger/tasks.md`
(T035 `page ≤ 10000` e colunas `VARCHAR(64)` de V1/T003).

### Gate final (working tree sobre `c6f3b2d`, 2026-12-19)

- `./mvnw verify`: **BUILD SUCCESS** — 105 testes unitários, 0 falhas; 51 ITs, 0 falhas
  (`PostingServiceIT` 16, `PostingConcurrencyIT` 4, `AccountServiceIT` 19, `SchemaConstraintsIT` 7,
  `SystemSeedIT` 2, `LedgerAppendOnlyIT` 2, `DatasourceCompatibilityIT` 1; unitários:
  `AccountServiceTest` 11, `PostingServiceTest` 15, `AccountControllerWebTest` 17 + demais
  existentes). Docker ativo.
- `git diff --check` limpo (verificado antes do commit).
- **Pendências obrigatórias para risco Crítico:** revisão humana (não executável por agente) e
  `consult` de tier forte (bloqueado por `OpenCode Go weekly usage limit reached`). A feature
  **não** deve ser declarada pronta nem receber `git push` antes disso. `.specify/memory/constitution.md`
  já estava modificado antes desta feature e não entra no commit.

## Correções do review independente (SEC-01, SEC-02, CR-1..CR-4)

Comandos: unitários `./mvnw test -Dtest=<Classe>`; IT único `./mvnw verify -Dtest=NoSuch -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=<Classe[#método]> -Dfailsafe.failIfNoSpecifiedTests=false`.

| Fix | Teste | RED | GREEN |
|---|---|---|---|
| SEC-01 float na borda | `AccountControllerWebTest.numeroDecimalEmCampoInteiroRetorna400SemChamarServico` | `./mvnw test -Dtest=AccountControllerWebTest`: `10.50`/`10.7` aceitos, serviço chamado (NPE no mock, sem 400) | `spring.jackson.deserialization.accept-float-as-int=false` em `application.properties`; o slice `@WebMvcTest` lê a propriedade; 400 `VALIDATION_ERROR`, `verifyNoInteractions(accountService)` |
| SEC-02 externalId | `AccountTest.externalIdPontoBarraDuplaEEspacoFinalRejeitados`; `AccountServiceIT.externalIdComEspacoFinalNaoCasaComContaExistente` | unitário: `"."` aceito ("Expecting code to raise a throwable"); IT com `AccountService` revertido: `get("acc-x ")` não lançou | `Account.requireValidExternalId` (regex + rejeita `.`/`..`) usada por `open`, `get`, `ledger` |
| CR-1 replay sem gap lock | `PostingReplayLockIT.replayNaoSegraLockEmIdxLedgerPosting` | código anterior: `performance_schema.data_locks` mostrava 3× `idx_ledger_posting|S` (next-key) com o replay aberto | `leg_count` (V1 + `CHECK >= 2`), replay por `posting_key FOR UPDATE` + `leg_count`; `findEntriesByPostingIdForShare` removido; nenhum lock em `idx_ledger_posting`. `PostingServiceTest` atualizado (leg_count divergente/subconjunto = `POSTING_KEY_CONFLICT`) |
| CR-2 teto documentado | — | — | ADR 034, `research.md` D5, `contracts/posting-port.md` |
| CR-3 rollback-only | `PostingServiceIT.erroDeNegocioMarcaTransacaoDoChamadorComoRollbackOnly` (**teste de caracterização**, sem RED) | n/a: fixa contrato já existente (passou na primeira execução, `UnexpectedRollbackException`) | idem |

### CR-1, opção A: pré-checagem sem lock (decisão do desenvolvedor)

O `leg_count` sozinho não bastava: o `INSERT` que falha com duplicata deixa X no supremum de `PRIMARY` e `entry_uuid` até o fim da transação (reproduzido com sessões MySQL 8.0 cruas), e um `post` novo concorrente esperava 3 s.

- **RED** (sobre `b65865d`): `./mvnw verify -Dtest=NoSuch -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=PostingReplayLockIT -Dfailsafe.failIfNoSpecifiedTests=false` → `PostingReplayLockIT.replayAbertoSoTemLockDeRegistroENaoBloqueiaLancamentoNovo` falhou. `data_locks` com o replay aberto: `posting_key|X,REC_NOT_GAP` ×2, `posting_key|S`, `entry_uuid|X,GAP`, `PRIMARY|X supremum pseudo-record`, `PRIMARY|X,REC_NOT_GAP` ×2.
- **GREEN**: `LedgerMapper.findEntriesByPostingKeys` (SELECT sem lock) antes do `Balance.apply`/`INSERT`; chave visível = classificação por `FOR UPDATE` sem tentar o `INSERT`. `data_locks` com o replay aberto: só `posting_key|X,REC_NOT_GAP` ×2 e `PRIMARY|X,REC_NOT_GAP` ×2; o `post` novo em contas disjuntas conclui em < 3 s. Unitários novos: `preChecagemVisivelDevolveDuplicataSemInsertMesmoSemSaldo`, `preChecagemVisivelComConteudoDivergenteEConflitoSemInsert`.
- **Tetos remanescentes** (ADR 034 / `research.md` D5): duplicata concorrente invisível ao snapshot do chamador ainda passa pelo `INSERT`/supremum; falha de regra de negócio com chaves invisíveis pega gap lock até o rollback (contrato rollback-only).
- O `consult` de tier forte e os reviews independentes foram feitos por Claude opus + Gemini-high. **Revisão humana (risco Crítico) continua pendente.**

### CR-1 (re-review): visibilidade parcial no replay

- **RED** (sobre `2650966`): `./mvnw verify -Dtest=NoSuch -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='PostingReplayLockIT#replayComPernaExtraFalhaSemGapLock' -Dfailsafe.failIfNoSpecifiedTests=false` falhou: replay com 3 pernas (d,c do original + e) fez `FOR UPDATE IN (...)` incluindo a chave ausente; `data_locks`: `posting_key|X supremum pseudo-record` + `posting_key|X,REC_NOT_GAP` ×2 + `PRIMARY|X,REC_NOT_GAP` ×2.
- **GREEN**: pré-checagem com `visible.size() != keys.size()` lança `POSTING_KEY_CONFLICT` direto, sem leitura travante; o teste confirma o código e ausência de `GAP`/supremum. ADR 034 e `research.md` D5 ajustados (teto (a) inclui `posting_key S` next-key e a nota de requisições idênticas simultâneas).
