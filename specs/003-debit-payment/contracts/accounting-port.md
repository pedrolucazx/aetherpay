# Contrato: acréscimos à porta de `accounting`

Complementa [posting-port.md](../../002-accounting-ledger/contracts/posting-port.md). Nada existente muda de assinatura. Todos os tipos ficam em `accounting/service/` (A3).

## `AccountService.findReference`

```java
@Transactional(readOnly = true)
public Optional<AccountReference> findReference(String externalId);

public record AccountReference(long accountId, AccountKind kind, boolean active) {}
```

- Conta inexistente → `Optional.empty()`. Quem chama decide o erro, sem precisar capturar `AccountingException`.
- `externalId` fora do padrão → `AccountingException(VALIDATION_ERROR)`, traduzida para `400` pelo advice global de `accounting`.
- `active` é verdadeiro só para `ACTIVE`.
- `accountId` é interno: não pode sair em resposta HTTP nem em evento.

## `PostingService.post`

`transactionId`, quando informado, precisa existir em `transactions`: a V6 criou a FK `ledger_entries.transaction_id`. Sem a linha, `post()` falha com `DataIntegrityViolationException` (erro técnico, não de domínio) e desfaz tudo. Quem chama grava a transação antes de lançar.

## `PostingService.lockBalances`

```java
@Transactional(propagation = Propagation.MANDATORY)
public List<BalanceView> lockBalances(Collection<Long> accountIds);
```

- Trava `balance_records` com `FOR UPDATE`, sem repetição e em `account_id ASC` (ADR 007). Devolve os saldos lidos sob o lock, na mesma ordem.
- `MANDATORY`: chamar fora de transação é erro de programação, porque o lock acabaria na hora.
- Registro de saldo ausente → `IllegalStateException` com log, igual a `post()`.
- Timeout de lock sobe sem tradução.

**Uso obrigatório por quem chama**: deve ser o primeiro comando SQL da transação e incluir todas as contas do `post()` seguinte. Travar um subconjunto e deixar `post()` travar o resto pode inverter a ordem e causar deadlock.

## Uso no débito

`lockBalances([CHECKING, ACQUIRER_CLEARING])` e, se aprovado, `post()` com:

| Campo | Valor |
|---|---|
| `eventId` | `capture-<transaction_uuid>` |
| `description` | `Captura débito` |
| `transactionId` | id interno da linha recém-inserida |
| perna `debit` | `CHECKING`, `DEBIT`, V, `PURCHASE_CAPTURE` |
| perna `credit` | `ACQUIRER_CLEARING`, `CREDIT`, V, `PURCHASE_CAPTURE` |
