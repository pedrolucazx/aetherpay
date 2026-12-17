# AGENTS.md — AetherPay (repo `aetherpay`)

Instruções para qualquer agente de IA (Claude Code, Codex, OpenCode, Antigravity, Copilot) que trabalhe neste repositório.

## Contexto

AetherPay é um motor backend de pagamentos, ledger contábil, disputas, split/repasse e ciclo fiscal assíncrono. É um **laboratório de engenharia**: sem fins comerciais, sem frontend, sem hardware (POS). Todo agente externo (adquirente, SPI Pix, SEFAZ) é simulado.

- Stack-alvo: Java 21, Spring Boot 4.2, MySQL 8 InnoDB, MyBatis, Redis, Kafka, Docker Compose. Pacote raiz: `dev.pedrolucazx.aetherpay`; o código existente foi migrado para esse pacote na Onda 1.
- Hoje o código tem só `GET /health`; nenhuma dependência de dados ainda.
- Execução em 4 ondas de 16/12/2026 a 28/02/2027, mais a Onda 5 (extensão) em março–abril (ver `docs/requirements/03-spec.md` §7 e `docs/ESCOPO.md`).
- Mudança em ledger, saldo, máquina de estados ou idempotência = risco **Crítico**: review por agente que não escreveu o código + aprovação humana.

## Fonte de verdade e precedência

Requisitos originais (snapshot do Drive em 2026-12-15, agora canônicos no repo):

| Documento | Conteúdo |
|---|---|
| `docs/requirements/03-spec.md` | **Spec pronta para construção**: estados, DDL, algoritmos, pacotes, Kafka, simuladores, ondas |
| `docs/requirements/02-prd.md` | PRD: objetivos, atores, casos de uso, RF-01..RF-23, RNFs |
| `docs/requirements/01-brainstorm.md` | Alternativas avaliadas e decisão consolidada (histórico) |

**Precedência:** spec > PRD > brainstorm para regra de domínio. Para o que existe hoje: `pom.xml` e o código. O que nenhum deles cobre é **pergunta em aberto**: não preencha, pergunte.

Etapa de produto fechada em 2026-12-15 (v1.1, conflitos C1–C12 → ADR 010–027) e escopo redefinido em 2026-12-17 (v1.2, ADR 031, `docs/ESCOPO.md`). Se encontrar nova contradição, pare e pergunte; não escolha sozinho.

Documentos de engenharia derivados:

| Pergunta | Documento |
|---|---|
| O que o projeto é, o que entra e o que não entra (e por quê) | `docs/ESCOPO.md` |
| Índice, conflitos e lacunas dos requisitos | `docs/PRD.md` |
| Módulos, fluxo, transações, Kafka | `docs/ARCHITECTURE.md` |
| Esquema de banco | `docs/requirements/03-spec.md` §3 (até existirem migrations) |
| Contrato HTTP, erros, idempotência | `docs/API.md` (+ OpenAPI em `/v3/api-docs`) |
| O que proteger | `docs/SECURITY.md` |
| Como escrever código | `docs/CODE_STYLE.md` |
| Como provar que funciona | `docs/TESTING.md` |
| Por que foi decidido assim | `docs/DECISIONS.md` |
| Visão gráfica (módulos, Kafka, estados, sequências, ER, ledger) | `docs/DIAGRAMS.md` |
| Cenários de aceite por caso de uso | `docs/SCENARIOS.md` |
| Termos de domínio PT ↔ EN/código | `docs/GLOSSARY.md` |

## Grafo de conhecimento (graphify)

Se `graphify-out/graph.json` existir (local, fora do git), use-o antes de busca ampla: `graphify query "<pergunta>"`, `graphify path "A" "B"`, `graphify explain "X"`. Depois de alterar docs ou código relevantes, atualize com `/graphify . --update`.

## Regras inegociáveis

1. **Dinheiro é `long` em centavos** no Java e `BIGINT` no MySQL. Nunca `float`, `double` ou `BigDecimal` para valor monetário. R$ 10,50 = `1050L`. Percentual é basis point (10000 = 100%).
2. **Ledger é append-only.** Nunca `UPDATE`/`DELETE` em `ledger_entries`. Correção = lançamento compensatório com referência à transação de origem. Fatura `CLOSED` não é reescrita. Lançamentos seguem o plano de contas da spec §4.0; reserva de autorização e retenção de disputa **não** são lançamentos.
3. **Todo débito tem crédito.** Σ `DEBIT` = Σ `CREDIT` por `posting_id`; `posting_key` único impede lançamento duplicado; saldo consolidado bate com o ledger.
4. **Lock em ordem determinística:** ao travar mais de uma conta, ordenar `account_id ASC` antes de `SELECT ... FOR UPDATE`.
5. **Nada de I/O externo dentro de `@Transactional`.** HTTP para simuladores/SEFAZ/adquirente fica fora da transação de banco. `innodb_lock_wait_timeout = 3`.
6. **Mudança de estado + evento no mesmo commit** (Transactional Outbox). Nunca publicar no Kafka direto de dentro do caso de uso.
7. **Toda mutação é idempotente:** endpoint de escrita exige chave de idempotência; consumidor Kafka tolera duplicata e fora de ordem (transição inválida = ACK e descarta, sem efeito financeiro).
8. **Transição de estado só pelas máquinas da spec §2.** Transição não listada é erro.
9. **MyBatis com SQL explícito.** Sem JPA/Hibernate.
10. **Fiscal nunca bloqueia pagamento.** Falha da SEFAZ não reverte nem atrasa a transação financeira.
11. Segredo só em variável de ambiente; nunca logar segredo, token ou payload fiscal completo.
12. Implementação = código + teste. Nenhuma dependência nova no `pom.xml` sem justificar no PR.
13. **Isolamento de domínio e dependência para dentro (Clean Architecture pragmática):** `<módulo>/domain/` é 100% Java puro (zero imports de Spring, MyBatis, Kafka, Redis, Servlet ou Jackson). O fluxo de execução entra pela borda (`web/`, `kafka/`) → `service/` → `domain/` e volta, mas as dependências de código apontam só para dentro. Não criar interfaces passa-prato (`InputBoundary`, `OutputBoundary`, `Presenter`) nem DTOs duplicados quando `<módulo>/service/` já coordena o fluxo.
14. **Fronteiras de monólito modular (travadas por ArchUnit):** cada módulo (`accounting`, `payment`, `settlement`, `fiscal`) encapsula seus próprios `domain/`, `service/`, `repository/` e adaptadores `web/` e `kafka/` quando aplicável. Um módulo nunca importa `repository/` ou tipos internos de outro módulo; integra só por serviço público de módulo ou evento (`transactional_outbox` + Kafka). `simulator` nunca é dependência de domínio.

## Comandos

```bash
./mvnw test              # testes (gate obrigatório antes de pedir review)
./mvnw verify            # build completo
./mvnw spring-boot:run   # sobe em http://localhost:8080 (Swagger em /swagger-ui.html)
```

Sem linter/formatter configurado ainda; sem Docker Compose ainda (entra na Onda 1).

## Fluxo de trabalho

1. Ler a seção relevante da spec e os docs derivados.
2. **1 Feature Issue (fatia vertical ≤ 1 dia/sessão) = 1 ciclo spec-kit (`specs/00X-nome/`) = 1 PR:** `/speckit-specify` → `/speckit-clarify` → `/speckit-plan` → `/speckit-tasks`. Nunca abrir spec-kit para sub-tasks avulsas, nem juntar decisão arquitetural em aberto com implementação na mesma Issue (decisão pendente vira ADR antes do código). Toda Feature Issue explicita: RF/ADR/spec, escopo/não-escopo, risco e **qual o menor teste que falha** antes da feature.
   - Conflitos de `docs/PRD.md` que tocam a feature são resolvidos **antes** do plano, e a resolução vira ADR.
3. Implementar com commits locais pequenos (`/speckit-implement` + `tdd-gate`, RED antes do código, `review.md` junto à spec) **sem dar `git push` parcial durante o desenvolvimento**.
4. **Gate local antes de abrir/atualizar PR (1 PR = 1 passada no Actions):** rodar `./mvnw verify`, review independente local (`adr-compliance-checker`, `code-reviewer`, `security-review`, `database-optimizer`) e revisão humana em risco Crítico. Só fazer `git push` após tudo verde localmente, para evitar volta de PR e queima de CI. Não usar `/speckit-taskstoissues` (deprecated) nem skills de PostgreSQL/Linear/Enableurs.
5. Atualizar os docs afetados (tabela abaixo) e manter CI enxuto conforme `docs/TESTING.md`.

## Quando atualizar cada documento

| Mudança | Atualizar |
|---|---|
| Regra de domínio decidida/alterada | `docs/requirements/03-spec.md` + ADR em `docs/DECISIONS.md` |
| Conflito resolvido | remover de `docs/PRD.md`, registrar ADR |
| Módulo, fluxo, tópico Kafka | `docs/ARCHITECTURE.md` |
| Endpoint, payload, código de erro | `docs/API.md` |
| Dado sensível, endpoint de simulação | `docs/SECURITY.md` |
| Convenção de código / teste | `docs/CODE_STYLE.md` / `docs/TESTING.md` |
| Stack, como rodar | `README.md` |

## Pronto significa

- RF/seção da spec atendido e citado na spec da feature
- `./mvnw test` passa; invariantes de ledger cobertas por teste quando a feature mexe em dinheiro
- Regras inegociáveis respeitadas
- Nenhum arquivo fora do escopo alterado
- Docs atualizados
