# AetherPay

Motor backend determinístico de pagamentos em **BRL** (crédito à vista e parcelado, débito e Pix), construído com **ledger contábil imutável de partidas dobradas**, split em *basis points*, gestão de disputas/chargebacks com *clawback* e emissão fiscal assíncrona via Transactional Outbox + Kafka.

> Projeto laboratorial de engenharia backend (sem frontend), focado em consistência financeira sob concorrência, rastreabilidade contábil e fronteiras arquiteturais verificáveis em build.

---

## Por que este projeto vai além de um CRUD

- **Precisão monetária absoluta:** todo valor financeiro trafega e persiste em centavos inteiros (`long` / `BIGINT`), sem ponto flutuante.
- **Ledger append-only e idempotente:** lançamentos contábeis imutáveis em `ledger_entries` com soma zero (`DEBIT = CREDIT`) e chave única `posting_key`.
- **Prevenção determinística de deadlocks:** locks pessimistas (`SELECT ... FOR UPDATE`) sempre adquiridos na ordem `account_id ASC` com `innodb_lock_wait_timeout = 3` (ADR 007).
- **Idempotência em múltiplas camadas:** filtro HTTP (`Idempotency-Key` em Redis + `idempotency_records`), recebimento Pix casado por `end_to_end_id` e consumidores Kafka idempotentes.
- **Consistência entre banco e mensageria:** eventos gravados em `transactional_outbox` na mesma transação ACID do pagamento/ledger e publicados no Kafka por `OutboxPublisherJob` com chave `transaction_uuid`.
- **Auditoria e testes de caos isolados:** endpoint `/simulators/v1/audit/ledger/verify-invariants` e simuladores de falha restritos a `@Profile("chaos")` (ADR 020).

---

## Arquitetura: Monólito Modular + DDD + Clean Architecture pragmática

A arquitetura combina três pilares de forma objetiva (detalhes em [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) e [ADR 029](docs/DECISIONS.md)):

1. **Monólito Modular (ADR 004, 021):** um único deployable em `dev.pedrolucazx.aetherpay`, particionado em 6 módulos (`payment`, `accounting`, `settlement`, `fiscal`, `infrastructure`, `simulator`). Cada módulo é dono de seu código e de suas tabelas — nenhum módulo importa `repository/` de outro.
2. **DDD (Estratégico e Tático):** os 4 módulos de negócio correspondem 1:1 a *Bounded Contexts*, com linguagem ubíqua registrada em [`docs/GLOSSARY.md`](docs/GLOSSARY.md), *Value Objects* imutáveis (`Money`), máquinas de estado explícitas e invariantes protegidas no núcleo.
3. **Clean Architecture pragmática:** os 4 anéis existem dentro de cada módulo, **sem interfaces passa-prato** (`InputBoundary`/`Presenter`) nem *repositories* genéricos que escondam SQL explícito e ordenação de lock:
   - **`<módulo>/domain/`** — Java puro (zero dependência de Spring, MyBatis, Kafka, Redis, Servlet ou Jackson).
   - **`<módulo>/service/`** — casos de uso, `@Transactional` e ordem `account_id ASC`.
   - **`<módulo>/web/`, `repository/`, `kafka/`** — adaptadores de entrada/saída (criados apenas nos módulos que expõem endpoint ou consomem evento).
   - **`infrastructure/`** — apenas infraestrutura transversal (`/health`, filtro de idempotência, handler global de erros, `OutboxPublisherJob` e configurações).

```mermaid
flowchart LR
    subgraph MOD["Cada módulo de domínio (direção de dependência sempre para dentro)"]
        direction LR
        OUT["web/ · kafka/ · repository/"] --> SRV["service/<br/>(@Transactional · locks)"] --> DOM["domain/<br/>(Java puro · invariantes)"]
    end

    subgraph FLOW["Fluxo entre módulos no Monólito Modular"]
        direction TB
        CLI["Cliente REST"] --> INF["infrastructure<br/>Idempotência · OutboxJob"]
        INF --> PAY["payment"]
        PAY -->|"serviço público<br/>(mesma transação)"| ACC["accounting<br/>(ledger · saldos · fatura)"]
        PAY -.->|"transactional_outbox<br/>→ Kafka (transaction_uuid)"| SET["settlement<br/>(split · MDR · D+X)"]
        PAY -.->|"transactional_outbox<br/>→ Kafka (transaction_uuid)"| FIS["fiscal<br/>(NFC-e / NF-e · DLQ)"]
        SET -->|"serviço público"| ACC
    end
```

Na Onda 1 (`#1`), testes **ArchUnit** passam a rodar no `./mvnw test` para impedir violações de camada em `<módulo>/domain/` ou importações cruzadas indevidas entre módulos.

---

## Estado atual vs Roadmap

### Implementado hoje (bootstrap)

- **Stack ativa:** Java 21, Spring Boot 4.2.0 (`spring-boot-starter-webmvc`), Maven Wrapper (`./mvnw`), SpringDoc OpenAPI `3.2.1` e JUnit 5 / MockMvc.
- **Pacote inicial:** `dev.pedrolucazx.payments` (`application/` e `infrastructure/web/`), com `3` testes automatizados passando.
- **Rotas ativas:** `GET /health`, `GET /swagger-ui.html` e `GET /v3/api-docs`.

### Em construção via Spec-Kit (Ondas 1 a 4)

Todo o desenvolvimento segue o fluxo **1 Feature Issue = 1 ciclo Spec-Kit = 1 PR único**, organizado no GitHub Project [**AetherPay — Roadmap & Spec-Kit**](https://github.com/users/pedrolucazx/projects/11) e rastreado nas [**Issues #1–#17**](https://github.com/pedrolucazx/aetherpay/issues):

| Onda | Issues | Escopo principal |
|---|---|---|
| **Onda 1 — Core transacional e ledger** | `#1`–`#5` | Docker Compose (MySQL 8, Redis, Kafka KRaft), rename para `dev.pedrolucazx.aetherpay`, ArchUnit e CI enxuto; módulo `accounting`; débito com lock ordenado; crédito autorizar/capturar/void + fatura `OPEN`; Pix base (`txid` / `end_to_end_id`) |
| **Onda 2 — Confiabilidade, exceções e disputas** | `#6`–`#11` | Filtro de idempotência HTTP (Redis + MySQL); estorno total/parcial com rateio e devolução de MDR; exceções Pix; fechamento mensal da fatura (`CLOSED`) + expiração de autorização; disputas e chargebacks (clawback + taxa R$ 15); conciliação da bandeira (`SETTLEMENT_ADJUSTMENT`) |
| **Onda 3 — Split, parcelamento, Outbox e fiscal** | `#12`–`#15` | Módulo `settlement` (split determinístico em bps com resíduo no primário + agenda D+X); crédito parcelado 2–12x sem juros; worker de `transactional_outbox` + Kafka; módulo `fiscal` assíncrono com janela de cancelamento/devolução e DLQ |
| **Onda 4 — Caos, carga e consolidação** | `#16`–`#17` | Módulo `simulator` (`@Profile("chaos")`) + auditoria `/verify-invariants`; bateria de concorrência multi-thread pesada e consolidação final |

---

## Pré-requisitos e execução local

- **Hoje:** `JDK 21`.
- **A partir da Onda 1 (`#1`):** Docker / Docker Compose para MySQL 8, Redis 7.2+ e Kafka 3.7+ (KRaft).

```bash
# Executar suíte de testes
./mvnw test

# Build e verificação completa
./mvnw verify

# Subir aplicação localmente (porta 8080)
./mvnw spring-boot:run
```

Com a aplicação no ar em `http://localhost:8080`:

- `GET /health` — disponibilidade do serviço (`{"service":"aetherpay","status":"UP"}`)
- `GET /swagger-ui.html` — documentação interativa via Swagger UI
- `GET /v3/api-docs` — especificação OpenAPI em JSON

---

## Documentação do projeto (fonte única no Git)

Toda a documentação técnica, decisões de arquitetura e regras operacionais ficam versionadas neste repositório em `docs/` e [`AGENTS.md`](AGENTS.md), mantendo sincronia direta com código e PRs:

| Categoria | Documento | Conteúdo |
|---|---|---|
| **Produto & Requisitos** | [`docs/PRD.md`](docs/PRD.md) | Resumo executivo, resolução de conflitos v1.0→v1.1 e matriz de rastreabilidade (`RF-01`–`RF-18`) |
| **Especificação** | [`docs/requirements/03-spec.md`](docs/requirements/03-spec.md) | Especificação canônica (domínio, modelo de dados §3, endpoints §4, arquitetura §5, auditoria §6, ondas §7, concorrência §8) |
| **Histórico de Produto** | [`docs/requirements/02-prd.md`](docs/requirements/02-prd.md) · [`01-brainstorm.md`](docs/requirements/01-brainstorm.md) | Objetivos, atores, casos de uso, RNFs e brainstorm inicial |
| **Arquitetura** | [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | Visão modular, anéis da Clean Architecture pragmática, regras de dependência, fluxos síncrono e assíncrono |
| **ADRs** | [`docs/DECISIONS.md`](docs/DECISIONS.md) | Registro completo de decisões arquiteturais (ADR 001 a ADR 029) |
| **Diagramas & Fluxos** | [`docs/DIAGRAMS.md`](docs/DIAGRAMS.md) | Diagramas Mermaid de módulos, tópicos Kafka, máquinas de estado, sequências, ER e partidas no ledger |
| **Comportamento & Domínio** | [`docs/SCENARIOS.md`](docs/SCENARIOS.md) · [`docs/GLOSSARY.md`](docs/GLOSSARY.md) | Cenários Dado/Quando/Então dos 7 casos de uso e glossário ubíquo PT ↔ EN/código |
| **Contrato, Segurança & Qualidade** | [`docs/API.md`](docs/API.md) · [`docs/SECURITY.md`](docs/SECURITY.md) · [`docs/TESTING.md`](docs/TESTING.md) · [`docs/CODE_STYLE.md`](docs/CODE_STYLE.md) | Regras de API, checklist de integridade/SQL, estratégia de testes/ArchUnit/CI econômico e convenções de código |
| **Workflow & Agentes** | [`AGENTS.md`](AGENTS.md) | 14 regras inegociáveis, ciclo Spec-Kit por issue e portão de PR único |
