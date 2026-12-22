# API

Contrato detalhado gerado pelo SpringDoc a partir do código:

- `GET /v3/api-docs` — OpenAPI JSON
- `GET /docs` — Swagger UI

Este arquivo guarda as regras transversais que o OpenAPI não expressa.

## Endpoints existentes

| Método | Rota | Resposta |
|---|---|---|
| GET | `/health` | `200 {"service":"aetherpay","status":"UP"}` |
| POST | `/accounts` | `201` (`Location: /accounts/{externalId}`) se nova ou `200` se o mesmo `externalId` já existe com payload igual; `AccountResponse`. `409 EXTERNAL_ID_CONFLICT` para payload divergente; `400 VALIDATION_ERROR` |
| GET | `/accounts/{id}` | `200` `AccountResponse`; `404 ACCOUNT_NOT_FOUND`. `{id}` é o `external_id` (nunca o `BIGINT` interno); inclui contas `SYSTEM` |
| GET | `/accounts/{id}/ledger?page=0&size=50` | `200 {"items": [...], "page": 0, "size": 50, "hasNext": false}` em ordem `created_at ASC, id ASC`; `page` 0–10000, `size` 1–200 (fora disso `400 VALIDATION_ERROR`); `404 ACCOUNT_NOT_FOUND` |
| POST | `/payments` | `201` (sem `Location`) com `PaymentResponse` na captura no débito; exige header `Idempotency-Key` (`[\x21-\x7E]{1,128}`). Recusa (`INSUFFICIENT_FUNDS_OR_LIMIT`, `ACCOUNT_NOT_ACTIVE`) retorna `422` Problem Details com `transactionId` e `transactionStatus: REJECTED`. `400 VALIDATION_ERROR`, `404 ACCOUNT_NOT_FOUND`, `409 IDEMPOTENCY_KEY_CONFLICT`, `503 SERVICE_UNAVAILABLE`, `500 INTERNAL_ERROR`. `Accept` incompatível com `application/json` → `406` sem `code`, recusado antes de processar |

`AccountResponse` (`POST`/`GET /accounts/{id}`): `externalId`, `ownerExternalId`, `kind`
(`CHECKING|CREDIT_CARD|MERCHANT|SYSTEM`), `status`, `availableBalanceCents` (só fora de cartão),
`creditLimitCents`/`creditUsedCents`/`creditReservedCents` (só `CREDIT_CARD`), `statementClosingDay`,
`statementDueDay`; campos inaplicáveis ao tipo vêm `null`. Cada item do extrato traz `entryUuid`,
`postingId`, `postingKey`, `entryType`, `operationType`, `amountCents`, `balanceAfterCents`
(em cartão = crédito usado após a perna), `description`, `createdAt` (ISO-8601 UTC); origem interna
(`transaction_id`/`pix_receipt_id`) não sai na resposta. Contrato completo em
`specs/002-accounting-ledger/contracts/accounts-http.md`.

## Endpoints previstos na spec

Simuladores e auditoria (spec §6), todos sob `/simulators/v1` e registrados só com o profile `chaos` (ADR 020):

| Método | Rota | Função |
|---|---|---|
| POST | `/simulators/v1/payments/process` | header `X-Simulator-Action: FORCE_TIMEOUT \| FORCE_INSUFFICIENT_LIMIT \| FORCE_OUT_OF_ORDER \| SUCCESS` |
| POST | `/simulators/v1/pix/expired-settlement` | Pix 2h após o TTL |
| POST | `/simulators/v1/sefaz/mock-outage` | taxa de erro/latência da SEFAZ simulada |
| POST | `/simulators/v1/pix/receipt` | recebimento Pix arbitrário (casado, divergente, desconhecido) |
| POST | `/simulators/v1/disputes/{transactionUuid}/resolve` | força `WON`/`LOST` |
| GET | `/simulators/v1/audit/ledger/verify-invariants` | sempre `200` com `{divergent, checkedAccounts, diffs}` (ADR 020) |

Endpoints de negócio (autorizar, capturar, estornar, disputar, Pix) **não estão especificados** na spec; cada um é definido na spec da feature (`specs/00X`).

## Regras

- **Idempotência:** toda escrita exige chave de idempotência. Repetição com mesmo payload devolve a resposta original (status + corpo de `idempotency_records`); mesma chave com payload diferente (`request_hash` divergente) é erro. Header adotado: `Idempotency-Key` (`[\x21-\x7E]{1,128}`). Na Onda 1, `POST /accounts` usa o próprio `externalId` como chave natural (ADR 032): repetir com payload igual devolve `200` e a conta existente; divergente devolve `409 EXTERNAL_ID_CONFLICT`. Em `POST /payments`, até o filtro geral da Onda 2, a unicidade de `transactions.idempotency_key` garante a idempotência (ADR 035): repetir com o mesmo conteúdo devolve `201` ou `422` originais; conteúdo diferente devolve `409 IDEMPOTENCY_KEY_CONFLICT` (precedência: formato da entrada → chave já usada → conta inexistente → tipo de conta → status → saldo); chave usada em `400`, `404` ou falha técnica sem gravação continua livre.
- **Valores** trafegam como inteiro em centavos (`amountCents`), nunca decimal.
- **Erro HTTP** usa Problem Details (RFC 9457, `application/problem+json`, `type: about:blank`) com a propriedade extra `code` de domínio estável (`UNBALANCED_POSTING`, `INVALID_POSTING`, `INSUFFICIENT_FUNDS_OR_LIMIT`, `ACCOUNT_NOT_FOUND`, `ACCOUNT_NOT_ACTIVE`, `EXTERNAL_ID_CONFLICT`, `POSTING_KEY_CONFLICT`, `IDEMPOTENCY_KEY_CONFLICT`, `VALIDATION_ERROR`, `SERVICE_UNAVAILABLE`, `INTERNAL_ERROR`, entre outros). Status por código: `VALIDATION_ERROR` → `400` (também usado em `405` método não suportado e `415` `Content-Type` não suportado), `ACCOUNT_NOT_FOUND` → `404`, conflitos → `409`, demais regras de negócio → `422` (`ADR 033`; tabela completa em `specs/002-accounting-ledger/research.md` D10), falha transitória de banco/lock → `503 SERVICE_UNAVAILABLE` (repetível com a mesma chave), falha inesperada → `500 INTERNAL_ERROR`. JSON malformado e parâmetro com tipo errado saem com `400 VALIDATION_ERROR`, inclusive número enviado como texto e enum enviado como número. Exceção: `406` (`Accept` incompatível) sai sem `code`. O advice de `accounting` é global (sem escopo de controller) para cobrir 405/415 quando nenhum handler é resolvido e `AccountingException` vinda da porta pública em controllers de outros módulos; o advice de `payment` (`PaymentExceptionHandler`) é restrito a `PaymentController` com `@Order` à frente do advice global (ADR 035).
- Validação de entrada no servidor, sempre.
- Erro nunca expõe stack trace, SQL ou nome de classe; `detail` e `title` são mensagens de domínio/genéricas em português.
- Todo endpoint tem `@Operation` e `@Tag` em português.

## Em aberto

- Versionamento das rotas de negócio (os simuladores já usam `/v1`).
