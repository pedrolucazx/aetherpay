# Contrato HTTP — accounting

Sem autenticação nesta feature (Onda 2, ADR 031). Valores em **centavos inteiros** (`...Cents`). O contrato final é gerado pelo SpringDoc (`@Tag`/`@Operation` em português); este arquivo fixa o que o OpenAPI não expressa. `{id}` nas rotas é o **`external_id`** (Conflicts #7), nunca o `BIGINT` interno.

## POST /accounts

Cria conta `CHECKING`, `CREDIT_CARD` ou `MERCHANT`. Idempotente por `externalId` (ADR 032).

Request:

```json
{
  "externalId": "acc-cartao-001",
  "ownerExternalId": "cli-123",
  "kind": "CREDIT_CARD",
  "creditLimitCents": 500000,
  "statementClosingDay": 10,
  "statementDueDay": 20
}
```

- `kind` ∈ `CHECKING | CREDIT_CARD | MERCHANT` (`SYSTEM` → `400 VALIDATION_ERROR`).
- `creditLimitCents`, `statementClosingDay`, `statementDueDay`: obrigatórios em `CREDIT_CARD` (dias 1–28, limite ≥ 0), **proibidos** nos demais.
- `externalId`: `[A-Za-z0-9._:-]{1,64}`; `ownerExternalId`: 1–64, obrigatório.

| Resultado | Status | Corpo |
|---|---|---|
| Conta nova | `201` + `Location: /accounts/{externalId}` | `AccountResponse` |
| Mesmo `externalId`, payload igual | `200` | `AccountResponse` da conta existente |
| Mesmo `externalId`, payload divergente | `409` `EXTERNAL_ID_CONFLICT` | Problem Details |
| Campo inválido / JSON malformado | `400` `VALIDATION_ERROR` | Problem Details |
| Método HTTP não suportado na rota | `405` `VALIDATION_ERROR` | Problem Details |
| `Content-Type` não suportado | `415` `VALIDATION_ERROR` | Problem Details |
| Anomalia interna (conta sem registro de saldo, duplicata sem registro visível, contagem de linhas inesperada) | `5xx` | erro interno (não Problem Details de negócio; logado com causa) |

`AccountResponse`:

```json
{
  "externalId": "acc-cartao-001",
  "ownerExternalId": "cli-123",
  "kind": "CREDIT_CARD",
  "status": "ACTIVE",
  "availableBalanceCents": null,
  "creditLimitCents": 500000,
  "creditUsedCents": 0,
  "creditReservedCents": 0,
  "statementClosingDay": 10,
  "statementDueDay": 20
}
```

Campos de saldo que não se aplicam ao tipo vêm `null` (`availableBalanceCents` só em `CHECKING`/`MERCHANT`/`SYSTEM`; os três de crédito só em `CREDIT_CARD`). Conta recém-criada: saldo/uso/reserva `0`.

## GET /accounts/{id}

`200` `AccountResponse` | `404` `ACCOUNT_NOT_FOUND`. Inclui as contas `SYSTEM` (`SYSTEM:ACQUIRER_CLEARING`, ...), com `kind: "SYSTEM"` e `ownerExternalId: null`.

## GET /accounts/{id}/ledger?page=0&size=50

Pernas da conta em ordem `created_at ASC, id ASC`. `page` 0–10000 (padrão 0), `size` 1–200 (padrão 50); fora disso → `400 VALIDATION_ERROR`. O teto de `page` limita o custo do `OFFSET` (research D11); a sessão/banco roda em UTC para `createdAt` ISO-8601.

```json
{
  "items": [
    {
      "entryUuid": "7b1c...",
      "postingId": "e0f2...",
      "postingKey": "evt-1:debit",
      "entryType": "DEBIT",
      "operationType": "PURCHASE_CAPTURE",
      "amountCents": 1050,
      "balanceAfterCents": 1050,
      "description": "Captura crédito",
      "createdAt": "2026-12-19T12:00:00Z"
    }
  ],
  "page": 0,
  "size": 50,
  "hasNext": false
}
```

`balanceAfterCents` em `CREDIT_CARD` = `credit_used` após a perna. Origem (`transaction_id`/`pix_receipt_id`) não é exposta. Conta inexistente → `404 ACCOUNT_NOT_FOUND`; conta sem lançamentos → `200` com `items: []`.

## Erros — Problem Details (ADR 033)

`Content-Type: application/problem+json`, RFC 9457, com propriedade extra `code`:

```json
{
  "type": "about:blank",
  "title": "Conflito de identificador externo",
  "status": 409,
  "detail": "Já existe conta com este externalId e dados diferentes.",
  "code": "EXTERNAL_ID_CONFLICT"
}
```

`detail` nunca contém SQL, stack trace nem nome de classe (FR-018). Tabela completa de `code` ↔ status em `research.md` D10. `INSUFFICIENT_FUNDS_OR_LIMIT` reaproveita o código já definido na spec §4.1. Método não suportado (`405`) e `Content-Type` não suportado (`415`) também saem como `application/problem+json` com `code = VALIDATION_ERROR`. O advice de accounting é registrado sem escopo de controller para conseguir tratar esses erros com `HandlerMethod == null` e `AccountingException` originada da porta pública em controllers de outros módulos; conta existente sem registro de saldo é inconsistência interna (erro 5xx logado), não `404`/`409`.
