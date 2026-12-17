# Escopo do AetherPay

O que o projeto é, o que entra, o que fica de fora e por quê. Decidido em 2026-12-17 (ADR 031). Regra de domínio detalhada continua na [spec](requirements/03-spec.md); este documento responde "isso está no projeto?".

## O que é

Um **arranjo de pagamento simulado** em que o AetherPay faz quatro papéis ao mesmo tempo:

| Papel | Exemplo real | O que faz no AetherPay |
|---|---|---|
| **Emissor** | Nubank | conta corrente e cartão de crédito do comprador, limite, fatura |
| **Credenciadora (adquirente)** | Stone, Cielo | aceita cartão no lojista, MDR, agenda de repasse, chargeback |
| **PSP Pix** | Woovi, AbacatePay | cobrança Pix do lojista, recebimento, split |
| **Emissão fiscal em nome do lojista** | Mercado Pago Point | NFC-e/NF-e da venda, cancelamento e devolução no estorno |

O arranjo é **aberto, com bandeira simulada**. Quando comprador e lojista são do AetherPay, a transação é *on-us* (o mesmo grupo emite e credencia, como Itaú + Rede). A Onda 5 abre para fora: cartão de outro banco no lojista AetherPay e cartão AetherPay em loja de outra adquirente.

A nota fiscal é do lojista: CNPJ, inscrição estadual e certificado são dele. O AetherPay só emite em nome dele, como as maquininhas fazem. Certificado e SEFAZ são simulados.

## Para que serve

É laboratório de estudo, não produto. O objetivo é **tomar e defender decisões de arquitetura em entrevista de backend para fintech**, com cada decisão provada em código, teste e ADR.

A stack saiu de uma contagem de vagas em dez/2026: Brasil (n=107) e China (LinkedIn n=52, 智联招聘 n=29). Java aparece em 55% das vagas brasileiras contra 30% de Node, e mensageria em 59%. Na China, MySQL ganha de Postgres (15 x 6), MyBatis de JPA (11 x 4) e Kafka de RocketMQ (16 x 5). Isso deu Java 21 + Spring Boot, MySQL InnoDB, MyBatis, Redis e Kafka (ADR 001, 006–009).

Entrevista de fintech cobra mais correção do que escala: idempotência, ledger imutável, estado incerto depois de timeout, reconciliação e entrega de evento. A tabela abaixo liga cada parte do escopo a uma dessas perguntas.

## O que entra

| # | Parte | Pergunta de entrevista que ela me deixa responder | Onda |
|---|---|---|---|
| 1 | Contas, plano de contas, ledger de partidas dobradas com `posting_key` | Como você garante que dinheiro não some nem duplica? | 1 |
| 2 | Débito on-us com lock ordenado | Dois pagamentos ao mesmo tempo na mesma conta: o que acontece? | 1 |
| 3 | Crédito: autorizar, capturar, cancelar; fatura aberta com visão imediata | Por que autorização não é lançamento contábil? | 1 |
| 4 | Pix recebido: cobrança, expiração, recebimento idempotente por `end_to_end_id` | O webhook chegou duas vezes. E agora? | 1 |
| 5 | Idempotência HTTP (Redis + MySQL) | O cliente reenviou depois do timeout. Você cobrou duas vezes? | 2 |
| 6 | Autenticação dos clientes da API (Keycloak, client credentials) e isolamento entre lojistas | Quem chama sua API e como um lojista não vê os dados de outro? | 2 |
| 7 | Estorno parcial e total, disputa, chargeback, retenção e clawback | O lojista já recebeu e o cliente contestou. De onde sai o dinheiro? | 2 |
| 8 | Fechamento da fatura e **pagamento da fatura** (total ou parcial, sem juros) | Como a fatura fechada fica imutável se chega estorno depois? | 2 |
| 9 | Pix atrasado, divergente e desconhecido, com devolução | Pagaram a cobrança vencida. Você aceita? | 2 |
| 10 | Conciliação da liquidação da bandeira | Seu ledger diz X e a bandeira diz Y. Quem está certo? | 2 |
| 11 | Split com centavo residual, MDR, agenda D+X, parcelado sem juros | R$ 10,00 dividido em 3: para onde vai o centavo? | 3 |
| 12 | Transactional Outbox + emissão fiscal assíncrona em nome do lojista | A SEFAZ caiu. A venda trava? | 3 |
| 13 | Webhook para o lojista (assinatura HMAC, retry com backoff, DLQ) | Como entregar evento com garantia para um sistema que não é seu? | 3 |
| 13b | Portal de documentação da API no GitHub Pages (OpenAPI + guias de auth, idempotência e webhook) | Como o lojista sabe que o webhook veio de você e não de um atacante? | 3 |
| 14 | Simuladores de caos, carga concorrente, auditoria de invariantes | Como você prova que o saldo bate até o último centavo sob carga? | 4 |
| 15 | Cartão de outro banco aceito no lojista AetherPay (off-us, adquirente) | O emissor externo não respondeu. Você aprova ou nega? | 5 |
| 16 | Cartão AetherPay usado em loja de fora (off-us, emissor) | A bandeira pede autorização: como responder rápido sem estourar o limite? | 5 |
| 17 | Pix enviado da conta do comprador | O SPI não respondeu. O dinheiro saiu ou não? | 5 |

## O que fica de fora

| Fora | Por quê |
|---|---|
| Juros, rotativo, IOF, parcelado com juros | É regra financeira e tributária, não problema novo de engenharia. O ciclo do cartão fecha com pagamento sem juros. |
| MED do Pix | O estorno do Pix já cobre o caso de devolver dinheiro (ADR 024). |
| Múltiplas moedas | Câmbio e IOF não acrescentam nada ao ledger. |
| Captura parcial | O estorno parcial já exercita valor parcial. |
| Contrato de MDR por lojista | Tabela fixa basta para o split (ADR 014). |
| Saque do lojista para banco externo | É o mesmo mecanismo do Pix enviado (item 17). |
| NFS-e da taxa cobrada do lojista | Seria outro documento e outro imposto, sem caso de engenharia novo. |
| Certificado digital real e SEFAZ real | Simulados; o que interessa é a falha e o retry, não o XML assinado. |
| Frontend e portal do lojista | O backend expõe as consultas; tela não entra. |
| POS e maquininha | Hardware fora do foco. |
| Microsserviços | Monólito modular (ADR 029). Extrair um serviço, como o webhook, só depois do núcleo e com ADR. |
| Ser instituição autorizada pelo BCB | Nada aqui é produto. |

## Prazo

Ondas 1 a 4 até 28/02/2027, nas férias da faculdade. A Onda 5 (itens 15 a 17) vai de março a abril e é extensão, não atraso. Datas de cada onda: spec §7.

## Como é construído

O código é escrito por agentes de IA no fluxo do spec-kit (spec, plano, tarefas, TDD e review independente). As decisões são minhas. Regra: antes de aprovar um PR, eu explico o diff e o ADR com as minhas palavras.
