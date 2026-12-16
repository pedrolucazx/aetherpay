# **PRD: AetherPay — Motor Financeiro e Fiscal Backend**

**Versão:** 1.1 (alinhada à spec 1.1; conflitos C1–C12 resolvidos em 2026-12-15)  
**Data:** 2026-12-15  
**Autor:** Pedro Lucas Silva Mesquita  
**Stack:** Java / Spring Boot, MySQL (InnoDB), MyBatis, Redis, Kafka, Docker  
**Prazo Alvo:** 28/02/2027 (2h a 4h/dia; pausas em 24/12, 25/12, 31/12 e 01/01)

# **1\. Resumo Executivo**

O AetherPay é um motor backend de pagamentos, contas/faturas em tempo real, disputas (*chargebacks*), divisão de valores (*split*), repasses a lojistas e controle fiscal desacoplado, projetado como laboratório profundo de engenharia de produto e arquitetura financeira (sem fins comerciais e sem interface gráfica). O sistema reproduz os comportamentos reais de arranjos e instituições financeiras — incluindo o reflexo imediato de compras na fatura/extrato antes da liquidação definitiva, recusas por limite insuficiente, estornos totais/parciais, disputas acaloradas de clientes e resiliência a falhas de adquirentes e órgãos fiscais (SEFAZ).

# **2\. Declaração do Problema e Objetivos**

## **Problema**

Implementações simplificadas de pagamento tratam transações como atualizações mutáveis de estado ("aprovou, somou; estornou, subtraiu"), ocultando os desafios reais de sistemas financeiros: separação entre autorização instantânea e liquidação posterior, contestações de compras indevidas, bloqueio cautelar e reversão de valores já previstos ou repassados a lojistas, divisão exata de centavos no split e falhas externas que não podem travar o fluxo de venda.

## **Objetivos**

* Simular o ciclo de vida completo de transações em **Pix**, **cartão de crédito** e **cartão de débito**, incluindo recusas explícitas (ex.: limite/saldo insuficiente) e cenários reais de disputa.  
* Garantir integridade contábil e transacional com **ledger imutável (partidas dobradas)**, **idempotência estrita** e controle de concorrência no MySQL InnoDB \+ MyBatis.  
* Desacoplar a liquidação financeira e a emissão/cancelamento/devolução fiscal por meio de eventos assíncronos (**Kafka \+ Transactional Outbox**).  
* Concluir a implementação de forma gradual e sustentável em 4 ondas até **28/02/2027**.

# **3\. Métricas de Sucesso (Validação Técnica e de Domínio)**

| Métrica | Critério de Aceite | Mecanismo de Validação |
| :---- | :---- | :---- |
| **Cobertura de Cenários** | 100% dos fluxos operacionais (Pix, crédito, débito, limites, estornos, disputas, split, repasse e ciclo fiscal). | Suíte de testes automatizados e simuladores de webhook/adquirente. |
| **Integridade sob Estresse** | 0 duplicidades de lançamentos, 0 saldos negativos indevidos e 0 transições inválidas de estado. | Testes de carga concorrentes, injeção de atrasos e simulação de concorrência via Redis/MySQL locks. |
| **Cadência Sustentável** | Entrega incremental das 4 ondas até 28/02/2027. | Cumprimento do plano de execução semanal no ritmo estipulado de 2h–4h/dia. |

# **4\. Atores do Sistema e Casos de Uso**

A operação ocorre inteiramente via APIs REST, mensageria e simuladores externos (sem frontend e sem hardware físico/POS):

* **Pagador / Comprador:** Executa compras (Pix, crédito, débito), acompanha fatura/saldo com reflexo imediato, recebe recusas explícitas de limite/saldo e abre contestações/disputas (ex.: alegação de compra não reconhecida feita por terceiro/filho).  
* **Lojista / Recebedor:** Recebe pagamentos, participa de regras de *split*, acompanha agenda de recebíveis/repasses (pendente, disponível, retido, repassado) e absorve bloqueios cautelares ou reversões em caso de estorno/chargeback.  
* **Simuladores Externos (Banco / Adquirente / Arranjo Pix / Emissor Fiscal-SEFAZ):** Simulam autorizações, recusas, liquidações tardias, expiração ou divergência de valor no Pix, notificações de *chargeback* e respostas fiscais (autorização, rejeição, indisponibilidade, cancelamento/devolução).  
* **Operador / Engenheiro:** Aciona cenários de teste, injeta falhas/latência/duplicidade e audita o estado do ledger, faturas e documentos fiscais.

## **Casos de Uso Principais**

1. **Compra com Reflexo Imediato e Liquidação Assíncrona:** Compra aprovada no crédito ou débito aparece imediatamente na visão de fatura/consumo como reservada/autorizada; posteriormente, o evento de liquidação promove o estado e concilia eventuais diferenças sem apagar o histórico.  
2. **Recusa por Limite ou Saldo Insuficiente:** Tentativa acima do limite/saldo retorna erro de negócio estruturado sem comprometer saldos.  
3. **Ciclo Completo de Pix:** Criação de cobrança com validade, liquidação instantânea, expiração e tratamento explícito para pagamentos tardios ou com valor divergente.  
4. **Estorno Total e Parcial:** Reversão controlada até o limite capturado, atualizando proporcionalmente fatura/saldo do pagador, partes do *split* e agenda de repasse do lojista via lançamentos compensatórios.  
5. **Contestação / Chargeback e Disputa (cartões):** Abertura de disputa pelo pagador com registro de motivo/relato, retenção cautelar no saldo/recebíveis do lojista, resolução da disputa e aplicação dos efeitos financeiros e fiscais decorrentes.  
6. **Split e Repasse ao Lojista:** Divisão determinística de valores e taxas entre recebedores com regra explícita para centavos residuais, agenda de liberação e compensação caso ocorra estorno/disputa após o repasse.  
7. **Ciclo Fiscal Desacoplado:** Disparo assíncrono de emissão fiscal após pagamento, retentativas com backoff em caso de indisponibilidade da SEFAZ/emissor sem travar a compra, e emissão de cancelamento ou nota de devolução quando houver estorno.

# **5\. Requisitos Funcionais**

| Identificador | Requisito | Detalhamento da Regra |
| :---- | :---- | :---- |
| **RF-01** | Visão Imediata | Toda transação autorizada deve refletir imediatamente na fatura/extrato do pagador antes da liquidação definitiva. |
| **RF-02** | Máquina de Estados Estrita | Controlar os estados definidos na spec §2.1 (`INITIATED`, `AUTHORIZED`, `CAPTURED`, `PARTIALLY_REFUNDED`, `REFUNDED`, `VOIDED`, `EXPIRED`, `REJECTED`, `DISPUTED`, `CHARGED_BACK`), impedindo transições ilícitas. O resultado da disputa (`WON`/`LOST`) fica na entidade Dispute. |
| **RF-03** | Conciliação de Liquidação | Conciliar o evento de liquidação da bandeira com a captura; diferença de valor gera lançamento `SETTLEMENT_ADJUSTMENT` auditável, absorvido pela plataforma (spec §4.1.1). |
| **RF-04** | Meios de Pagamento | Pix (pagador externo, cobrança com expiração), cartão de crédito em 2 passos (autorização → captura), à vista ou parcelado 2–12x **sem juros**, e cartão de débito com captura imediata (spec §1.3). |
| **RF-05** | Validação de Limite/Saldo | Verificar disponibilidade sob isolamento transacional estrito e recusar transações incompatíveis com código/mensagem de domínio explícita. |
| **RF-06** | Exceções de Pix | Tratar expiração de cobrança, pagamento fora da janela de validade e pagamentos com valor divergente de maneira determinística e auditável. |
| **RF-07** | Estorno Total e Parcial | Permitir múltiplos estornos parciais, validando que o somatório estornado jamais exceda o valor total capturado. |
| **RF-08** | Gestão de Contestações | Registrar abertura de disputa (**só cartões**; Pix usa apenas estorno), anexação de evidências, retenção cautelar e resolução `WON`/`LOST` (spec §4.4). |
| **RF-09** | Impacto Financeiro em Disputas | Efetuar retenção cautelar de recebíveis futuros ou criar saldo devedor/lançamento de compensação (*clawback*) se a disputa ocorrer após a liquidação do repasse. |
| **RF-10** | Split Determinístico | Particionar montantes em basis points; centavos residuais e o MDR ficam com o recebedor primário (spec §4.2). |
| **RF-11** | Agenda de Repasses | Controlar o ciclo de liquidação do recebedor (`PENDING`, `SCHEDULED`, `HELD`, `PAID_OUT`, `CLAWBACK`), mantendo alinhamento com estornos e retenções. |
| **RF-12** | Emissão Fiscal Assíncrona | Desacoplar a geração de nota fiscal da confirmação do pagamento, processando documentos via mensageria/Transactional Outbox. |
| **RF-13** | Resiliência Fiscal | Preservar a validade da transação financeira em caso de timeout ou indisponibilidade da SEFAZ/emissor, agendando reprocessamento com backoff. |
| **RF-14** | Simetria Fiscal no Estorno | Cancelar a nota dentro da janela (NFC-e 30 min, NF-e 24h) em estorno total ou chargeback perdido; fora da janela, ou em estorno parcial, emitir nota de devolução (spec §4.6). |
| **RF-15** | Simuladores de Caos | Expor endpoints de teste para simulação determinística de recusas, atrasos de webhook, eventos fora de ordem, contestações forçadas e falhas do fisco. |
| **RF-16** | Ledger Imutável | Registrar qualquer mutação patrimonial em estrutura de partidas dobradas estritamente cumulativa (*append-only*), vinculada a referências externas de auditoria. |
| **RF-17** | Fatura do Cartão | Ciclo mensal com dia de fechamento e vencimento; fatura fechada é imutável; ajustes posteriores entram na fatura aberta. Sem pagamento de fatura, juros ou rotativo (spec §4.5). |
| **RF-18** | MDR e Prazos | Taxa por meio de pagamento e repasse D+X conforme tabela da spec §1.4; taxa de chargeback de R$ 15,00 cobrada só quando o lojista perde. |

# **6\. Requisitos Não-Funcionais**

* **Idempotência:** Todas as mutações de API e consumidores de eventos devem exigir chave de idempotência única, impedindo efeitos duplicados.  
* **Concorrência e Isolamento:** Garantir consistência sob acesso concorrente no MySQL (InnoDB) com transações ACID, controle de locks e queries explícitas via MyBatis.  
* **Resiliência Assíncrona:** Uso de Kafka \+ Transactional Outbox \+ Dead Letter Queue (DLQ) e Redis para locks distribuídos/rate limit/cache de idempotência.  
* **Portabilidade:** Execução via Docker/containers localmente, com configuração externalizada (12-Factor) para futura hospedagem em Oracle Free Tier, AWS, Render \+ Supabase ou Cloudflare.

# **7\. Cronograma Incremental (Até 28/02/2027)**

> Datas e entregáveis oficiais de cada onda: spec §7 (v1.1). Em caso de divergência, a spec prevalece.

```
[Onda 1: Fundação & Autorização] ──> [Onda 2: Estornos & Disputas] ──> [Onda 3: Split, Repasses & Fiscal] ──> [Onda 4: Caos & Auditoria]
(Setup Docker, Ledger, Pix/Cartões)   (Disputas, Retenções, Idempotência)  (Divisão de Centavos, SEFAZ Outbox)   (Carga, Concorrência, Docs)
```

## **Onda 1 — Fundação & Autorização Imediata**

* Configuração do ambiente via Docker Compose (Java/Spring Boot, MySQL InnoDB, Redis, Kafka).  
* Modelagem e implementação do ledger contábil baseado em partidas dobradas (*append-only*).  
* Implementação da visão de fatura imediata versus liquidação assíncrona.  
* Mecanismos de autorização, bloqueio de limites e validação de saldos.  
* Fluxos base de Pix (com expiração), cartão de crédito e débito.

## **Onda 2 — Estornos, Chargebacks & Idempotência**

* Implementação da máquina de estados para estorno total e estornos parciais cumulativos.  
* Gestão completa de disputas (*chargebacks*), motivos de contestação e bloqueio cautelar de saldo.  
* Implementação do padrão de Idempotência em camada de transporte e domínio via Redis e MySQL.  
* Consumidores assíncronos resilientes com proteção contra webhooks repetidos ou fora de ordem cronológica.

## **Onda 3 — Split, Repasses & Ciclo Fiscal Desacoplado**

* Algoritmo de divisão de pagamentos (*split engine*) com política determinística para centavos residuais.  
* Agenda financeira e ciclo de repasses ao recebedor (`PENDING`, `SCHEDULED`, `HELD`, `PAID_OUT`, `CLAWBACK`).  
* Compensação contábil para cenários onde a contestação ou estorno incide após a execução do repasse.  
* Padrão Transactional Outbox integrado ao Kafka para processamento fiscal assíncrono desacoplado da SEFAZ.  
* Rotinas de cancelamento ou emissão de nota fiscal de devolução para estornos.

## **Onda 4 — Caos, Estresse & Consolidação**

* Implementação dos simuladores de falhas em cascata, latência artificial e indisponibilidade externa.  
* Execução de testes de carga e estresse concorrente para validação de integridade do ledger contábil.  
* Verificação contínua de invariantes financeiros (auditoria de saldos vs. lançamentos).  
* Fechamento da documentação técnica, benchmarks e preparação de evidências de portfólio até 28/02/2027.

# **8\. Modelo Estrutural de Entidades e Relações (ER)**

O modelo de dados oficial é o DDL da spec §3 (v1.1), que substitui a tabela de entidades da v1.0 deste PRD. Entidades: `Account` (CHECKING, CREDIT_CARD, MERCHANT, SYSTEM), `BalanceRecord`, `Transaction`, `LedgerEntry` (uma linha por perna, agrupada por `posting_id`), `PixCharge`, `PixReceipt`, `SplitAllocation`, `SettlementSchedule`, `Dispute`, `DisputeEvidence`, `CardStatement`, `CardStatementItem`, `FiscalDocument`, `IdempotencyRecord`, `OutboxEvent`.
