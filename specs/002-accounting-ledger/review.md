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
