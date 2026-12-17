# PRD — AetherPay (índice)

Os requisitos ficam em `docs/requirements/`. A origem é a exportação do Drive feita em 2026-12-15; desde a v1.1 **o repo é a fonte canônica**. O Drive guarda a v1.1 com um aviso no topo e o doc "04 - Escopo", cópia do `ESCOPO.md`.

| Arquivo | Versão | Uso |
|---|---|---|
| [`requirements/03-spec.md`](requirements/03-spec.md) | 1.2 | Especificação pronta para construção. **Prevalece** em regra de domínio |
| [`requirements/02-prd.md`](requirements/02-prd.md) | 1.2 | Objetivos, atores, casos de uso, RF-01..RF-23, RNFs |
| [`requirements/01-brainstorm.md`](requirements/01-brainstorm.md) | 1.0 | Alternativas e decisão consolidada (histórico, não atualizado) |

Origem: https://drive.google.com/drive/folders/1s8K-fZegAzC3BLzK_AZXUA117hHf6hK9

## Resumo

Motor backend sem frontend que cobre:
- **Meios de pagamento:**
  - crédito em 2 passos, à vista ou parcelado sem juros;
  - débito com captura imediata;
  - Pix com pagador externo.
- **Contabilidade:**
  - ledger imutável de partidas dobradas, com `posting_key` idempotente;
  - fatura mensal do cartão.
- **Pós-venda:** estornos, e disputas com retenção, clawback e taxa de R$ 15.
- **Repasse ao lojista:**
  - split em basis points, com o resíduo indo para o recebedor primário;
  - MDR e prazo D+X por meio de pagamento.
- **Fiscal:** ciclo assíncrono (Kafka + Outbox) com janela de cancelamento.
- **Testes:** simuladores de caos.

Prazo: 28/02/2027, em 4 ondas.

## Status da etapa de produto

Etapa de produto **fechada em 2026-12-15**. Os 12 conflitos da v1.0 foram resolvidos:

| # | Tema | Resolução | ADR |
|---|---|---|---|
| C1 | Estados da transação | Enum único da spec §2.1, que agora tem `PARTIALLY_REFUNDED` e `EXPIRED`. Quando o lojista ganha a disputa, a transação volta ao estado anterior. Os estados do Pix ficam em PixCharge/PixReceipt | 010, 011, 015 |
| C2 | Modelo do ledger | Uma linha por perna, agrupada por `posting_id` | 012 |
| C3 | Idempotência no ledger | `posting_key UNIQUE` = `<event_id>:<perna>` | 012 |
| C4 | Tabelas ausentes | Novas tabelas: `pix_charges`, `pix_receipts`, `split_allocations`, `disputes`, `dispute_evidences`, `card_statements`, `card_statement_items` | 011–017 |
| C5 | Parcelado | Sem juros, 2–12x, entra na Onda 3 | 018 |
| C6 | Capacidade | Crédito usa o limite; débito usa o saldo; Pix não é verificado (pagador externo) | 011 |
| C7 | Unidade do split | Basis points; resíduo e MDR ficam com o recebedor primário | 017 |
| C8 | Taxa de disputa | R$ 15,00, retida na abertura e cobrada só se o lojista perder | 015 |
| C9 | Janela fiscal | NFC-e 30 min, NF-e 24h; estorno parcial sempre gera nota de devolução | 016 |
| C10 | Datas das ondas | Valem as da spec §7 | 019 |
| C11 | Pacote raiz | `dev.pedrolucazx.aetherpay` | 021 |
| C12 | Auditoria | Sempre `200`, com `divergent` e `diffs` | 020 |

Lacunas fechadas no grilling:

| Tema | Resolução | ADR |
|---|---|---|
| Fatura do cartão | Ciclo mensal simples; autorização pendente vai para a fatura seguinte | 013, 027 |
| MDR e D+X | Tabela fixa por meio de pagamento | 014 |
| Estorno/chargeback com split | Rateio por `share_bps`; taxa no primário | 022 |
| RF-03 sem mecanismo | Evento de liquidação da bandeira + `SETTLEMENT_ADJUSTMENT` | 023 |
| Disputa no Pix | Só cartões | 024 |
| Dívida do lojista | Repasse amortiza; `HELD` só para disputa | 025 |
| Pix desconhecido sem transação | `pix_receipt_id` no ledger + `CHECK` | 026 |

## Rastreabilidade (RF → spec v1.2)

A spec de cada feature (`specs/00X`) cita estes RFs e as seções correspondentes.

| RF | Requisito | Seções da spec |
|---|---|---|
| RF-01 | Visão imediata | §1.3, §4.5 |
| RF-02 | Máquina de estados | §2.1 |
| RF-03 | Conciliação da liquidação | §4.1.1 |
| RF-04 | Meios de pagamento | §1.3, §4.2 (parcelado), §4.3 |
| RF-05 | Validação de limite/saldo | §4.1 |
| RF-06 | Exceções de Pix | §2.2, §4.3 |
| RF-07 | Estorno total e parcial | §2.1, §4.0 |
| RF-08 | Gestão de contestações | §2.4, §3 (`disputes`, `dispute_evidences`), §4.4 |
| RF-09 | Impacto financeiro em disputas | §4.0, §4.4 |
| RF-10 | Split determinístico | §4.2 |
| RF-11 | Agenda de repasses | §1.4, §2.3 |
| RF-12 | Emissão fiscal assíncrona | §4.6, §5.3, §5.4 |
| RF-13 | Resiliência fiscal | §4.6, §8.4 |
| RF-14 | Simetria fiscal no estorno | §2.6, §4.6 |
| RF-15 | Simuladores de caos | §6 |
| RF-16 | Ledger imutável | §4.0, §3 (`ledger_entries`) |
| RF-17 | Fatura do cartão | §2.5, §4.5 |
| RF-18 | MDR e prazos | §1.4 |
| RF-19 | Pagamento de fatura | §4.5, §7 (Onda 2); detalhes na ADR da feature |
| RF-20 | Clientes da API | §1.2, §7 (Onda 2) |
| RF-21 | Webhook ao lojista | §7 (Onda 3) |
| RF-22 | Documentação da API | §7 (Onda 3) |
| RF-23 | Arranjo aberto e Pix enviado | §1.1, §7 (Onda 5) |

| Caso de uso (PRD §4) | Seções |
|---|---|
| 1. Compra com reflexo imediato e liquidação | §1.3, §4.1.1, §4.5 |
| 2. Recusa por limite/saldo | §4.1 |
| 3. Ciclo completo de Pix | §2.2, §4.3 |
| 4. Estorno total e parcial | §2.1, §4.0 |
| 5. Contestação/chargeback (cartões) | §2.4, §4.4 |
| 6. Split e repasse | §1.4, §2.3, §4.2 |
| 7. Ciclo fiscal desacoplado | §2.6, §4.6 |

## Fora de escopo

Spec §9 (v1.2). A lista completa, com o motivo de cada item, está em [`ESCOPO.md`](ESCOPO.md):
- juros, rotativo e IOF; parcelado com juros;
- saque do lojista para banco externo;
- MED do Pix;
- captura parcial;
- MDR por lojista;
- NFS-e da taxa; certificado e SEFAZ reais;
- múltiplas moedas;
- frontend, portal do lojista e POS;
- microsserviços (salvo ADR).

## Ainda em aberto (não bloqueia o produto)

- Endpoints de negócio (autorizar, capturar, estornar, disputar, criar cobrança Pix): cada um é definido na spec da feature (`specs/00X`), seguindo `docs/API.md`.
- Formato do corpo de erro (Problem Details?). Decidir na primeira feature que retornar erro.
