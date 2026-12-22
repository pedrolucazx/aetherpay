# Data Model: Pagamento no débito

Base: `docs/requirements/03-spec.md` §3. Aqui só o que esta feature cria, usa ou acrescenta.

## `transactions` (V4, dono: `payment`)

DDL da spec §3 completo, inclusive colunas que só outras features usam (`authorization_expires_at`, `refunded_amount_cents`, `parent_transaction_id`, `metadata_json`), para não refazer a tabela a cada onda.

| Coluna | Uso no débito |
|---|---|
| `transaction_uuid` | UUID gerado pelo servidor; único id exposto |
| `idempotency_key` | valor do header; `UNIQUE` |
| `source_account_id` / `target_account_id` | `CHECKING` do comprador / `MERCHANT` |
| `payment_method`, `installments` | `DEBIT_CARD`, `1` |
| `status` | `CAPTURED` ou `REJECTED`; `INITIATED` nunca é gravado (research D5) |
| `rejection_code` | `INSUFFICIENT_FUNDS_OR_LIMIT` ou `ACCOUNT_NOT_ACTIVE`; nulo na captura |
| `amount_cents` | valor pedido |
| `captured_amount_cents` | igual ao pedido na captura; `0` na recusa |
| `captured_at` | `LocalDateTime` em UTC, truncado para segundos (research D7); nulo na recusa |

`CHECK`s acrescentados (Conflict 6):

| Nome | Regra |
|---|---|
| `ck_tx_amount` | `amount_cents > 0` |
| `ck_tx_captured` | `captured_amount_cents BETWEEN 0 AND amount_cents` |
| `ck_tx_refunded` | `refunded_amount_cents BETWEEN 0 AND captured_amount_cents` |
| `ck_tx_rejection` | `(status = 'REJECTED') = (rejection_code IS NOT NULL)` |

## `transactional_outbox` (V5, dono: `infrastructure`)

DDL da spec §3 sem alteração. Conteúdo da linha em [payment-captured-event.md](contracts/payment-captured-event.md).

## `ledger_entries` (V6, dono: `accounting`)

- `INDEX idx_ledger_transaction (transaction_id)`
- `CONSTRAINT fk_ledger_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(id)`, sem ação de `ON DELETE`/`ON UPDATE`
- Os dois no mesmo `ALTER TABLE` (research D9)

`pix_receipt_id` continua sem FK até a #5. O `CHECK` de origem e os triggers não mudam.

## Domínio (`payment/domain`, Java puro)

### `TransactionStatus`

Enum com os 10 estados e `canTransitionTo(next)`, contendo a tabela inteira da spec §2.1:

| De | Para |
|---|---|
| `INITIATED` | `AUTHORIZED`, `CAPTURED`, `REJECTED`, `EXPIRED` |
| `AUTHORIZED` | `CAPTURED`, `VOIDED`, `EXPIRED` |
| `CAPTURED` | `PARTIALLY_REFUNDED`, `REFUNDED`, `DISPUTED` |
| `PARTIALLY_REFUNDED` | `PARTIALLY_REFUNDED`, `REFUNDED`, `DISPUTED` |
| `DISPUTED` | `CAPTURED`, `PARTIALLY_REFUNDED`, `CHARGED_BACK` |
| `REJECTED`, `EXPIRED`, `VOIDED`, `REFUNDED`, `CHARGED_BACK` | nenhum (finais) |

O débito exercita só `INITIATED → CAPTURED` e `INITIATED → REJECTED`.

### `Transaction`

Record imutável. A criação nasce em `INITIATED`; toda mudança passa por um único método que consulta `canTransitionTo` e lança `IllegalStateException` se a transição for inválida (vira `500`).

Decisão do débito, nesta ordem:

1. Comprador ou lojista não ativo → `REJECTED`, `ACCOUNT_NOT_ACTIVE`.
2. `available < amount` → `REJECTED`, `INSUFFICIENT_FUNDS_OR_LIMIT`.
3. Senão → `CAPTURED`, com `capturedAmountCents = amountCents` e `capturedAt`.

### Validação de entrada

| Campo | Regra |
|---|---|
| `Idempotency-Key` | obrigatória, `[\x21-\x7E]{1,128}` |
| `buyerAccountId`, `merchantAccountId` | obrigatórios, formato de `external_id` (validado por `accounting`) |
| `amountCents` | obrigatório, inteiro `> 0` |
| `paymentMethod` | obrigatório, `DEBIT_CARD` |
| `installments` | ausente ou `1` |

### `PaymentErrorCode`

`VALIDATION_ERROR`, `ACCOUNT_NOT_FOUND`, `INSUFFICIENT_FUNDS_OR_LIMIT`, `ACCOUNT_NOT_ACTIVE`, `IDEMPOTENCY_KEY_CONFLICT`, `SERVICE_UNAVAILABLE`, `INTERNAL_ERROR`. Os quatro primeiros têm o mesmo nome dos códigos de `accounting`, porque são o mesmo contrato para o cliente.

## Gravações por resultado

| Tabela | `CAPTURED` | `REJECTED` | Falha técnica |
|---|---|---|---|
| `transactions` | 1 | 1 | 0 |
| `balance_records` | `CHECKING` −V, `ACQUIRER_CLEARING` +V | intacto | intacto |
| `ledger_entries` | 2 pernas `PURCHASE_CAPTURE` | 0 | 0 |
| `transactional_outbox` | 1 `PENDING` | 0 | 0 |
