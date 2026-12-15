# API

Contrato detalhado gerado pelo SpringDoc a partir do código:

- `GET /v3/api-docs` — OpenAPI JSON
- `GET /swagger-ui.html` — Swagger UI

Este arquivo guarda as regras transversais que o OpenAPI não expressa.

## Endpoints existentes

| Método | Rota | Resposta |
|---|---|---|
| GET | `/health` | `200 {"service":"aetherpay","status":"UP"}` |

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

- **Idempotência:** toda escrita exige chave de idempotência. Repetição com mesmo payload devolve a resposta original (status + corpo de `idempotency_records`); mesma chave com payload diferente (`request_hash` divergente) é erro. Nome do header a definir (sugestão: `Idempotency-Key`).
- **Valores** trafegam como inteiro em centavos (`amountCents`), nunca decimal.
- **Erro de negócio** usa `422` com código de domínio explícito. Primeiro código definido: `INSUFFICIENT_FUNDS_OR_LIMIT` (spec §4.1).
- Validação de entrada no servidor, sempre.
- Erro nunca expõe stack trace, SQL ou nome de classe.
- Todo endpoint tem `@Operation` e `@Tag` em português.

## Em aberto

- Formato do corpo de erro. Candidato: Problem Details (RFC 9457, `ProblemDetail` nativo do Spring) com campo `code` carregando o código de domínio. Decidir na primeira feature com erro (ADR).
- Versionamento das rotas de negócio (os simuladores já usam `/v1`).
