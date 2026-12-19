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
