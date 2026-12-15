# Glossário

Termos de domínio em português, com o nome em inglês ou o identificador usado no código e no DDL (spec v1.1, `requirements/03-spec.md`). Se um identificador mudar na spec, atualize aqui.

## Dinheiro e taxas

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Centavos | `*_cents` (`long` / `BIGINT`) | Unidade de todo valor monetário; R$ 10,50 = `1050L`. Nunca `float`/`double` | §1.1 |
| Ponto-base | basis point, `bps` | Unidade de percentual; 10000 = 100% | §1.1 |
| MDR (taxa de desconto) | `mdr_bps`, `platform_fee_cents` | Taxa cobrada do lojista por meio de pagamento, `floor(V × mdr_bps / 10000)`, toda no primário | §1.4, §4.2 |
| MDR devolvido | `F_r` | Parte do MDR devolvida ao primário no estorno após repasse, `floor(R × mdr_bps / 10000)` | §4.0 |
| Taxa de chargeback | `fee_cents` (1500), `CHARGEBACK_FEE` | 1500 centavos cobrados do primário só quando o lojista perde a disputa | §1.4, §4.4 |
| Prazo de repasse | D+X, `scheduled_settlement_date` | Dias entre a captura e o crédito ao lojista: D+30, D+30·k, D+1, D+0 | §1.4 |

## Contas e saldos

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Conta | `accounts`, `kind` | Conta do comprador, lojista ou sistema | §3 |
| Conta corrente | `CHECKING` | Conta do comprador usada no débito; nunca fica negativa | §1.2, §4.0 |
| Cartão de crédito | `CREDIT_CARD` | Conta do comprador com limite; `DEBIT` aumenta `credit_used` | §1.2, §4.0 |
| Conta do lojista | `MERCHANT` | Recebe os repasses; pode ficar negativa por chargeback ou estorno após repasse | §1.2, §4.0 |
| Conta de sistema | `SYSTEM`, `system_code` | Conta interna da plataforma, uma de cada código, criada no seed | §4.0 |
| Compensação do adquirente | `ACQUIRER_CLEARING` | Valores devidos aos lojistas até o repasse | §4.0 |
| Compensação Pix | `PIX_CLEARING` | Entrada e saída de valores via SPI | §4.0 |
| Pix em suspenso | `PIX_SUSPENSE` | Pix recebido que será devolvido | §4.0 |
| Receita de taxas | `FEE_REVENUE` | MDR e taxas de chargeback | §4.0 |
| Diferenças de liquidação | `SETTLEMENT_DIFFERENCES` | Diferenças da liquidação da bandeira, absorvidas pela plataforma | §4.0, §4.1.1 |
| Saldo disponível | `available_balance` | Saldo de `CHECKING`, `MERCHANT` e `SYSTEM` | §3 |
| Limite de crédito | `credit_limit` | Teto do cartão; `credit_used + credit_reserved ≤ credit_limit` | §3, §4.0 |
| Limite utilizado | `credit_used` | Valor capturado e não estornado | §3 |
| Limite reservado | `credit_reserved` | Valor autorizado e não capturado; não é lançamento | §3, §4.0 |
| Capacidade | capacity | Crédito: `credit_limit − credit_used − credit_reserved`; débito: `available_balance`; Pix: não verifica | §4.1 |
| Limite ou saldo insuficiente | `INSUFFICIENT_FUNDS_OR_LIMIT` | Código de erro `422` quando falta capacidade; transação `REJECTED` | §4.1 |

## Ledger

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Razão contábil | ledger, `ledger_entries` | Registro append-only de partidas dobradas; nunca `UPDATE`/`DELETE` | §1.1, §3, §4.0 |
| Perna | entry, `entry_uuid` | Uma linha do ledger: uma conta, um sentido, um valor > 0 | §3, §4.0 |
| Lançamento | posting, `posting_id` | Grupo de ≥ 2 pernas em que Σ `DEBIT` = Σ `CREDIT` | §4.0 |
| Chave do lançamento | `posting_key` | `<event_id>:<perna>`, UNIQUE; impede lançar o mesmo evento duas vezes | §3 (ADR 012) |
| Débito / Crédito | `DEBIT` / `CREDIT`, `entry_type` | Sentido da perna; o efeito no saldo depende do tipo de conta | §4.0 |
| Tipo de operação | `operation_type` | `PURCHASE_CAPTURE`, `PIX_RECEIPT`, `PIX_RETURN`, `SETTLEMENT_PAYOUT`, `FEE_DEDUCTION`, `REFUND`, `CHARGEBACK_CLAWBACK`, `CHARGEBACK_FEE`, `SETTLEMENT_ADJUSTMENT` | §3 |
| Lançamento compensatório | compensating entry, `parent_transaction_id` | Correção por novo lançamento, referenciando a origem, sem reescrever o histórico | §1.1 |
| Ajuste de liquidação | `SETTLEMENT_ADJUSTMENT` | Lançamento entre `ACQUIRER_CLEARING` e `SETTLEMENT_DIFFERENCES` quando a bandeira liquida valor diferente | §4.1.1 |
| Invariantes | `verify-invariants` | Auditoria: saldo gravado = soma do ledger e Σ DEBIT = Σ CREDIT por `posting_id`; sempre `200` | §6.2 |

## Transação e meios de pagamento

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Transação | `transactions`, `transaction_uuid` | Um pagamento e seu ciclo de vida; `transaction_uuid` é a chave de partição no Kafka | §2.1, §3, §5.3 |
| Meio de pagamento | `payment_method` | `PIX`, `CREDIT_CARD`, `DEBIT_CARD` | §1.3, §3 |
| Iniciada | `INITIATED` | Estado inicial da transação | §2.1 |
| Autorização | `AUTHORIZED` | Crédito aprovado; reserva em `credit_reserved` | §2.1 |
| Captura | `CAPTURED`, `captured_amount_cents` | Consumo efetivo do valor; primeiro lançamento no ledger. Captura parcial fora de escopo | §2.1, §4.0 |
| Cancelamento (void) | `VOIDED` | Cancelamento antes da captura; reserva liberada. Final | §2.1 |
| Expirada | `EXPIRED`, `authorization_expires_at` | Pix sem pagamento válido, ou crédito não capturado em `auth_expiry_days` (padrão 7). Final | §2.1 (ADR 028) |
| Recusada | `REJECTED`, `rejection_code` | Capacidade insuficiente, conta bloqueada ou falha de segurança. Final | §2.1 |
| Parcelado sem juros | installments, `installments` | Crédito em 2–12x; parcela `floor(V/n)`, resto na parcela 1 | §1.3, §4.2 |
| Parcela | installment, `installment_number` | Fração do parcelado; na agenda e na fatura | §3, §4.2 |
| Liquidação da bandeira | card network settlement, `card_network_settlements` | Evento da bandeira com `settled_amount_cents`, idempotente por transação | §4.1.1 |
| Idempotência | idempotency, `idempotency_key`, `idempotency_records` | Mesma chave com mesmo payload devolve a resposta gravada | §3 (ADR 009) |

## Estorno e disputa

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Estorno | refund, `REFUND`, `refunded_amount_cents` | Devolução pelo lojista; a soma nunca passa de `captured_amount_cents` | §2.1, §4.0 |
| Estorno parcial | `PARTIALLY_REFUNDED` | Estorno menor que o capturado; pode se repetir | §2.1 |
| Estornada | `REFUNDED` | Estornos completaram o valor capturado. Final | §2.1 |
| Disputa / contestação | dispute, `disputes`, `DISPUTED` | Contestação do comprador, só em cartões, uma por transação | §2.1, §2.4, §4.4 |
| Motivo da disputa | `reason_category`, `network_reason_code` | Grupo Visa (`FRAUD`, `AUTHORIZATION`, `PROCESSING_ERROR`, `CONSUMER_DISPUTE`) e código livre da bandeira | §3 (ADR 028) |
| Evidência | `dispute_evidences`, `submitted_by` | Material enviado por `BUYER` ou `MERCHANT` | §3 |
| Valor contestado | `disputed_amount_cents` | `captured − refunded` na abertura | §4.4 |
| Estado anterior | `previous_transaction_status` | `CAPTURED` ou `PARTIALLY_REFUNDED`; restaurado se o lojista ganha | §2.1, §4.4 |
| Disputa aberta / ganha / perdida | `OPEN` / `WON` / `LOST` | Estados da disputa; ganha e perdida referem-se ao lojista | §2.4 |
| Chargeback | `CHARGED_BACK` | Disputa perdida pelo lojista; valor volta ao comprador. Final | §2.1, §4.4 |
| Retenção cautelar | hold, `HELD` | Parcelas pendentes travadas por disputa aberta; não é lançamento | §2.3, §4.4 |
| Clawback | `CLAWBACK`, `CHARGEBACK_CLAWBACK` | Parcela cancelada para cobrir chargeback ou estorno | §2.3, §4.4 |
| Dívida do lojista | negative merchant balance | Saldo `MERCHANT` negativo, amortizado pelos próximos repasses | §4.0, §4.4 (ADR 025) |

## Pix

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Cobrança Pix | Pix charge, `pix_charges`, `txid` | Cobrança emitida pelo lojista com `expires_at` | §2.2, §3 |
| Validade da cobrança | `expiracao`, `expires_at` | Segundos, padrão 86400, como `calendario.expiracao` do BCB | §4.3 (ADR 028) |
| Cobrança ativa / paga / expirada | `ACTIVE` / `PAID` / `EXPIRED` | Estados da cobrança | §2.2 |
| Recebimento Pix | Pix receipt, `pix_receipts` | Cada notificação do SPI | §2.2, §3 |
| Identificador fim a fim | `end_to_end_id` | ID do SPI; idempotência natural do recebimento | §3, §4.3 |
| Casado | `MATCHED` | Cobrança `ACTIVE`, valor exato, no prazo | §2.2, §4.3 |
| Devolvido | `RETURNED`, `return_reason` | Recebimento devolvido integralmente: `LATE`, `DIVERGENT_AMOUNT` ou `UNKNOWN_CHARGE` | §2.2, §4.3 |
| SPI | Instant Payment System | Sistema de pagamentos instantâneos do BCB; aqui, simulado | §1.2 |
| MED | Special Return Mechanism | Mecanismo Especial de Devolução do Pix; fora de escopo | §2.1, §9 |

## Split e repasse

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Split | `split_allocations`, `share_bps` | Divisão entre recebedores em bps, Σ = 10000 | §4.2 |
| Recebedor primário | `is_primary` | Lojista titular; exatamente um por transação; recebe o resíduo e paga o MDR | §3, §4.2 |
| Resíduo | residual cents | `V − Σ floor(V × share_bps / 10000)`, entre 0 e N−1, sempre do primário | §4.2 |
| Rateio | pro-rata | Divisão de estorno ou chargeback pela mesma regra do split | §4.0 (ADR 022) |
| Agenda de repasse | settlement schedule, `settlement_schedules` | Parcelas a pagar ao lojista, com bruto, taxa e líquido | §2.3, §3 |
| Bruto / taxa / líquido | `gross_amount_cents` / `platform_fee_cents` / `net_amount_cents` | Valores da parcela antes e depois do MDR | §3 |
| Pendente | `PENDING` | Parcela registrada, aguardando D+X | §2.3 |
| Agendado | `SCHEDULED` | Parcela no lote do dia | §2.3 |
| Repassado | `PAID_OUT` | Creditado na conta `MERCHANT`; saque externo fora de escopo | §2.3 (ADR 025) |

## Fatura do cartão

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Fatura | statement, `card_statements`, `cycle_ref` | Ciclo mensal do cartão, `YYYY-MM` do fechamento | §2.5, §4.5 |
| Dia de fechamento / vencimento | `statement_closing_day` / `statement_due_day` | Dias 1–28 da conta `CREDIT_CARD` | §3, §4.5 |
| Fatura aberta / fechada | `OPEN` / `CLOSED`, `total_cents` | Sempre uma aberta; a fechada é imutável e guarda o total | §2.5 |
| Item da fatura | `card_statement_items`, `item_type` | `AUTHORIZATION`, `PURCHASE`, `INSTALLMENT`, `REFUND_CREDIT`, `CHARGEBACK_CREDIT` | §3, §4.5 |
| Visão imediata | immediate view | A autorização aparece na fatura aberta na hora (RF-01) | §4.5 |

## Fiscal

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Documento fiscal | `fiscal_documents`, `purpose` | Nota de venda (`SALE`) ou de devolução (`RETURN`) | §2.6, §3 |
| NFC-e / NF-e | `NFC_E` / `NF_E` | Nota ao consumidor (padrão) / nota eletrônica | §3, §4.6 |
| SEFAZ | tax authority | Secretaria da Fazenda; aqui, simulada | §1.2, §4.6 |
| Chave de acesso / protocolo | `access_key` / `sefaz_protocol` | Dados da autorização da nota | §2.6, §3 |
| Emissão pendente / processando / emitida | `PENDING_ISSUANCE` / `PROCESSING` / `ISSUED` | Estados até a autorização da SEFAZ | §2.6 |
| Rejeitada pela SEFAZ | `REJECTED_SEFAZ` | Erro cadastral ou tributário; reprocessamento manual | §2.6 |
| Cancelada | `CANCELLED` | Estorno total ou chargeback perdido dentro da janela | §2.6, §4.6 |
| Retificada | `AMENDED`, `parent_document_id` | Venda que recebeu nota de devolução | §2.6, §4.6 |
| Janela de cancelamento | cancellation window, `issued_at` | NFC-e 30 min, NF-e 24h, contados de `issued_at` | §4.6 |
| Fila de mensagens mortas | dead-letter queue, `aetherpay.fiscal.dead-letter` | Destino do evento fiscal após esgotar as retentativas | §4.6, §5.4 |

## Arquitetura

| Termo (PT) | Inglês / código | Definição | Spec |
|---|---|---|---|
| Monólito modular | modular monolith | Um deployable com os módulos `accounting`, `payment`, `settlement`, `fiscal`, `infrastructure`, `simulator` | §5.1 |
| Outbox transacional | transactional outbox, `transactional_outbox` | Evento gravado no mesmo commit da mudança e publicado depois por job | §5.3 |
| Evento | `event_id`, `event_type` | Mensagem do outbox; `event_id` compõe o `posting_key` | §3, §5.4 |
| Lock ordenado | `SELECT ... FOR UPDATE`, `account_id ASC` | Ordem determinística de lock para evitar deadlock | §4.1 |
| Profile de caos | `chaos` | Profile Spring que registra os endpoints `/simulators/v1/*` | §6 (ADR 020) |
