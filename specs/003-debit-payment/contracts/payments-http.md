# Contrato HTTP: `POST /payments`

Sem autenticação até a Onda 2 (ADR 031). Valores em centavos inteiros. Contas identificadas pelo `external_id`; nenhum id interno sai na resposta. `@Tag` e `@Operation` em português.

## Request

```http
POST /payments
Content-Type: application/json
Idempotency-Key: pedido-2026-0001
```

```json
{
  "buyerAccountId": "acc-comprador-001",
  "merchantAccountId": "acc-lojista-001",
  "amountCents": 2000,
  "paymentMethod": "DEBIT_CARD",
  "installments": 1
}
```

`installments` é opcional. Regras de cada campo em [data-model.md](../data-model.md#validação-de-entrada).

## Captura: `201`

```json
{
  "transactionId": "0b6f3c1e-6d0e-4b43-9a55-0f1f7f1f2a10",
  "transactionStatus": "CAPTURED",
  "buyerAccountId": "acc-comprador-001",
  "merchantAccountId": "acc-lojista-001",
  "paymentMethod": "DEBIT_CARD",
  "installments": 1,
  "amountCents": 2000,
  "capturedAmountCents": 2000,
  "capturedAt": "2026-12-22T12:00:00Z"
}
```

Sem `Location`: `GET /payments/{id}` está fora de escopo.

## Recusa: `422`

`application/problem+json` (ADR 033), com duas propriedades a mais:

```json
{
  "type": "about:blank",
  "title": "Saldo ou limite insuficiente",
  "status": 422,
  "detail": "Pagamento recusado: saldo insuficiente.",
  "code": "INSUFFICIENT_FUNDS_OR_LIMIT",
  "transactionId": "5e0c2a0e-3a57-4b0e-8d0b-5a3f0c9d7e21",
  "transactionStatus": "REJECTED"
}
```

`title` e `detail` dependem só do `code`, para a repetição devolver o mesmo corpo:

| `code` | `title` | `detail` |
|---|---|---|
| `INSUFFICIENT_FUNDS_OR_LIMIT` | Saldo ou limite insuficiente | Pagamento recusado: saldo insuficiente. |
| `ACCOUNT_NOT_ACTIVE` | Conta não ativa | Pagamento recusado: conta não ativa. |
| `VALIDATION_ERROR` | Requisição inválida | Dados do pagamento inválidos. |
| `ACCOUNT_NOT_FOUND` | Conta não encontrada | Conta inexistente. |
| `IDEMPOTENCY_KEY_CONFLICT` | Conflito de idempotência | Chave de idempotência já usada com conteúdo diferente. |
| `SERVICE_UNAVAILABLE` | Serviço indisponível | Falha temporária. Repita com a mesma chave. |
| `INTERNAL_ERROR` | Erro interno | Falha inesperada ao processar o pagamento. |

Erros traduzidos pelo advice de `accounting` (ex.: `external_id` fora do formato) usam os textos dele.

## Erros

| Situação | Status | `code` | Grava transação? |
|---|---|---|---|
| Header ausente ou inválido, campo inválido, JSON malformado, meio diferente de `DEBIT_CARD`, `installments` diferente de 1 | `400` | `VALIDATION_ERROR` | não |
| Comprador não é `CHECKING` ou recebedor não é `MERCHANT` | `400` | `VALIDATION_ERROR` | não |
| Conta inexistente | `404` | `ACCOUNT_NOT_FOUND` | não |
| Chave já usada com conteúdo diferente | `409` | `IDEMPOTENCY_KEY_CONFLICT` | não |
| Comprador ou lojista `BLOCKED`/`SUSPENDED` | `422` | `ACCOUNT_NOT_ACTIVE` | sim, `REJECTED` |
| Saldo insuficiente | `422` | `INSUFFICIENT_FUNDS_OR_LIMIT` | sim, `REJECTED` |
| Espera de lock acima de 3 s, deadlock, banco indisponível | `503` | `SERVICE_UNAVAILABLE` | não; exceção: se a conexão cair durante o `COMMIT`, pode ter gravado. Repetir com a mesma chave é seguro nos dois casos |
| `Accept` incompatível com `application/json` | `406` | sem `code` | não (recusado antes de processar) |
| Falha interna inesperada | `500` | `INTERNAL_ERROR` | não |

Só a recusa de negócio registrada traz `transactionId`. Nenhum erro expõe SQL, stack trace ou nome de classe.

**Precedência**: formato da entrada → chave já usada → conta inexistente → tipo de conta → status → saldo.

## Repetição

| Situação | Resposta |
|---|---|
| Mesma chave e conteúdo, original capturado | `201` com o corpo original |
| Mesma chave e conteúdo, original recusado | `422` com o corpo original, mesmo que o saldo tenha mudado |
| Mesma chave e conteúdo após `503` ou `500` | se nada foi gravado, processa normalmente; se o commit chegou a ocorrer, devolve o resultado gravado |
| Mesma chave após `400` ou `404` | a chave continua livre; processa normalmente |
| Requisições idênticas simultâneas | todas recebem o mesmo resultado; um único efeito |

"Conteúdo" é: comprador, lojista, valor, meio e parcelas. `installments` ausente equivale a `1`.
