# Contrato: `PaymentCapturedEvent` no outbox

Gravado por `payment` na mesma transação da captura. A publicação em `aetherpay.payments.captured` é da #14 (spec §5.4); até lá a linha fica `PENDING`.

## Escrita

```java
// infrastructure/service
@Transactional(propagation = Propagation.MANDATORY)
public void append(String eventId, String aggregateType, String aggregateId, String eventType, Object payload);
```

## Linha em `transactional_outbox`

| Coluna | Valor |
|---|---|
| `event_id` | `capture-<transaction_uuid>` |
| `aggregate_type` | `TRANSACTION` |
| `aggregate_id` | `transaction_uuid` (chave de partição no Kafka) |
| `event_type` | `PaymentCapturedEvent` |
| `status` | `PENDING` |

## `payload`

```json
{
  "eventId": "capture-0b6f3c1e-6d0e-4b43-9a55-0f1f7f1f2a10",
  "transactionId": "0b6f3c1e-6d0e-4b43-9a55-0f1f7f1f2a10",
  "buyerAccountId": "acc-comprador-001",
  "merchantAccountId": "acc-lojista-001",
  "paymentMethod": "DEBIT_CARD",
  "installments": 1,
  "capturedAmountCents": 2000,
  "capturedAt": "2026-12-22T12:00:00Z"
}
```

- Contas pelo `external_id`; ids internos não entram.
- Valores em centavos inteiros.
- `REJECTED` não gera evento: a spec §5.4 não define tópico para recusa.
- Para a #14: `created_at` tem precisão de segundos, então o publisher precisa desempatar por `id`.
