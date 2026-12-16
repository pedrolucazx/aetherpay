# Cenários de aceite

Cenários Given/When/Then (Dado/Quando/Então) para os 7 casos de uso do PRD §4, na ordem do mapa de `docs/PRD.md`. Cada um cita os RF e as seções da spec v1.1 (`requirements/03-spec.md`) que comprova. Servem de ponto de partida para os critérios de aceite das specs de feature (`specs/00X`).

Convenções:
- Valores em centavos (`long`); MDR em basis points; `floor` em toda divisão (spec §4.2).
- Tabela de taxas (spec §1.4): crédito à vista 299 bps D+30; parcelado 349 bps, parcela k em D+30·k; débito 149 bps D+1; Pix 99 bps D+0; taxa de chargeback 1500.
- **D+X em dias corridos.** A spec não diz se D+X conta dias úteis; os exemplos usam dias corridos.
- **invariante de ledger** = cenário que movimenta dinheiro. Ao final dele vale: Σ `DEBIT` = Σ `CREDIT` por `posting_id`, saldo de `balance_records` = soma do ledger, nenhum `UPDATE`/`DELETE` em `ledger_entries` (`docs/TESTING.md`).
- Endpoints de negócio ainda não estão definidos (`docs/API.md`), por isso os passos dizem "autorizar", "capturar", "estornar" sem rota.
- Todos os números foram recalculados pelo script do [Apêndice](#apêndice-verificação-dos-números).

## UC1 — Compra com reflexo imediato e liquidação

### C1.1 Crédito à vista: autorizar, capturar e agendar o repasse

`RF-01` `RF-02` `RF-04` `RF-11` `RF-16` `RF-17` `RF-18` · spec §1.3, §1.4, §2.1, §4.0, §4.5 · **invariante de ledger**

```gherkin
Dado uma conta CREDIT_CARD com credit_limit 500000, credit_used 0 e credit_reserved 0
E uma fatura OPEN para essa conta
Quando o comprador autoriza uma compra de 10000 em 1x em 2027-01-08
Então a transação vai de INITIATED para AUTHORIZED
E credit_reserved passa a 10000 e credit_used continua 0
E a fatura OPEN ganha um item AUTHORIZATION de 10000
E nenhum lançamento é gravado em ledger_entries
Quando a transação é capturada em 2027-01-10
Então a transação vai para CAPTURED com captured_amount_cents 10000
E credit_reserved volta a 0 e credit_used passa a 10000
E o item AUTHORIZATION é substituído por um item PURCHASE de 10000
E um lançamento com o mesmo posting_id debita CREDIT_CARD 10000 e credita ACQUIRER_CLEARING 10000
E é criada uma parcela PENDING com bruto 10000, platform_fee_cents 299, líquido 9701 e data 2027-02-09 (D+30)
```

### C1.2 Fechamento de fatura com autorização pendente

`RF-01` `RF-17` · spec §2.5, §4.5 (ADR 013, 027)

```gherkin
Dado uma conta CREDIT_CARD com statement_closing_day 10
E a fatura OPEN de cycle_ref "2027-01" com um item PURCHASE de 10000
E uma compra de 8000 autorizada em 2027-01-09 e ainda não capturada (item AUTHORIZATION de 8000)
Quando o job de fechamento roda em 2027-01-10
Então a fatura "2027-01" vai para CLOSED com total_cents 10000, sem o item AUTHORIZATION
E abre a fatura OPEN de cycle_ref "2027-02"
E o item AUTHORIZATION de 8000 é levado para a fatura "2027-02"
Quando a compra de 8000 é capturada em 2027-01-12
Então o item PURCHASE de 8000 entra só na fatura "2027-02"
E a fatura "2027-01" não muda
```

### C1.3 Conciliação da liquidação da bandeira com diferença

`RF-03` `RF-16` · spec §4.0, §4.1.1 (ADR 023) · **invariante de ledger**

```gherkin
Dado uma transação de crédito CAPTURED com captured_amount_cents 10000
Quando a bandeira simulada envia a liquidação com settled_amount_cents 9990 e settlement_date 2027-01-11
Então card_network_settlements grava difference_cents -10
E um lançamento SETTLEMENT_ADJUSTMENT debita SETTLEMENT_DIFFERENCES 10 e credita ACQUIRER_CLEARING 10
E a parcela do lojista e a fatura do comprador não mudam
E nenhum lançamento anterior é alterado
Quando a mesma liquidação chega de novo para essa transação
Então nada é gravado (card_network_settlements.transaction_id é UNIQUE)
```

### C1.4 Autorização não capturada expira

`RF-01` `RF-02` · spec §2.1, §4.5 (ADR 028)

```gherkin
Dado uma compra de crédito de 10000 autorizada em 2027-01-05 10:00 com auth_expiry_days padrão (7)
E authorization_expires_at = 2027-01-12 10:00
E credit_reserved 10000 e um item AUTHORIZATION de 10000 na fatura OPEN
Quando o job de expiração roda depois de 2027-01-12 10:00 sem captura
Então a transação vai de AUTHORIZED para EXPIRED (estado final)
E credit_reserved volta a 0
E o item AUTHORIZATION sai da fatura OPEN
E nenhum lançamento é gravado em ledger_entries
```

## UC2 — Recusa por limite ou saldo

### C2.1 Crédito acima do limite disponível

`RF-02` `RF-05` · spec §2.1, §4.1 · **invariante de ledger**

```gherkin
Dado uma conta CREDIT_CARD com credit_limit 50000, credit_used 30000 e credit_reserved 15000
E portanto 5000 disponíveis (50000 − 30000 − 15000)
Quando o comprador tenta autorizar uma compra de 5001
Então a resposta é 422 com código INSUFFICIENT_FUNDS_OR_LIMIT
E a transação fica REJECTED
E credit_used, credit_reserved, a fatura e ledger_entries não mudam
Quando o comprador autoriza uma compra de 5000
Então a transação vai para AUTHORIZED e credit_reserved passa a 20000
```

### C2.2 Débito acima do saldo

`RF-04` `RF-05` · spec §1.3, §4.1 · **invariante de ledger**

```gherkin
Dado uma conta CHECKING com available_balance 2000
Quando o comprador paga 2500 no débito
Então a resposta é 422 com código INSUFFICIENT_FUNDS_OR_LIMIT e a transação fica REJECTED
E available_balance continua 2000 e nenhum lançamento é gravado
Quando o comprador paga exatamente 2000 no débito
Então a transação vai de INITIATED direto para CAPTURED
E um lançamento debita CHECKING 2000 e credita ACQUIRER_CLEARING 2000
E available_balance fica 0 (CHECKING nunca fica negativa)
```

### C2.3 Duas autorizações concorrentes disputando o mesmo limite

`RF-05` · spec §4.1 (ADR 007), §8.2 · **invariante de ledger**

```gherkin
Dado uma conta CREDIT_CARD com 5000 disponíveis
Quando duas autorizações de 3000 chegam ao mesmo tempo, com chaves de idempotência diferentes
Então cada uma trava balance_records com SELECT ... FOR UPDATE, ordenando por account_id ASC
E exatamente uma fica AUTHORIZED e a outra fica REJECTED com INSUFFICIENT_FUNDS_OR_LIMIT
E credit_used + credit_reserved ≤ credit_limit continua valendo
```

## UC3 — Ciclo completo de Pix

### C3.1 Pix casado no prazo

`RF-04` `RF-06` `RF-11` `RF-16` · spec §1.4, §2.2, §4.0, §4.3 · **invariante de ledger**

```gherkin
Dado uma cobrança Pix de 2500 criada em 2027-01-15 10:00 com expiracao 1800
E portanto expires_at = 2027-01-15 10:30, cobrança ACTIVE e transação INITIATED
Quando o SPI notifica às 10:12 um recebimento de 2500 com end_to_end_id E1 para o txid da cobrança
Então pix_receipts grava E1 como MATCHED
E a cobrança vai para PAID e a transação vai para CAPTURED
E um lançamento debita PIX_CLEARING 2500 e credita ACQUIRER_CLEARING 2500
E é criada uma parcela com bruto 2500, platform_fee_cents 24, líquido 2476 e data 2027-01-15 (D+0)
Quando o SPI reenvia a notificação com o mesmo end_to_end_id E1
Então a resposta é ACK e nada é gravado
```

### C3.2 Pix pago depois do vencimento

`RF-06` `RF-16` · spec §2.1, §2.2, §4.0, §4.3, §6.1 · **invariante de ledger**

```gherkin
Dado a cobrança de 2500 do C3.1 sem pagamento até 2027-01-15 10:30
Quando o job de expiração roda
Então a cobrança vai para EXPIRED e a transação vai de INITIATED para EXPIRED
Quando o simulador envia às 12:30 (2h após expires_at) um recebimento de 2500 com end_to_end_id E2
Então pix_receipts grava E2 como RETURNED com return_reason LATE
E o lançamento "Pix a devolver" debita PIX_CLEARING 2500 e credita PIX_SUSPENSE 2500
E o lançamento "Devolução Pix" debita PIX_SUSPENSE 2500 e credita PIX_CLEARING 2500
E os 2500 são devolvidos integralmente ao pagador
E a transação continua EXPIRED e nenhuma parcela é criada
```

### C3.3 Pix com valor divergente

`RF-06` `RF-16` · spec §2.2, §4.3 · **invariante de ledger**

```gherkin
Dado uma cobrança Pix ACTIVE de 2500 dentro do prazo
Quando chega um recebimento de 2400 com end_to_end_id E3
Então pix_receipts grava E3 como RETURNED com return_reason DIVERGENT_AMOUNT
E os 2400 são devolvidos integralmente (lançamentos "Pix a devolver" e "Devolução Pix" de 2400)
E a cobrança continua ACTIVE e a transação continua INITIATED
Quando chega, ainda no prazo, um recebimento de 2500 com end_to_end_id E4
Então E4 fica MATCHED, a cobrança vai para PAID e a transação para CAPTURED
```

### C3.4 Pix para cobrança desconhecida

`RF-06` `RF-16` · spec §3 (`ledger_entries`), §4.0, §4.3 (ADR 026) · **invariante de ledger**

```gherkin
Dado que não existe cobrança com txid "TXDESCONHECIDO"
Quando chega um recebimento de 1000 com end_to_end_id E5 e txid "TXDESCONHECIDO"
Então pix_receipts grava E5 como RETURNED com return_reason UNKNOWN_CHARGE e pix_charge_id NULL
E nenhuma transação é criada
E os lançamentos de devolução de 1000 usam pix_receipt_id de E5 e transaction_id NULL
E os 1000 são devolvidos integralmente ao pagador
```

## UC4 — Estorno total e parcial

### C4.1 Estorno parcial antes do repasse

`RF-07` `RF-11` `RF-16` `RF-17` `RF-18` · spec §2.1, §4.0, §4.5 (ADR 014, 028) · **invariante de ledger**

```gherkin
Dado a compra de crédito à vista do C1.1: CAPTURED em 2027-01-10, 10000 capturados
E a parcela PENDING com bruto 10000, platform_fee_cents 299, líquido 9701 para 2027-02-09
Quando o lojista estorna 4000 em 2027-01-15
Então a transação vai para PARTIALLY_REFUNDED com refunded_amount_cents 4000
E um lançamento debita ACQUIRER_CLEARING 4000 e credita CREDIT_CARD 4000 (credit_used cai para 6000)
E a fatura OPEN ganha um item REFUND_CREDIT de 4000
E a parcela passa a bruto 6000, platform_fee_cents 179 (floor(6000 × 299 / 10000)), líquido 5821
E o MDR devolvido ao lojista é 120 (299 − 179)
```

### C4.2 Estorno que completa o valor e estorno acima do capturado

`RF-02` `RF-07` `RF-11` `RF-16` · spec §2.1, §2.3, §4.0 · **invariante de ledger**

```gherkin
Dado a transação do C4.1: PARTIALLY_REFUNDED, capturado 10000, estornado 4000
Quando o lojista estorna mais 6000
Então a transação vai para REFUNDED (estado final) com refunded_amount_cents 10000
E um lançamento debita ACQUIRER_CLEARING 6000 e credita CREDIT_CARD 6000 (credit_used volta a 0)
E a fatura OPEN ganha um item REFUND_CREDIT de 6000
E a parcela vai para CLAWBACK
Quando alguém tenta estornar mais 1
Então o estorno é rejeitado, pois a soma dos estornos passaria de captured_amount_cents
E nenhum lançamento é gravado
```

### C4.3 Estorno parcial depois do repasse devolve o MDR proporcional

`RF-07` `RF-16` `RF-18` · spec §4.0 ("Estorno após repasse") (ADR 014, 028) · **invariante de ledger**

```gherkin
Dado uma compra no débito de 20000 capturada em 2027-01-12, sem split
E a parcela PAID_OUT em 2027-01-13 (D+1) com bruto 20000, platform_fee_cents 298, líquido 19702
E a conta MERCHANT com available_balance 19702
Quando o lojista estorna 5000 em 2027-01-14
Então F_r = floor(5000 × 149 / 10000) = 74
E um lançamento debita MERCHANT 4926, debita FEE_REVENUE 74 e credita CHECKING do comprador 5000
E a transação vai para PARTIALLY_REFUNDED com refunded_amount_cents 5000
E o available_balance da MERCHANT fica 14776
```

> Nota: a ADR 028 devolve o MDR com fórmulas diferentes antes e depois do repasse. Antes, o `platform_fee_cents` é recalculado sobre o que sobra; depois, usa-se `F_r = floor(R × mdr_bps / 10000)`. Com os valores do C4.3, recalcular daria taxa 223 sobre 15000 e o lojista ficaria com 14777, 1 centavo a mais. Pela mesma razão, dois estornos de 5000 sobre 10000 a 299 bps devolvem 149 + 149 = 298, não 299. Isso segue da spec; não é erro de conta.

### C4.4 Estorno bloqueado durante disputa

`RF-02` `RF-07` · spec §2.1

```gherkin
Dado uma transação de cartão DISPUTED
Quando o lojista tenta estornar qualquer valor
Então o estorno é rejeitado, pois estorno é proibido enquanto DISPUTED
E a transação, a agenda e ledger_entries não mudam
```

## UC5 — Contestação e chargeback (cartões)

### C5.1 Abertura de disputa e retenção cautelar

`RF-02` `RF-08` `RF-09` `RF-11` · spec §2.1, §2.3, §2.4, §4.4 (ADR 015, 022, 028)

```gherkin
Dado a compra de crédito do C1.1: CAPTURED, 10000, parcela PENDING com bruto 10000 para 2027-02-09
Quando o comprador abre disputa com reason_category FRAUD, network_reason_code "10.4" e um relato
Então disputes grava OPEN com disputed_amount_cents 10000, fee_cents 1500 e previous_transaction_status CAPTURED
E a transação vai para DISPUTED
E parcelas PENDING/SCHEDULED do lojista, desta e de outras transações, das mais antigas para as mais novas, passam a HELD até cobrir 11500 (10000 + 1500)
E se não houver o suficiente, retém o que houver
E nenhum lançamento é gravado em ledger_entries
Quando o comprador tenta abrir uma segunda disputa na mesma transação
Então a abertura é rejeitada (disputes.transaction_id é UNIQUE)
```

### C5.2 Disputa ganha pelo lojista

`RF-02` `RF-08` `RF-09` · spec §2.1, §2.3, §2.4, §4.4

```gherkin
Dado a disputa OPEN do C5.1
Quando o simulador resolve a disputa como WON
Então a disputa vai para WON
E a transação volta para CAPTURED (previous_transaction_status)
E as parcelas HELD voltam ao estado anterior (PENDING ou SCHEDULED)
E a taxa de 1500 não é cobrada e nenhum lançamento é gravado
```

### C5.3 Disputa perdida antes do repasse

`RF-02` `RF-09` `RF-14` `RF-16` `RF-17` · spec §2.3, §4.0, §4.4, §4.5 · **invariante de ledger**

```gherkin
Dado a disputa OPEN do C5.1, com a parcela de 10000 ainda não paga
E a conta MERCHANT com available_balance 0
Quando o simulador resolve a disputa como LOST
Então a disputa vai para LOST e a transação vai para CHARGED_BACK (estado final)
E a parcela desta transação vai para CLAWBACK
E um lançamento debita ACQUIRER_CLEARING 10000 e credita CREDIT_CARD 10000 (credit_used cai 10000)
E um lançamento debita MERCHANT 1500 e credita FEE_REVENUE 1500
E o available_balance da MERCHANT fica -1500
E a fatura OPEN ganha um item CHARGEBACK_CREDIT de 10000
E as parcelas de outras transações retidas por esta disputa voltam ao estado anterior e seguem o D+X normal
E o documento fiscal segue a regra do estorno total (CANCELLED dentro da janela, RETURN fora)
```

### C5.4 Disputa perdida depois do repasse: clawback e dívida amortizada

`RF-09` `RF-11` `RF-16` · spec §2.3, §4.0, §4.4 (ADR 022, 025) · **invariante de ledger**

```gherkin
Dado a transação A no débito de 20000, já PAID_OUT com líquido 19702
E a transação B no crédito de 5000 do mesmo lojista, parcela PENDING com bruto 5000, taxa 149, líquido 4851
E a conta MERCHANT com available_balance 19702
Quando o comprador abre disputa em A
Então são retidos até 21500 em parcelas pendentes do lojista: a parcela de B (5000) vai para HELD
Quando o simulador resolve a disputa de A como LOST
Então A vai para CHARGED_BACK
E um lançamento debita MERCHANT 20000 e credita CHECKING do comprador 20000
E um lançamento debita MERCHANT 1500 e credita FEE_REVENUE 1500
E o available_balance da MERCHANT fica -1798 (19702 − 20000 − 1500)
E a parcela de B volta para PENDING
Quando chega a data de repasse de B e a parcela vai a PAID_OUT
Então um lançamento debita ACQUIRER_CLEARING 5000, credita MERCHANT 4851 e credita FEE_REVENUE 149
E o available_balance da MERCHANT fica 3053 (dívida amortizada pelo repasse)
```

## UC6 — Split e repasse ao lojista

### C6.1 Split com centavos residuais e repasse D+1

`RF-10` `RF-11` `RF-16` `RF-18` · spec §1.4, §2.3, §4.0, §4.2 (ADR 017) · **invariante de ledger**

```gherkin
Dado uma compra no débito de 9999 capturada em 2027-01-12
E o split primário 3334 bps, secundário A 3333 bps, secundário B 3333 bps (Σ 10000)
Quando a captura é processada
Então as cotas preliminares são 3333, 3332 e 3332 (soma 9997)
E o resíduo 2 (0 ≤ 2 < 3) vai para o primário
E split_allocations grava primário 3335, A 3332, B 3332 (soma 9999)
E o MDR floor(9999 × 149 / 10000) = 148 é cobrado inteiro do primário
E as parcelas para 2027-01-13 (D+1) são: primário líquido 3187, A líquido 3332, B líquido 3332
Quando o lote de 2027-01-13 é pago
Então as parcelas vão de PENDING para SCHEDULED e depois para PAID_OUT
E o lançamento de repasse debita ACQUIRER_CLEARING 9999 e credita as três MERCHANT (3187, 3332, 3332) e FEE_REVENUE 148
```

### C6.2 Crédito parcelado em 3x com split

`RF-04` `RF-10` `RF-11` `RF-17` `RF-18` · spec §1.4, §4.2, §4.5 (ADR 018)

```gherkin
Dado uma compra de crédito de 10000 em 3x capturada em 2027-01-20
E o split primário 7000 bps e secundário 3000 bps
Quando a captura é processada
Então credit_used aumenta 10000 (o total)
E as parcelas valem 3334, 3333 e 3333 (o resto 1 vai para a parcela 1)
E a parcela 1 divide 3334 em primário 2334 e secundário 1000 (resíduo 1 no primário)
E as parcelas 2 e 3 dividem 3333 em primário 2334 e secundário 999 (resíduo 1 no primário)
E cada parcela paga MDR floor(P × 349 / 10000) = 116, só do primário (líquido 2218)
E as datas de repasse são 2027-02-19, 2027-03-21 e 2027-04-20 (D+30, D+60, D+90)
E a parcela k entra como item INSTALLMENT na fatura do ciclo da captura + k − 1
```

> Nota: o MDR aplicado por parcela soma 348 (3 × 116), não os 349 de `floor(10000 × 349 / 10000)`. Isso vem da regra "split e MDR aplicados a cada parcela" (spec §4.2).

### C6.3 Estorno rateado pelo split antes do repasse

`RF-07` `RF-10` `RF-11` `RF-16` · spec §4.0 (rateio), §4.2 (ADR 022, 028) · **invariante de ledger**

```gherkin
Dado a transação do C6.1 capturada e ainda não repassada (cotas 3335, 3332, 3332)
Quando o lojista estorna 3000 no mesmo dia
Então o valor é rateado com a regra do split: 1000, 999 e 999, resíduo 2 no primário, ficando 1002, 999 e 999
E as parcelas passam a bruto 2333 para os três recebedores
E o platform_fee_cents do primário é recalculado sobre o que sobra: floor(6999 × 149 / 10000) = 104
E o líquido do primário passa a 2229
E um lançamento debita ACQUIRER_CLEARING 3000 e credita CHECKING do comprador 3000
E a transação vai para PARTIALLY_REFUNDED
```

## UC7 — Ciclo fiscal desacoplado

### C7.1 Emissão assíncrona da nota de venda

`RF-12` · spec §2.6, §4.6, §5.3, §5.4 (ADR 008, 016)

```gherkin
Dado uma transação que acabou de ir para CAPTURED
Quando o OutboxPublisherJob publica o evento em aetherpay.payments.captured
Então o módulo fiscal cria um fiscal_document SALE do tipo NFC_E em PENDING_ISSUANCE
E o documento vai para PROCESSING ao ser enviado à SEFAZ simulada
E vai para ISSUED com access_key, sefaz_protocol e issued_at preenchidos
E a chamada HTTP à SEFAZ acontece fora de qualquer @Transactional
```

### C7.2 SEFAZ fora do ar não bloqueia o pagamento

`RF-12` `RF-13` · spec §4.6, §6.1, §8.4 · **invariante de ledger**

```gherkin
Dado o simulador /simulators/v1/sefaz/mock-outage configurado para responder HTTP 500 sempre
E uma transação CAPTURED com seu lançamento de captura e sua parcela PENDING
Quando o módulo fiscal tenta emitir a nota
Então ele refaz a tentativa com backoff exponencial, incrementando retry_count
E quando as tentativas se esgotam publica FiscalExhaustedEvent em aetherpay.fiscal.dead-letter
E a transação continua CAPTURED
E ledger_entries, balance_records e a parcela não mudam
E o repasse acontece na data D+X normal
```

### C7.3 Estorno total dentro e fora da janela de cancelamento

`RF-14` · spec §2.6, §4.6 (ADR 016)

```gherkin
Dado uma NFC-e de venda ISSUED com issued_at 2027-01-10 10:00 (janela de 30 min)
Quando a transação recebe estorno total às 10:20
Então o documento vai para CANCELLED
Dado outra NFC-e ISSUED às 10:00
Quando a transação recebe estorno total às 10:45, fora da janela
Então é criado um documento RETURN com parent_document_id apontando para a venda
E a venda vai para AMENDED
E um chargeback perdido segue a mesma regra do estorno total
```

### C7.4 Estorno parcial sempre gera nota de devolução

`RF-14` · spec §2.6, §4.6 (ADR 016)

```gherkin
Dado uma NFC-e de venda de 10000 ISSUED às 10:00
Quando a transação recebe estorno parcial de 4000 às 10:05, dentro da janela
Então é criado um documento RETURN de 4000 com parent_document_id da venda
E a venda vai para AMENDED, sem CANCELLED
Dado uma venda cujo documento ainda está em PROCESSING
Quando chega um estorno
Então o estorno financeiro é registrado na hora
E o evento fiscal do estorno espera até o documento de venda ficar ISSUED, e só então gera RETURN ou CANCELLED
```

## Apêndice: verificação dos números

Todos os valores acima saem deste script (Python 3, só biblioteca padrão). Rode `python3` com ele; a saída esperada é `ok`.

```python
from datetime import date, datetime, timedelta as td
mdr = lambda v, bps: v * bps // 10000                      # floor, §4.2
def split(v, bps):                                          # bps[0] = primário, §4.2
    c = [v * b // 10000 for b in bps]; r = v - sum(c); c[0] += r
    assert sum(c) == v and 0 <= r < len(bps); return c, r
def parcelas(v, n): p = v // n; return [p + v - n * p] + [p] * (n - 1)

# UC1
assert mdr(10000, 299) == 299 and 10000 - 299 == 9701
assert date(2027, 1, 10) + td(30) == date(2027, 2, 9)
assert 9990 - 10000 == -10
assert datetime(2027, 1, 5, 10) + td(days=7) == datetime(2027, 1, 12, 10)
# UC2
assert 50000 - 30000 - 15000 == 5000
# UC3
assert datetime(2027, 1, 15, 10) + td(seconds=1800) == datetime(2027, 1, 15, 10, 30)
assert mdr(2500, 99) == 24 and 2500 - 24 == 2476
# UC4
assert mdr(6000, 299) == 179 and 6000 - 179 == 5821 and 299 - 179 == 120
assert mdr(20000, 149) == 298 and 20000 - 298 == 19702
assert mdr(5000, 149) == 74 and 5000 - 74 == 4926 and 19702 - 4926 == 14776
assert mdr(15000, 149) == 223                               # 15000 − 223 = 14777: 1 centavo de diferença
# UC5
assert 10000 + 1500 == 11500 and 20000 + 1500 == 21500
assert mdr(5000, 299) == 149 and 5000 - 149 == 4851
assert 19702 - 20000 - 1500 == -1798 and -1798 + 4851 == 3053
# UC6
c, r = split(9999, [3334, 3333, 3333]); assert c == [3335, 3332, 3332] and r == 2
assert mdr(9999, 149) == 148 and 3335 - 148 == 3187
assert parcelas(10000, 3) == [3334, 3333, 3333]
assert split(3334, [7000, 3000]) == ([2334, 1000], 1)
assert split(3333, [7000, 3000]) == ([2334, 999], 1)
assert mdr(3334, 349) == 116 and mdr(3333, 349) == 116 and 2334 - 116 == 2218
assert 3 * 116 == 348 and mdr(10000, 349) == 349           # MDR por parcela soma 348
assert [date(2027, 1, 20) + td(30 * k) for k in (1, 2, 3)] == [date(2027, 2, 19), date(2027, 3, 21), date(2027, 4, 20)]
rs, r = split(3000, [3334, 3333, 3333]); assert rs == [1002, 999, 999] and r == 2
assert [a - b for a, b in zip(c, rs)] == [2333, 2333, 2333]
assert mdr(6999, 149) == 104 and 2333 - 104 == 2229
assert date(2027, 1, 12) + td(1) == date(2027, 1, 13)
print("ok")
```
