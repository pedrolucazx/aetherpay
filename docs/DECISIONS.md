# Decisões de arquitetura (ADR)

Formato: contexto → decisão → alternativas → consequências. Decisão nova = entrada numerada nova; decisão revogada muda de status, não é apagada. Decisões tiradas dos requisitos citam a seção de origem.

## ADR 001 — Java 21 + Spring Boot 4.2 (Web MVC)

- **Data:** 2026-12-11 · **Status:** aceita (revisada em 2026-12-15)
- **Contexto:** spec §1 pede "Spring Boot 3.3+"; o repo foi criado com 4.2.0, que atende ao piso.
- **Decisão:** manter Java 21 e Spring Boot 4.2.0, stack servlet.
- **Alternativas:** voltar para 3.5.x (máxima compatibilidade de starters).
- **Consequências:** `mybatis-spring-boot-starter` 4.1.x declara suporte a Boot 4.1. Validar com 4.2 ao adicionar a dependência; se quebrar, decidir entre fixar o Boot em 4.1 ou esperar o starter.

## ADR 002 — Camadas `application` / `infrastructure`

- **Data:** 2026-12-11 · **Status:** substituída pela ADR 004
- **Contexto:** estrutura inicial, criada antes dos requisitos.
- **Decisão original:** pacote por camada.

## ADR 003 — Documentação de API via SpringDoc

- **Data:** 2026-12-11 · **Status:** aceita
- **Decisão:** OpenAPI gerado por anotação (SpringDoc 3.2.1). `docs/API.md` guarda só as regras transversais.
- **Consequências:** o contrato nunca fica desatualizado; fazer design contract-first fica mais difícil.

## ADR 004 — Monólito modular por domínio

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** brainstorm (decisão A+B+C), spec §5.1
- **Decisão:** um deployable com módulos `accounting`, `payment`, `settlement`, `fiscal`, `infrastructure`, `simulator`, cada um com `domain/repository/service`.
- **Alternativas:** microsserviços (descartados: 1 dev, overhead de rede); camadas globais (ADR 002).
- **Consequências:** o código atual (`application/`, `infrastructure/web`) migra na Onda 1. Pacote raiz em aberto (`PRD.md` C11).

## ADR 005 — Dinheiro em `long` centavos

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** spec §1.1
- **Decisão:** `long` no Java e `BIGINT` no MySQL, sempre em centavos.
- **Alternativas:** `BigDecimal`/`DECIMAL`.
- **Consequências:** aritmética exata e barata. Divisões passam pelo algoritmo de split. Moeda única (BRL).

## ADR 006 — MyBatis com SQL explícito, sem JPA

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** brainstorm Alt. A, spec §5.2
- **Decisão:** MyBatis 3.5+ com mappers XML ou anotação. Sem Hibernate/JPA.
- **Alternativas:** Spring Data JPA, jOOQ.
- **Consequências:** controle total de locks e queries, sem N+1 implícito. Mais SQL escrito à mão e mais testes de integração.

## ADR 007 — MySQL 8 InnoDB, locks ordenados

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** spec §3, §4.1
- **Decisão:** InnoDB, `utf8mb4_bin`, `SELECT ... FOR UPDATE` em ordem `account_id ASC`, `innodb_lock_wait_timeout = 3`, nenhum I/O externo dentro da transação.
- **Consequências:** previne deadlock por ordem de lock. Transações curtas obrigatórias.

## ADR 008 — Kafka + Transactional Outbox (polling)

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** brainstorm Alt. B, spec §5.3–5.4
- **Decisão:** evento gravado em `transactional_outbox` no mesmo commit da mudança. `@Scheduled` publica por ordem de `created_at` com chave `transaction_uuid`. Consumidores at-least-once e idempotentes, com DLQ para o fiscal.
- **Alternativas:** CDC com Debezium (citado na spec como opção); publicação direta (descartada: dual write).
- **Consequências:** consistência eventual entre módulos; exige um job e o monitoramento de `FAILED`.

## ADR 009 — Idempotência em Redis + MySQL

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** PRD RNF, spec §3 (`idempotency_records`), Onda 2
- **Decisão:** `idempotency_records` no MySQL é a fonte durável (chave única + `request_hash` + resposta). O Redis é cache e lock distribuído na frente.
- **Consequências:** a resposta repetida sai do cache; perder o Redis não quebra a garantia. Header e TTL ainda não definidos (`API.md`).

## ADR 010 — Fluxo por meio de pagamento e estados da transação

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C1
- **Decisão:** crédito em 2 passos (`AUTHORIZED` → `CAPTURED`); débito com captura imediata; Pix vai de `INITIATED` para `CAPTURED` ou `EXPIRED`. O enum da transação ganhou `PARTIALLY_REFUNDED` e `EXPIRED`. Quando a disputa é ganha pelo lojista, a transação volta ao estado anterior, que fica guardado em `disputes.previous_transaction_status`.
- **Alternativas:** todos os meios em 2 passos; enum do PRD v1.0 (`CHARGEBACK_WON/LOST` na transação).
- **Consequências:** o comportamento fica próximo do mercado real. O resultado da disputa fica na entidade Dispute, não na transação.

## ADR 011 — Pix com pagador externo; capacidade por meio de pagamento

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C1 (estados Pix), C6
- **Decisão:**
  - O pagador Pix é outro banco (simulador SPI), então não há checagem de saldo no AetherPay.
  - Crédito: `credit_limit − credit_used − credit_reserved`. Débito: `available_balance`.
  - Os estados do Pix ficam em `pix_charges` (`ACTIVE/PAID/EXPIRED`) e `pix_receipts` (`MATCHED/RETURNED` com motivo `LATE/DIVERGENT_AMOUNT/UNKNOWN_CHARGE`).
  - O recebimento é idempotente por `end_to_end_id`.
- **Alternativas:** Pix debitando conta interna; manter a fórmula única da v1.0, em que débito e Pix consumiriam limite de crédito.
- **Consequências:** `balance_records` separa os campos de crédito dos de saldo. Contas de comprador viram `CHECKING` e `CREDIT_CARD`.
- **Padrão (mercado, revisado em ADR 028):** `expiracao` em segundos, padrão 86400 (24h), igual a `calendario.expiracao` da API Pix do BCB.

## ADR 012 — Plano de contas, pernas e `posting_key`

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C2, C3
- **Decisão:**
  - Uma linha por perna, agrupada por `posting_id`; Σ DEBIT = Σ CREDIT.
  - `posting_key UNIQUE` (`<event_id>:<perna>`) impede que o mesmo evento seja lançado duas vezes.
  - Contas SYSTEM: `ACQUIRER_CLEARING`, `PIX_CLEARING`, `PIX_SUSPENSE`, `FEE_REVENUE`.
  - Reserva de autorização e retenção de disputa **não** são lançamentos.
- **Alternativas:** linha única com origem e destino (PRD v1.0); reserva como lançamento de memorando no ledger.
- **Consequências:** a idempotência é garantida pelo banco, não só pela aplicação. O ledger registra apenas movimento efetivo de valor, o que simplifica as invariantes.

## ADR 013 — Fatura do cartão em ciclo mensal simples

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** lacuna (§1.1 citava fatura sem modelo)
- **Decisão:**
  - Tabelas `card_statements` e `card_statement_items`. Cada conta tem dia de fechamento e de vencimento (1–28).
  - Existe sempre uma fatura `OPEN`; a fatura `CLOSED` é imutável.
  - A autorização aparece na hora (RF-01). Ajustes posteriores ao fechamento entram na fatura aberta.
- **Alternativas:** ciclo com pagamento de fatura; só extrato contínuo.
- **Consequências:** sem pagamento de fatura, sem juros e sem rotativo; o limite só é liberado por estorno ou chargeback.

## ADR 014 — Tabela fixa de MDR e D+X

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** lacuna (taxas e prazos indefinidos)
- **Decisão:**

  | Meio | MDR | Repasse |
  |---|---|---|
  | Crédito à vista | 299 bps | D+30 |
  | Crédito parcelado | 349 bps | D+30 por parcela |
  | Débito | 149 bps | D+1 |
  | Pix | 99 bps | D+0 |

  Os valores ficam em configuração e são os mesmos para todos os lojistas.
- **Alternativas:** taxa única; contrato por lojista desde a Onda 1.
- **Consequências:** contrato por lojista fica para depois do prazo.
- **Padrão (mercado, revisado em ADR 028):** estorno devolve o MDR proporcional ao valor estornado, antes ou depois do repasse. Chargeback não devolve.

## ADR 015 — Disputa: retenção, resultado e taxa de R$ 15

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C8, C1 (disputa ganha)
- **Decisão:**
  - Na abertura, retém o valor contestado (`captured − refunded`) mais 1500 centavos, usando parcelas pendentes do lojista primário, das mais antigas para as mais novas.
  - `WON`: libera a retenção e a transação volta ao estado anterior.
  - `LOST`: `CHARGED_BACK`; clawback das parcelas e débito do que já foi repassado e da taxa na conta MERCHANT, que pode ficar negativa. A dívida é amortizada pelos próximos repasses, creditados normalmente (ADR 025).
  - Uma disputa por transação. Estorno é proibido durante a disputa.
- **Alternativas:** taxa cobrada sempre; sem taxa.

## ADR 016 — Ciclo fiscal: janela de cancelamento e devolução

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C9
- **Decisão:**
  - O documento padrão é NFC-e.
  - Janela de cancelamento contada a partir de `issued_at`: NFC-e 30 min, NF-e 24h (configurável).
  - Estorno total ou chargeback perdido dentro da janela → `CANCELLED`.
  - Fora da janela, ou em estorno parcial → novo documento `RETURN` e o original passa a `AMENDED`.
- **Alternativas:** janela única de 24h; sempre devolução.
- **Consequências:** `fiscal_documents` ganha `purpose`, `parent_document_id` e `issued_at`. Chargeback perdido segue a mesma regra do estorno total.

## ADR 017 — Split em basis points; resíduo e MDR no primário

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C7
- **Decisão:**
  - `share_bps` com Σ = 10000. A cota é `floor(V × bps / 10000)`.
  - O resíduo e o MDR inteiro ficam com o recebedor `is_primary`.
  - Split vem na requisição; sem split explícito, 100% vai para o lojista titular.
- **Alternativas:** MDR rateado entre recebedores; resíduo para a plataforma.
- **Consequências:** a regra é determinística e auditável; os recebedores secundários recebem a cota cheia.

## ADR 018 — Crédito parcelado sem juros (2–12x)

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C5
- **Decisão:**
  - A autorização reserva o total, e a captura consome o total do limite.
  - Parcela `floor(V/n)`, com o resto na 1ª parcela.
  - O lojista recebe a parcela k em D+30·k; o comprador vê a parcela k no ciclo de fatura k.
  - Entra na Onda 3.
- **Alternativas:** fora de escopo; com juros.

## ADR 019 — Datas das ondas seguem a spec

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C10
- **Decisão:** as datas do §7 da spec valem; o brainstorm fica só como histórico.

## ADR 020 — Auditoria responde 200; simuladores só no profile `chaos`

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C12
- **Decisão:**
  - `verify-invariants` responde `200` com `{divergent, checkedAccounts, diffs}`; `500` só para erro inesperado.
  - Os endpoints `/simulators/v1/*` só são registrados com o profile `chaos` ativo.
- **Consequências:** divergência passa a ser tratada como dado, não como falha HTTP, e os simuladores não ficam expostos em ambiente hospedado por padrão.

## ADR 021 — Pacote raiz `dev.pedrolucazx.aetherpay`

- **Data:** 2026-12-15 · **Status:** aceita · **Resolve:** C11
- **Decisão:** `dev.pedrolucazx.aetherpay`, com os módulos da spec §5.1 abaixo dele. O rename do código atual é a primeira tarefa da Onda 1.
- **Alternativas:** manter `dev.pedrolucazx.payments`; usar `com.aetherpay.engine` (domínio que o projeto não possui).

## ADR 022 — Estorno e chargeback rateados pelo split

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** grilling (PRD caso de uso 4)
- **Decisão:**
  - O valor devolvido é rateado entre os recebedores por `share_bps`, com `floor` e o resíduo no primário.
  - Para cada recebedor, primeiro reduz as parcelas que ainda não foram repassadas; o que já foi repassado é debitado da conta `MERCHANT` dele.
  - A taxa de chargeback é sempre do primário.
- **Alternativas:** primário absorve tudo.
- **Consequências:** o rateio é simétrico ao do split. Recebedores secundários também podem ficar com saldo negativo.

## ADR 023 — Conciliação da liquidação da bandeira (RF-03)

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** grilling (RF-03 sem mecanismo)
- **Decisão:**
  - O simulador da bandeira envia um evento de liquidação por transação de cartão capturada, idempotente por `transaction_id` (`card_network_settlements`).
  - Se houver diferença, gera `SETTLEMENT_ADJUSTMENT` entre `ACQUIRER_CLEARING` e `SETTLEMENT_DIFFERENCES`. A plataforma absorve; lojista e comprador não são afetados.
  - Entra na Onda 2.
- **Alternativas:** reduzir o RF-03 a "captura confirma a autorização".

## ADR 024 — Disputa só para cartões

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** grilling
- **Decisão:** disputa e chargeback valem só para crédito e débito. Pix aceita apenas estorno iniciado pelo lojista; MED fica fora de escopo.
- **Alternativas:** fluxo de chargeback também para Pix.

## ADR 025 — Dívida do lojista amortizada pelo repasse; `HELD` só para disputa

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** grilling (retenção por dívida não gerava lançamento)
- **Decisão:**
  - As parcelas seguem o D+X normal e o crédito delas na conta `MERCHANT` amortiza o saldo negativo.
  - `HELD` é usado só com disputa aberta.
  - `PAID_OUT` significa "creditado na conta MERCHANT"; saque para banco externo fica fora de escopo.
- **Alternativas:** modelar saque bloqueado até quitar a dívida.

## ADR 026 — Pix sem cobrança conhecida é lançado pelo recebimento

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** grilling (`UNKNOWN_CHARGE` não tinha transação para o FK)
- **Decisão:** `ledger_entries.transaction_id` passa a ser nullable e ganha `pix_receipt_id`. Um `CHECK` exige exatamente um dos dois, validado no MySQL 8.0 em 2026-12-15.
- **Consequências:** a devolução de um Pix desconhecido fica no ledger sem criar uma transação fictícia.

## ADR 027 — Autorização pendente no fechamento da fatura

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** grilling (risco de contar duas vezes)
- **Decisão:**
  - O `total_cents` da fatura fechada exclui itens `AUTHORIZATION`. Os que ainda estão pendentes vão para a nova fatura `OPEN`.
  - `card_statement_items.installment_number` passa a ser `NOT NULL DEFAULT 0`, para o UNIQUE funcionar.
- **Consequências:** a compra autorizada antes do fechamento e capturada depois entra só na fatura em que foi capturada.

## ADR 028 — Padrões alinhados ao mercado

- **Data:** 2026-12-15 · **Status:** aceita · **Origem:** revisão dos padrões assumidos sem perguntar no grilling
- **Decisão:**
  - **Pix:** validade da cobrança em segundos, padrão 86400 (24h), como `calendario.expiracao` da API Pix do BCB.
  - **MDR no estorno:** devolvido proporcionalmente ao valor estornado, antes ou depois do repasse (adquirentes como a Stone estornam o MDR no cancelamento). Chargeback não devolve MDR.
  - **Expiração de autorização:** crédito `AUTHORIZED` não capturado expira após `auth_expiry_days` (padrão 7, configurável), libera `credit_reserved` e tira o item `AUTHORIZATION` da fatura aberta. Bandeiras usam janelas de 5 a 30 dias conforme o segmento; gateways como a Stripe cancelam em 7 dias. Entra na Onda 2.
  - **Motivo de disputa:** `reason_category` com os 4 grupos da Visa (`FRAUD`, `AUTHORIZATION`, `PROCESSING_ERROR`, `CONSUMER_DISPUTE`) e `network_reason_code` livre para o código da bandeira.
- **Mantidos (já são prática comum):** resto do parcelamento na 1ª parcela; estorno abatido das parcelas a receber antes de debitar o saldo do lojista (adquirentes descontam da agenda); reserva de autorização fora do ledger (saldo pendente separado do contábil); captura parcial continua fora de escopo por escolha de escopo, não por prática de mercado.
- **Incertezas:** a regra "da última parcela para a primeira" e o resto na 1ª parcela não têm fonte oficial; são convenção. MDR devolvido varia por contrato de adquirente.

## ADR 029 — Monólito Modular + DDD + Clean Architecture pragmática (com ArchUnit)

- **Data:** 2026-12-15 · **Status:** aceita · **Refina:** ADR 004, ADR 021
- **Contexto:** o ADR 004 citou só `domain/repository/service` e o bootstrap criou `infrastructure/web/HealthController`. Antes do spec-kit era preciso definir onde entram os adaptadores `web/` e `kafka/`, como DDD e Clean pragmática convivem com SQL explícito (MyBatis) e lock InnoDB, e como garantir os limites no build.
- **Decisão:**
  - Estrutura `<módulo>/{domain,service,repository,web,kafka}`. `web/` e `kafka/` existem quando o módulo expõe endpoint ou consome evento.
  - `infrastructure/` fica restrito ao transversal: `/health`, filtro de idempotência, `@RestControllerAdvice` global, `OutboxPublisherJob` e configs.
  - `domain/` em Java puro; `service/` direto, sem interfaces passa-prato (`InputBoundary`/`Presenter`).
  - Fronteiras travadas com ArchUnit no `./mvnw test`.
- **Alternativas:**
  - Clean ortodoxa com interfaces/presenters e repository genérico (descartada: esconde o `SELECT ... FOR UPDATE` e a ordem de lock que o domínio exige).
  - Centralizar todos os controllers/consumers em `infrastructure/web` e `infrastructure/kafka` (descartada: acopla `infrastructure` a todos os domínios e dificulta extrair um módulo assíncrono como `fiscal`).
- **Consequências:** na Onda 1, além do rename para `dev.pedrolucazx.aetherpay`, endpoints e consumers de negócio nascem dentro dos seus módulos e entra a suíte ArchUnit.

## ADR 030 — Perfis do Compose, dependências de `web`/`kafka` e CI em dois jobs

- **Data:** 2026-12-16 · **Status:** aceita · **Refina:** ADR 029 · **Origem:** clarificações da feature `001-infra-setup-archunit`
- **Decisão:**
  - **Compose:** `dev`, `test` e `chaos` selecionam os mesmos três serviços (`mysql`, `redis`, `kafka`), sem serviços duplicados nem portas por perfil. Testes automatizados com banco usam Testcontainers. Toxiproxy e simuladores entram no `chaos` em feature própria, com ADR.
  - **Dependências:** `web/` e `kafka/` podem usar o `domain/` do próprio módulo. `domain/` de outro módulo é bloqueado; um shared kernel só existe por ADR. A superfície pública entre módulos é `<módulo>/service/`.
  - **`service/` → `repository/`:** `service/` usa os Mappers concretos de `repository/` (sem porta, ADR 029); `repository/` depende só de `domain/`.
  - **Camadas fechadas:** toda classe de módulo de negócio (`payment`, `accounting`, `settlement`, `fiscal`, `simulator`) vive em `{domain,service,repository,web,kafka}`; pacote extra (ex.: `config/`, `dto/`, fachada na raiz do módulo) é erro de build. `infrastructure` é isento.
  - **CI:** dois jobs sequenciais, `test` (`./mvnw test`, sem Docker) e `integration` (`needs: test`, `./mvnw verify`), em `pull_request` para `main` e `workflow_dispatch`.
- **Consequências:** a suíte ArchUnit (A1–A6) codifica essas regras. Subir `chaos` hoje equivale a `dev`.

## ADR 031 — Escopo: arranjo aberto com quatro papéis e consumidores da API

- **Data:** 2026-12-17 · **Status:** aceita (spec e PRD v1.2) · **Origem:** grilling de escopo; ver `docs/ESCOPO.md`
- **Contexto:** a v1.1 misturava arranjo fechado (comprador e lojista com conta dentro) com elementos de arranjo aberto (bandeira simulada, códigos Visa de chargeback), não dizia quem consome a API e deixava "pagamento de fatura" fora, o que faz o `credit_used` nunca voltar.
- **Decisão:**
  - O AetherPay é emissor, credenciadora, PSP Pix e emissor fiscal em nome do lojista, num **arranjo aberto com bandeira simulada**. Transação entre comprador e lojista AetherPay é *on-us*.
  - **Nota fiscal:** o emitente é o lojista; o AetherPay emite em nome dele (certificado simulado).
  - **Pagamento de fatura** entra na Onda 2: a partir da conta CHECKING, total ou parcial, libera limite; sem juros, rotativo ou IOF.
  - **Consumidores da API:** app do comprador e sistema do lojista são clientes OAuth2 (client credentials) no Keycloak; um lojista não acessa dado de outro. Entra na Onda 2, junto da idempotência HTTP. Webhook assinado (HMAC) para o lojista sai do outbox na Onda 3, junto do portal de documentação da API no GitHub Pages (OpenAPI + guias).
  - **Onda 5 (mar–abr/2027, extensão):** cartão de outro banco no lojista AetherPay, cartão AetherPay em loja de outra adquirente e Pix enviado. Emissor e adquirente externos ficam no simulador.
- **Alternativas:** só arranjo fechado (descartada: bandeira e chargeback Visa perderiam sentido); reposicionar como gateway tipo Woovi com o emissor simulado (descartada: tira a fatura e o limite do produto, que são parte do objetivo de estudo).
- **Consequências:** spec e PRD v1.2 ganham o ator "cliente da API", RF-19 a RF-23, a Onda 5 e um Fora de Escopo sem "pagamento de fatura" e sem "autenticação de clientes da API". Ainda por fazer, cada um na sua feature: Keycloak no Compose (dependência justificada no PR) e estados/lançamentos de pagamento de fatura e Pix enviado (risco Crítico, ADR própria).

## ADR 032 — Idempotência natural de `POST /accounts` pelo `external_id`

- **Data:** 2026-12-19 · **Status:** aceita · **Origem:** clarify da feature `specs/002-accounting-ledger` (issue #2)
- **Contexto:** a regra inegociável 7 exige chave de idempotência em toda escrita, mas o filtro HTTP de idempotência (Redis + MySQL, ADR 009) só entra na Onda 2. `POST /accounts` nasce na Onda 1.
- **Decisão:** o `external_id` (UNIQUE) enviado pelo cliente é a chave de idempotência de `POST /accounts`. Repetir com o mesmo payload devolve a conta existente (200); mesmo `external_id` com payload divergente devolve 409. Isso cumpre a regra 7 até o filtro da Onda 2, que passa a valer também para esta rota.
- **Alternativas:** exigir `Idempotency-Key` já, com mínimo próprio (descartada: antecipa a Onda 2 e duplica o filtro); deixar sem idempotência até a Onda 2 (descartada: quebra a regra 7).
- **Consequências:** nenhuma infraestrutura nova. A Onda 2 decide se `external_id` continua obrigatório quando o header existir.

## ADR 033 — Corpo de erro: Problem Details (RFC 9457) com campo `code`

- **Data:** 2026-12-19 · **Status:** aceita · **Origem:** primeira feature com erro de negócio (`specs/002-accounting-ledger`); fecha a pendência "formato do corpo de erro"
- **Contexto:** `docs/API.md` deixava o formato em aberto até a primeira feature que retornasse erro.
- **Decisão:** todo erro HTTP é `application/problem+json` via `ProblemDetail` nativo do Spring, com a propriedade extra `code` carregando o código de domínio estável (ex.: `UNBALANCED_POSTING`, `ACCOUNT_NOT_FOUND`, `VALIDATION_ERROR`). Nunca expõe stack trace, SQL ou nome de classe. JSON malformado e parâmetro com tipo errado também saem com `code: VALIDATION_ERROR`.
- **Alternativas:** envelope próprio `{code, message, details}` (descartada: reinventa o padrão e o Spring já entrega o RFC 9457).
- **Consequências:** o advice do módulo accounting fica em `accounting/web/AccountExceptionHandler` registrado sem escopo de controller (`@RestControllerAdvice`) — necessário porque `405`/`415` chegam ao resolver sem `HandlerMethod` e advice restrito por pacote não é consultado, e porque `AccountingException` da porta pública pode surgir em controller de outro módulo (o advice global em `infrastructure/` não pode importar módulos, ArchUnit A5). Zero dependência nova. Coberto por `AccountControllerWebTest` (405/415/6 códigos 422) e testes unitários dos handlers.

## ADR 034 — Regras do ledger na Onda 1: saldo negativo, conta bloqueada, append-only e idempotência sem deadlock

- **Data:** 2026-12-19 · **Status:** aceita (registro da recusa em transação própria revisado pelo ADR 035) · **Origem:** review-plan da feature `specs/002-accounting-ledger` (Conflicts #1, #5, #6, #7 e achado E1 do analyze)
- **Contexto:** o plano do módulo `accounting` expôs uma contradição na spec, lacunas que a spec delegou ao plano e um deadlock na estratégia de idempotência.
- **Decisão:**
  - **Saldo negativo em `MERCHANT`:** permitido por `CHARGEBACK_CLAWBACK`, `CHARGEBACK_FEE` e `REFUND`. A §4.4 já debitava a taxa de 1500 podendo negativar; a §4.0 foi corrigida para bater. `SYSTEM` continua podendo negativar sempre.
  - **Conta `BLOCKED`/`SUSPENDED`:** `CHECKING` e `CREDIT_CARD` recusam perna `DEBIT` (`ACCOUNT_NOT_ACTIVE`) e aceitam `CREDIT` (estorno precisa chegar). `MERCHANT` e `SYSTEM` aceitam tudo, para o clawback contra lojista bloqueado funcionar.
  - **Ledger sem FK para a origem:** `transaction_id`/`pix_receipt_id` sem chave estrangeira, com `CHECK` de exatamente uma preenchida; as tabelas são do módulo `payment` (regra 14) e a FK é promovida na feature que as criar.
  - **Append-only no banco:** triggers `BEFORE UPDATE` e `BEFORE DELETE` em `ledger_entries` abortam com `SIGNAL`. Tetos conhecidos: `TRUNCATE`/`DROP` não disparam trigger e quem tem privilégio `TRIGGER` pode removê-lo; o `GRANT` restrito ao usuário da aplicação fica como hardening pendente (o Compose usa um único usuário). O `compose.yaml` sobe o MySQL com `--log-bin-trust-function-creators=1`: o MySQL 8.0 liga o binlog por padrão e o `MYSQL_USER` não tem `SUPER`, então a V2 falharia com ERRO 1419 (verificado no quickstart T041); o `SchemaConstraintsIT` agora migra banco novo via Flyway como usuário não-root `aetherpay` e verifica os dois triggers. O Compose fixa `--innodb-lock-wait-timeout=3`, `--character-set-server=utf8mb4`, `--collation-server=utf8mb4_bin` e `--default-time-zone=+00:00`; além disso a aplicação força UTC em toda sessão com `spring.datasource.hikari.connection-init-sql=SET time_zone = '+00:00'`, e o IT roda o servidor em `--default-time-zone=-03:00` para provar que a sessão da aplicação fica em `+00:00` e o `createdAt` sai UTC sem herdar o TZ do servidor/JVM.
  - **Idempotência do lançamento:** antes do lock, lê `kind`/`status` sem lock (`ACCOUNT_NOT_FOUND` se a conta não existe; `kind` imutável e `status` sem transição nesta feature). Depois do lock ordenado dos saldos, faz uma **pré-checagem sem lock** (`SELECT` simples, leitura consistente) das `posting_key` pedidas. Se qualquer chave é visível, **não tenta o `INSERT`** e, se **todas** as chaves pedidas são visíveis, classifica com `FOR UPDATE` nelas (só lock de registro, `REC_NOT_GAP`) e `ledger_entries.leg_count` (nº de pernas do lançamento, gravado em toda perna): mesmo `posting_id`, `leg_count` de cada linha == nº de pernas pedidas e conteúdo igual (conta, sentido, valor, operação, origem, descrição) = duplicata sem efeito (`duplicate = true`, mesmo que saldo/status já não permitissem o lançamento); qualquer divergência ou subconjunto = `POSTING_KEY_CONFLICT`. Visibilidade parcial (alguma chave pedida ausente) vira `POSTING_KEY_CONFLICT` direto, sem leitura travante (cada lançamento é commitado atômico, então a chave ausente não pertence ao original). Não há leitura por `posting_id`: `idx_ledger_posting` não é único e `FOR SHARE` nele segura next-key/gap lock até o commit do chamador. Se nenhuma chave é visível, calcula as pernas (`Balance.apply`) e grava num `INSERT` multi-linha (INSERT-first); em `DuplicateKeyException` (o MySQL reverte só a instrução) classifica a constraint antes de traduzir: só `ledger_entries.posting_key` vira duplicata/conflito, pela mesma classificação acima; duplicata em `entry_uuid` ou outra constraint é logada e relançada com causa, e `DuplicateKeyException` sem registro visível vira `IllegalStateException` logada. Contagem de linhas de `INSERT`/`UPDATE` divergente e saldo ausente para conta existente são anomalias internas (`IllegalStateException` + log `error`), nunca `ACCOUNT_NOT_FOUND`/duplicata. Os saldos só são atualizados se o insert passou. Não se faz leitura travante de chave inexistente antes do insert: no InnoDB isso pega gap lock e dois lançamentos novos em contas disjuntas entram em deadlock. **Tetos verificados (MySQL 8.0):** (a) duplicata verdadeiramente concorrente, não visível no snapshot do chamador (`REPEATABLE READ`), ainda chega ao `INSERT` e a `DuplicateKeyException`; a instrução revertida deixa lock X no supremum de `PRIMARY`, X,GAP em `entry_uuid` e S (next-key) na `posting_key` duplicada, que também bloqueia inserts no gap antes dessa chave, até o chamador commitar, serializando novos inserts no ledger nesse intervalo (timeout 3 s). Duas requisições idênticas simultâneas sempre caem aqui (o snapshot é tomado antes de esperar o lock de saldo). (b) Quando uma regra de negócio falha (`INSUFFICIENT_FUNDS_OR_LIMIT`, `ACCOUNT_NOT_ACTIVE`, `CREDIT_EXCEEDS_USED`, ...) com chaves ainda não visíveis, a checagem de replay faz leitura travante de chaves que podem não existir e pega gap lock; é aceito porque toda `AccountingException` da porta marca a transação do chamador como rollback-only, então o lock dura só até esse rollback. O chamador NÃO pode continuar na mesma transação depois de erro de negócio (ex.: `payment` registra DECLINED em transação própria).
  - **Contrato público:** os tipos da porta (`PostingCommand`, `PostingResult`, `AccountView`, `LedgerPage`) e espelhos dos enums `EntryType`, `OperationType`, `AccountKind`, `SystemCode` ficam em `accounting/service/`, com teste de paridade de constantes contra o `domain/`. A3 continua intacto. `AccountingException` tem construtor com `cause` para encadear a falha SQL original; a mensagem HTTP continua sem SQL/stack/classe.
  - **HTTP:** `{id}` nas rotas de conta é o `external_id`; o `BIGINT` interno não sai pela API. O advice de accounting é global (ADR 033) e traduz 405/415 também.
- **Alternativas:** isolamento READ COMMITTED no datasource inteiro (descartada: decisão de projeto todo, e o chamador da porta controla a transação); shared kernel liberando A3 para os enums (descartada: abre exceção na fronteira para evitar 4 enums); conta bloqueada recusando tudo (descartada: impede estorno e clawback).
- **Consequências:** spec §3 (ledger sem FK + triggers) e §4.0 (`CHARGEBACK_FEE`) atualizadas. Teste de concorrência obrigatório com contas disjuntas e chaves novas em ledger quase vazio. Cobertura adicional do T042: replay após saldo/status mudarem, subset de 4 pernas, snapshot REPEATABLE READ antigo, timeout de lock, divergência concorrente de payloads, classificação de constraint, anomalias internas e Flyway não-root. `ledger_entries.leg_count SMALLINT NOT NULL CHECK (leg_count >= 2)` (spec §3). Erro de negócio da porta = transação do chamador rollback-only (teste de caracterização `PostingServiceIT.erroDeNegocioMarcaTransacaoDoChamadorComoRollbackOnly`); replay visível só com lock de registro e sem bloquear insert novo, provado por `PostingReplayLockIT`.

## ADR 035 — Pagamento no débito: recusa na mesma transação, idempotência até a Onda 2 e escrita do outbox

- **Data:** 2026-12-22 · **Status:** aceita · **Origem:** review-plan da feature `specs/003-debit-payment` (issue #3, Conflicts 1 a 6) · **Revisa:** ADR 034 (registro da recusa em transação própria)
- **Contexto:** é a primeira feature que grava transação, ledger e evento juntos. Os documentos divergiam sobre onde gravar a recusa e não definiam a idempotência antes do filtro da Onda 2, o dono da escrita no outbox nem a resposta para falha técnica.
- **Decisão:**
  - **Recusa na mesma transação:** trava os saldos em ordem de `account_id`, decide no domínio sob o lock e grava a transação já em `CAPTURED` ou `REJECTED`. A recusa faz commit normal e é valor de retorno, não exceção. Isso substitui a orientação do ADR 034 de registrar a recusa em transação própria. Regra para #4 e #5: travar o saldo antes do `INSERT` em `transactions` e não desfazer a transação por regra de negócio depois dele.
  - **Idempotência:** header `Idempotency-Key` com `UNIQUE` em `transactions.idempotency_key`, sem Redis nem `idempotency_records` até a #6. Mesmo conteúdo devolve o resultado original; conteúdo diferente devolve `409`. A chave só é consumida quando uma transação é gravada; depois de `400`, `404` ou falha técnica sem commit, continua livre.
  - **Erros:** advice em `payment/web`, restrito ao controller do módulo e com `@Order` explícito à frente do advice global de `accounting`. Um advice global em `infrastructure/` violaria a A5 (mesmo caminho do ADR 033).
  - **Outbox:** tabela, mapper e serviço de escrita ficam em `infrastructure/`; os módulos chamam o serviço dentro da própria transação (`MANDATORY`).
  - **Falha técnica:** `503 SERVICE_UNAVAILABLE` quando vale repetir com a mesma chave (lock, deadlock, conexão, inclusive queda no meio da transação ou no `COMMIT`); `500 INTERNAL_ERROR` no resto.
  - **Banco:** quatro `CHECK`s em `transactions` (valor, capturado, estornado, motivo da recusa) e índice para a FK do ledger, além do DDL original da spec §3.
  - **Conta não ativa:** comprador ou lojista `BLOCKED`/`SUSPENDED` recusa a venda (`REJECTED`, `ACCOUNT_NOT_ACTIVE`). O status prevalece sobre o saldo. A regra do ADR 034 sobre pernas do ledger não muda.
- **Alternativas:** recusa em transação própria com retry (descartada: o rollback solta a chave única e, com três requisições na mesma chave, houve deadlock no MySQL 8.0; research D1 da feature); antecipar o filtro da #6 (fora de escopo); mapper do outbox em `payment` (a #14 e os outros módulos teriam de mover ou duplicar).
- **Consequências:** todo débito trava `ACQUIRER_CLEARING`, então as capturas são serializadas e parte pode virar `503` sob carga alta (medição na #17). Limites aceitos: a chave é global até existir cliente autenticado (Onda 2), então dois clientes com a mesma chave colidem; a repetição lê a linha gravada, então a #7 e a #10 terão de preservar a resposta original quando o estado mudar depois. O evento fica `PENDING` até a #14.

## Pendentes

- Formatter/linter.
