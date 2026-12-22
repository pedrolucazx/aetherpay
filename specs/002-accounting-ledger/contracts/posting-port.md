# Contrato da porta pública — `accounting.service` (FR-016)

Única superfície que outros módulos (`payment`, `settlement`, `fiscal`) podem importar (ADR 030, A3). **Todos os tipos abaixo moram em `accounting/service/`**; nenhum tipo de `accounting/domain/` aparece na assinatura (Conflicts #1). Esboço de assinatura, não código final.

## PostingService

```java
public class PostingService {
	/** Junta-se à transação do chamador (REQUIRED); nunca abre I/O externo. */
	public PostingResult post(PostingCommand command);
}
```

### PostingCommand

| Campo | Regra |
|---|---|
| `String eventId` | identidade da idempotência; `[A-Za-z0-9._-]+` (sem `:`/espaços); `posting_key = eventId + ":" + legKey` (≤ 160 no total) |
| `String description` | 1–255, copiada nas pernas |
| `Long transactionId` / `Long pixReceiptId` | **exatamente um** não nulo (FR-019) |
| `List<Leg> legs` | ≥ 2 |

`Leg`: `String legKey` (único no comando, `[A-Za-z0-9._-]+`), `long accountId` (`BIGINT` interno), `EntryType side` (`DEBIT`/`CREDIT`, não nulo), `long amountCents` (> 0), `OperationType operation` (não nulo).

`EntryType`, `OperationType`, `AccountKind`, `SystemCode` são enums **espelho** em `service/`, com as mesmas constantes dos de `domain/` (teste de paridade).

### PostingResult

`String postingId`, `boolean duplicate`, `List<AppliedLeg> legs` onde `AppliedLeg = (legKey, accountId, side, amountCents, balanceAfterCents)`. Em repetição idempotente: `duplicate = true`, mesmos dados da gravação original, **nenhum efeito** em ledger ou saldo.

### Erros (`AccountingException` com `code`, não verificadas e sem HTTP aqui)

| Situação | `code` |
|---|---|
| < 2 pernas, valor ≤ 0, `legKey` repetido, origem ausente/dupla, campos vazios | `INVALID_POSTING` |
| Σ `DEBIT` ≠ Σ `CREDIT` | `UNBALANCED_POSTING` |
| conta inexistente | `ACCOUNT_NOT_FOUND` |
| débito deixa `CHECKING` < 0 ou `credit_used + credit_reserved > credit_limit` | `INSUFFICIENT_FUNDS_OR_LIMIT` |
| crédito maior que `credit_used` no cartão | `CREDIT_EXCEEDS_USED` |
| conta `BLOCKED`/`SUSPENDED` (regra do Conflicts #6) | `ACCOUNT_NOT_ACTIVE` |
| `posting_key` existente com conteúdo diferente, parcial, subconjunto/sobra de pernas do lançamento original, ou colisão no `UNIQUE(posting_key)` | `POSTING_KEY_CONFLICT` (causa original encadeada quando veio do banco) |
| `addExact` estourou | `AMOUNT_OVERFLOW` |

Repetição idempotente (`duplicate = true`) também vale quando a regra de saldo/limite/status deixou de permitir o lançamento original: a resolução da duplicata acontece antes de relançar `AccountingException` do `apply`, desde que todas as `posting_key` pedidas existam, com o mesmo `posting_id`, `leg_count` igual ao nº de pernas pedidas e mesmo conteúdo. Subconjunto de pernas ou conteúdo divergente continua `POSTING_KEY_CONFLICT`. `DuplicateKeyException` de outra constraint (`entry_uuid` etc.) não é traduzida: sobe com a causa original. Anomalias internas (conta existente sem `balance_records`, duplicata sem registro visível, `INSERT`/`UPDATE` com contagem inesperada) são `IllegalStateException` com log `error`/`cause` — não são erro de domínio. Falha de lock (`CannotAcquireLockException`, timeout 3 s) **sobe sem tradução**: o chamador decide a retentativa. Qualquer exceção reverte o lançamento inteiro (todas as pernas ou nenhuma).

**Contrato rollback-only:** qualquer `AccountingException` lançada por `post` marca a transação do chamador como rollback-only (a porta é `REQUIRED` e junta-se a ela); engolir a exceção e commitar resulta em `UnexpectedRollbackException`. O chamador **não deve continuar** na mesma transação após erro de negócio (`payment` decide a recusa antes de chamar `post`, sob `lockBalances`, e a grava na mesma transação: ADR 035). Isto é o que limita até o rollback o gap lock da checagem de replay após falha de regra (leitura travante de chaves possivelmente inexistentes) — teto aceito, ADR 034. A repetição visível é resolvida por pré-checagem sem lock, sem tentar o `INSERT`.

## AccountService

```java
public class AccountService {
	AccountView create(CreateAccountCommand command);        // idempotente por externalId (ADR 032)
	AccountView get(String externalId);                      // ACCOUNT_NOT_FOUND
	LedgerPage ledger(String externalId, int page, int size);
	long systemAccountId(SystemCode code);                   // para payment/settlement montarem pernas
	BalanceView balance(long accountId);                     // saldo/limite/usado/reservado em centavos
}
```

`AccountView`/`BalanceView`/`LedgerPage` são records em `service/`. `create` devolve também se a conta já existia (o controller usa isso para `201` vs `200`).

## Fora desta porta (de propósito)

- Reservar/liberar `credit_reserved` (autorização, void, expiração): entra com `payment` (FR-014: nem toca o ledger).
- Alterar `status` da conta, atualizar ou apagar `ledger_entries`: **não existe** na API do módulo (SC-005).
- Compensação: é um novo `post` com `eventId` próprio e origem igual à da transação original.
