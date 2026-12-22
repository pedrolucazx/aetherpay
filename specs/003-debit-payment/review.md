# Review & Evidência TDD — 003-debit-payment

**Feature**: `specs/003-debit-payment` (Issue #3 — Pagamento no débito com captura imediata)  
**Risco**: Crítico

## Evidência TDD

| Task / Critério | Teste | Comando | RED (saída real) | GREEN (saída real) |
|---|---|---|---|---|
| T001 (Setup) | Base existente | `./mvnw verify` | sem RED: verificação da base antes de qualquer mudança | `BUILD SUCCESS` — Surefire: `Tests run: 110, Failures: 0, Errors: 0, Skipped: 0`; Failsafe: `Tests run: 55, Failures: 0, Errors: 0, Skipped: 0` |
| T002–T005 (FR-020, Schema) | `SchemaConstraintsIT` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='SchemaConstraintsIT'` | `expected: 6 but was: 3`; `fkDeLedgerRejeitaTransactionInexistente`: `Expecting code to raise a throwable`; `checksDeTransactionsRejeitamLinhasInvalidas`: tabela `transactions` inexistente; `v6FalhaComLancamentoOrfaoSemCorrigirDados`: `No migration with a target version 5 could be found` | `./mvnw verify -Dtest=Nenhum -Dsurefire.failIfNoSpecifiedTests=false`: `Tests run: 58, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`) |
