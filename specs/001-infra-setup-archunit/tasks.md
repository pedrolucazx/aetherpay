# Tasks: Setup de infraestrutura local, rename do pacote raiz e fronteiras arquiteturais travadas

**Input**: `specs/001-infra-setup-archunit/` (plan.md, spec.md, research.md, data-model.md, contracts/, quickstart.md)
**Risco**: Alto (config compartilhada de build/CI + rename global). **Tests**: solicitados (FR-011/FR-012: RED → GREEN com evidência em `review.md`; use `tdd-gate`).
**Gate final**: `./mvnw verify` verde localmente antes de qualquer `git push` (1 PR = 1 run de CI).

## Format: `- [ ] [ID] [P?] [Story] Descrição com caminho`

- **[P]**: arquivos diferentes, sem dependência de tarefa incompleta.
- Raiz Java: `src/main/java/dev/pedrolucazx/aetherpay/` (**NOVA**), `src/test/java/dev/pedrolucazx/aetherpay/`. Antigo: `.../payments/`.

## Decisões (resolvidas em 2026-12-16, spec §Clarifications)

(1) CI em **2 jobs** `test` → `integration`; (2)/(3) `test` e `chaos` = **mesmos 3 serviços** de `dev`, sem duplicação; (4) compat MyBatis × Boot 4.2 (T022) — se falhar, **parar e abrir ADR**; `web`/`kafka` podem usar `domain` do próprio módulo, `domain` de outro módulo bloqueado; `AGENTS.md` pode ser atualizado.

---

## Phase 1: Setup

- [X] T001 Ler `plan.md`, `contracts/archunit-rules.md` e `docs/ARCHITECTURE.md` (§módulos/camadas) e copiar as decisões já tomadas (spec §Clarifications) para `specs/001-infra-setup-archunit/review.md` (seção "Decisões").
- [X] T002 Adicionar em `pom.xml` as dependências de `research.md` D1: `mybatis-spring-boot-starter` 4.1.0, `spring-boot-starter-flyway`, `flyway-mysql`, `mysql-connector-j`, e (test) `testcontainers-mysql`, `testcontainers-junit-jupiter`, `spring-boot-testcontainers`, `archunit-junit5` 1.5.1, e o plugin `maven-failsafe-plugin` (goals `integration-test` + `verify`, versão gerida pelo parent do Boot) para que `*IT` rode no `verify`. **Não** adicionar starters de Redis/Kafka. Anotar a justificativa de cada uma (tabela D1) em `review.md` para virar texto do PR (regra 12).

**Checkpoint**: `./mvnw -q compile` ainda compila (ainda sem datasource ativo nos testes — tratado em T003).

---

## Phase 2: Foundational (bloqueia todas as stories)

- [X] T003 Criar `src/test/resources/application.properties` com `spring.autoconfigure.exclude` para as autoconfigs de DataSource, Flyway e MyBatis (D5) usando os **FQNs reais do Boot 4.2** (pacotes mudaram no Boot 4, ex.: `org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration`, `org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration`; confirmar com `jar tf` no `~/.m2` antes de escrever) e `org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration`. Copiar as props do springdoc do `main` se necessário (o arquivo de teste sombreia o do main), para `AetherpayApplicationTests.contextLoads` e `@WebMvcTest` passarem sem Docker. Validar: `./mvnw test` verde (rename ainda não feito).
- [X] T004 [P] Em `src/main/resources/application.properties` adicionar `spring.datasource.url/username/password` via `${MYSQL_*:default-local}` e `spring.flyway.locations=classpath:db/migration` (diretório vazio, sem `V*`). Sem segredo real (regra 11).

**Checkpoint**: build verde com as novas dependências, sem Docker.

---

## Phase 3: User Story 1 — Fronteiras arquiteturais verificadas no build (P1) 🎯 MVP

**Goal**: build falha em violação de pureza de `domain/`, direção de dependência, isolamento entre módulos e dependência de `simulator`.
**Independent Test**: suíte falha (RED) contra estrutura antiga; passa (GREEN) após US2; violação deliberada derruba o build.

> Escrever primeiro e **ver falhar** (RED). Pacote analisado: `dev.pedrolucazx.aetherpay`; contra o código ainda em `payments/` nenhuma classe é analisada → A6 (sentinela) falha = evidência RED.

- [X] T005 [US1] Criar `src/test/java/dev/pedrolucazx/aetherpay/architecture/ArchitectureRulesTest.java` com `@AnalyzeClasses(packages="dev.pedrolucazx.aetherpay", importOptions=ImportOption.DoNotIncludeTests.class)` e constante com os módulos `{accounting,payment,settlement,fiscal,infrastructure,simulator}` (D4). Módulo = 1º segmento após o pacote raiz.
- [X] T006 [US1] Mesmo arquivo: regra **A1** — por módulo, `..{módulo}.domain..` não depende de `org.springframework..`, `org.apache.ibatis..`, `org.mybatis..`, `org.apache.kafka..`, `com.fasterxml.jackson..`, `tools.jackson..`, `jakarta.servlet..`, `org.springframework.data.redis..`, `io.lettuce..`. Usar `.allowEmptyShould(true)`.
- [X] T007 [US1] Mesmo arquivo: regra **A2** — `layeredArchitecture().consideringOnlyDependenciesInLayers()` com `web|kafka → service → repository → domain` e `service → domain`; `web`/`kafka` → `domain` do próprio módulo permitido; `repository` não acessa `service/web/kafka`; ninguém acessa `web/kafka` (`allowEmptyShould(true)`).
- [X] T008 [US1] Mesmo arquivo: regras **A3** (módulo A não acessa `repository`/`domain`/`web`/`kafka` de B; `service` de B permitido; `domain` de outro módulo bloqueado — shared kernel só via ADR), **A4** (nenhum módulo de domínio nem `infrastructure` depende de `..simulator..`) e **A5** (`infrastructure` não importa módulo de domínio).
- [X] T009 [US1] Mesmo arquivo: **A6** sentinela — falha se 0 classes do pacote raiz forem analisadas e se alguma classe (exceto `AetherpayApplication`) ficar fora dos 6 módulos conhecidos, listando as classes.
- [X] T010 [US1] Rodar `./mvnw test -Dtest=ArchitectureRulesTest`; **confirmar falha** (A6) e colar o output relevante (≤ 20 linhas) em `specs/001-infra-setup-archunit/review.md` como evidência **RED** (FR-012). Se passar, a suíte está vácua: corrigir antes de seguir.

**Checkpoint**: RED registrado. Prosseguir para US2 (que leva a suíte a GREEN).

---

## Phase 4: User Story 2 — Pacote raiz e módulos na estrutura definitiva (P1)

**Goal**: todo o código sob `dev.pedrolucazx.aetherpay`, `/health` em `infrastructure/`, contrato idêntico.
**Independent Test**: `grep` sem `dev.pedrolucazx.payments`; `GET /health` igual; `ArchitectureRulesTest` verde.

- [X] T011 [US2] Mover `src/main/java/dev/pedrolucazx/payments/AetherpayApplication.java` → `src/main/java/dev/pedrolucazx/aetherpay/AetherpayApplication.java` (via `git mv`) e trocar `package` para `dev.pedrolucazx.aetherpay`.
- [X] T012 [P] [US2] `git mv` de `HealthController.java` e `HealthResponse.java` para `src/main/java/dev/pedrolucazx/aetherpay/infrastructure/web/`; atualizar `package` e imports.
- [X] T013 [P] [US2] `git mv` de `application/HealthService.java` → `src/main/java/dev/pedrolucazx/aetherpay/infrastructure/service/HealthService.java`; atualizar `package` e imports (`application/` deixa de existir).
- [X] T014 [P] [US2] `git mv` dos testes para `src/test/java/dev/pedrolucazx/aetherpay/`: `AetherpayApplicationTests.java`, `infrastructure/web/HealthControllerTest.java`, `infrastructure/web/HealthControllerWebTest.java`; atualizar `package`/imports/referências a `HealthService`.
- [X] T015 [US2] Remover diretórios vazios `.../payments/`; checar `pom.xml`, `application.properties` e `README.md` por `dev.pedrolucazx.payments`; atualizar `AGENTS.md` (linha "o código atual ainda está em `dev.pedrolucazx.payments`") para o estado novo. `git grep -n "dev.pedrolucazx.payments" -- . ':!specs' ':!docs/DECISIONS.md'` deve voltar vazio (SC-003; menções históricas em ADRs ficam). Pacotes de módulo de negócio **não** são criados vazios (FR-005, subpacotes só com conteúdo).
- [X] T016 [US2] Rodar `./mvnw test` (sem Docker); **tudo verde**, incluindo `ArchitectureRulesTest` → colar evidência **GREEN** em `review.md` (FR-012). Confirmar manualmente que `GET /health` mantém status e corpo (teste `HealthControllerWebTest` cobre).
- [X] T017 [US2] Violação deliberada (não commitar): criar `payment/domain/Tmp.java` com `import org.springframework.stereotype.Service;` → `./mvnw test` falha apontando classe e regra A1 (SC-001); reverter. Repetir para A2 (`payment/repository` importando `payment.service`), A3 (`payment/service` importando `settlement.repository` e `settlement.domain`), A4 (domínio importando `simulator`) e A5 (`infrastructure` importando `payment.service`). Registrar resultado em `review.md`.

**Checkpoint**: US1 + US2 completas — MVP entregável (`./mvnw test` sem Docker).

---

## Phase 5: User Story 3 — Infraestrutura local com um comando (P2)

**Goal**: `docker compose --profile dev up -d --wait` sobe MySQL 8, Redis 7.2, Kafka 3.7 KRaft saudáveis.
**Independent Test**: três serviços `healthy`; `down -v` limpa estado.

- [ ] T018 [P] [US3] Criar `.env.example` na raiz com `MYSQL_PORT`, `REDIS_PORT`, `KAFKA_PORT`, `MYSQL_ROOT_PASSWORD`, `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PASSWORD` com valores locais não secretos; garantir `.env` no `.gitignore` (adicionar se ausente).
- [ ] T019 [US3] Criar `compose.yaml` conforme `contracts/compose-profiles.md`: serviço `mysql` (`mysql:8.0`, `--innodb-lock-wait-timeout=3 --character-set-server=utf8mb4`, healthcheck `mysqladmin ping`, porta `${MYSQL_PORT:-3306}`), `redis` (`redis:7.2`, healthcheck `redis-cli ping`, `${REDIS_PORT:-6379}`), `kafka` (`apache/kafka:3.7.2`, KRaft single-node, healthcheck `kafka-broker-api-versions.sh`, `${KAFKA_PORT:-9092}`). Segredos só via `${VAR:-default-local}`. Perfil `dev` nos 3 serviços.
- [ ] T020 [US3] Em `compose.yaml` declarar `profiles: [dev, test, chaos]` em cada um dos 3 serviços (mesmos serviços, sem variantes `*-test`/`*-chaos`, sem portas por perfil). Sem Toxiproxy nem simulador (FR-015).
- [ ] T021 [US3] Validar: `docker compose --profile dev up -d --wait` → 3 `healthy`; `down -v`; repetir `test` e `chaos`; testar conflito de porta com `MYSQL_PORT=3307`. Registrar tempos (SC-002) em `review.md`. Se Docker indisponível, registrar como limitação, não como aprovado.
- [ ] T022 [US3] Teste local `@SpringBootTest` com MySQL real via Testcontainers (`@Testcontainers(disabledWithoutDocker = true)`, em `src/test/java/dev/pedrolucazx/aetherpay/infrastructure/DatasourceCompatibilityIT.java`) que prove: contexto sobe com `mybatis-spring-boot-starter` 4.1.0 + Boot 4.2 e Flyway valida `classpath:db/migration` vazio. O IT **reativa** DataSource/Flyway/MyBatis sobrescrevendo a exclusão de T003 (`@SpringBootTest(properties = "spring.autoconfigure.exclude=")`) e usa `@ServiceConnection`. Executar com Docker via `./mvnw verify`. **Se falhar → parar e abrir ADR**; não trocar de biblioteca sozinho. Sufixo `IT` roda pelo failsafe no `verify` (T002), não no `test`. Em `review.md`, colar o resumo do failsafe com `Tests run: 1, Skipped: 0` para `DatasourceCompatibilityIT`; **skip = não verificado**, nunca aprovado.

---

## Phase 6: User Story 4 — CI enxuto, uma passada por PR (P2)

**Goal**: 1 run por PR, cancelamento de obsoletos, filtro de paths, cache Maven.
**Independent Test**: PR de código → 1 run; novo push cancela o anterior; PR só de docs → nenhum run.

- [ ] T023 [US4] Criar `.github/workflows/ci.yml` conforme `contracts/ci-workflow.md`: `on: pull_request` (branches `main`, `paths-ignore: docs/**, specs/**, *.md`) + `workflow_dispatch`; **sem `push`**; `concurrency: group: ci-${{ github.ref }}, cancel-in-progress: true`; `permissions: contents: read`; job `test` (`./mvnw -B test`) e job `integration` (`needs: test`, `./mvnw -B verify`), ambos em `ubuntu-latest` com `actions/setup-java` (temurin 21, `cache: maven`). Sem artifacts. Fixar actions por versão major.
- [ ] T024 [US4] Validar sintaxe localmente (`actionlint` se disponível; senão revisão manual) e confirmar os 4 cenários de aceite por inspeção do YAML; nota sobre branch protection × `paths-ignore` (check obrigatório fica "pendente" em PR só de docs) vai para a descrição do PR.

---

## Phase 7: Polish & Cross-Cutting

- [ ] T025 [P] Atualizar `README.md`: stack/como rodar (`docker compose --profile dev up -d --wait` antes de `spring-boot:run`, `cp .env.example .env`, `./mvnw test` roda sem Docker).
- [ ] T026 [P] Atualizar `docs/ARCHITECTURE.md` (estado atual: `HealthService` em `infrastructure/service/`, `application/` removido) (FR-016). `docs/TESTING.md` já prevê 2 jobs: só ajustar se o YAML final divergir.
- [ ] T027 [P] Registrar ADR 030 em `docs/DECISIONS.md` com as decisões de 2026-12-16 (perfis compose = mesmos serviços; `web`/`kafka` → `domain` do próprio módulo; `domain` cruzado bloqueado até ADR de shared kernel; `service` → `repository` concreto) e remover o item de `docs/PRD.md` se existir (AGENTS.md: conflito resolvido vira ADR).
- [ ] T028 Rodar o `quickstart.md` passos 1–4 e marcar cada critério de aceite da issue #1 com evidência em `review.md` (SC-006).
- [ ] T029 Gate local: `./mvnw verify` verde; depois reviews independentes por agentes que não escreveram o código: `adr-compliance-checker`, `code-reviewer`, `security-review` (compose/CI), `pr-test-analyzer`, `silent-failure-hunter`, e review de integração (risco Alto) com reviewer de tier diferente do implementador; consult do tier forte antes de declarar pronto. Corrigir achados, `/graphify . --update`. **Só então** `git push`.

---

## Dependencies & Execution Order

- Phase 1 → Phase 2 → US1 (RED) → US2 (GREEN) → US3 / US4 (independentes entre si, ambos dependem só de Phase 2; CI depende de US1+US2 para ter o que validar) → Polish.
- **US1 antes de US2 é deliberado**: o RED precisa existir contra a estrutura antiga (FR-012).
- T005–T009 editam o mesmo arquivo → sequenciais. T012/T013/T014 são [P] (arquivos distintos) mas só após T011.
- T018 [P] com T019 não: T019 usa as variáveis de T018.
- T025/T026/T027 [P] entre si.

## Parallel Example

```text
# Após T011:
T012  mover HealthController/HealthResponse
T013  mover HealthService
T014  mover testes

# Após GREEN (T016), em paralelo por pessoa/agente:
Fase 5 (compose)   |   Fase 6 (ci.yml)
```

## Implementation Strategy

1. **MVP = Phase 1–4** (US1 + US2): rename + ArchUnit com RED/GREEN, sem Docker. Já destrava as features seguintes.
2. Depois US3 (compose + T022) e US4 (CI), em qualquer ordem.
3. Commits locais pequenos por tarefa/grupo; sem push parcial; gate T029 antes do único push.
