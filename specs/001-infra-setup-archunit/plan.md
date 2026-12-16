# Implementation Plan: Setup de infraestrutura local, rename do pacote raiz e fronteiras arquiteturais travadas

**Branch**: `001-infra-setup-archunit` | **Date**: 2026-12-16 | **Spec**: [spec.md](spec.md)

## Summary

Três entregas num PR (risco Médio): (1) rename `dev.pedrolucazx.payments` → `dev.pedrolucazx.aetherpay` com a estrutura `<módulo>/{domain,service,repository,web,kafka}` (ADR 021/029); (2) suíte ArchUnit no `./mvnw test`, sem Spring/Docker, escrita RED contra a estrutura antiga e GREEN após a reorganização; (3) `compose.yaml` (MySQL 8.0, Redis 7.2, Kafka 3.7 KRaft, perfis `dev|test|chaos`) e workflow de CI enxuto. Nenhuma regra de domínio, endpoint de negócio, consumer ou simulador (FR-015).

## Technical Context

**Language/Version**: Java 21, Spring Boot 4.2.0 (Web MVC) — ADR 001, `pom.xml`
**Primary Dependencies (novas, FR-007; versões em [research.md](research.md))**: `mybatis-spring-boot-starter` 4.1.0, `spring-boot-starter-flyway` + `flyway-mysql`, `mysql-connector-j`, `testcontainers-mysql` + `testcontainers-junit-jupiter` + `spring-boot-testcontainers` (test), `archunit-junit5` 1.5.1 (test). **Não** entram: starters de Redis/Kafka (sem uso nesta feature).
**Storage**: MySQL 8.0 InnoDB (só infra; sem migrations de domínio, sem schema)
**Testing**: JUnit 5 + ArchUnit (unit, sem Docker); `@WebMvcTest` existente; `@SpringBootTest` sem datasource (ver D5 em research)
**Target Platform**: Linux server / Docker Compose local; CI GitHub Actions `ubuntu-latest`
**Project Type**: web-service, monólito modular único deployable
**Performance Goals**: `./mvnw test` ≤ 2 min sem Docker (SC-004); ambiente `dev` saudável ≤ 5 min / 2 min com imagens (SC-002)
**Constraints**: sem segredo versionado (regra 11); `innodb_lock_wait_timeout=3` no MySQL local; 1 PR = 1 run de CI
**Scale/Scope**: 7 classes Java existentes movidas; ~6 pacotes de módulo; 1 compose; 1 workflow

## Constitution Check

Fonte: `.specify/memory/constitution.md` v1.1.0 → `AGENTS.md` regras inegociáveis + decisões vinculantes (`docs/ARCHITECTURE.md`; `docs/DESIGN_SYSTEM.md` **não existe** → sem restrição de design, nada inventado).

| Regra | Status |
|---|---|
| 1–4, 6–8, 10 (dinheiro, ledger, lock, outbox, estados, fiscal) | N/A — sem domínio financeiro (FR-015) |
| 5 `innodb_lock_wait_timeout=3` | Aplicado no MySQL do compose |
| 7 idempotência | N/A (sem endpoint de escrita) |
| 9 MyBatis, sem JPA | OK — só starter MyBatis |
| 11 segredo só em env | OK — `${VAR:-default-local}` no compose; `.env` no `.gitignore` |
| 12 dependência justificada | OK — tabela em research.md D1 vira texto do PR |
| 13 domain puro / dependência para dentro | OK — é o que a suíte ArchUnit trava |
| 14 fronteiras de módulo | OK — idem |
| Decisões vinculantes (ARCHITECTURE.md) | OK, com 4 itens em **Conflicts** abaixo |

Re-check pós-design: sem violação nova. Risco **Alto** (decisão do dev em 2026-12-16) (config de build/CI e rename; não toca ledger/saldo/idempotência).

## Conflicts / Decisões pendentes para o desenvolvedor

**Resolvidos pelo desenvolvedor em 2026-12-16** (ver spec §Clarifications): (1) 2 jobs agora; (2)/(3) `test` e `chaos` = mesmos 3 serviços de `dev`, sem duplicação; (4) mantém-se: se a compat falhar, parar e abrir ADR. Texto original abaixo para histórico.

1. **CI: 1 job vs 2 jobs.** `docs/TESTING.md` (CI) manda separar job rápido (`./mvnw test`, ~1 min) do job de integração (`verify`); spec FR-014 manda um build completo `./mvnw verify`. Hoje não há teste de integração. *Default provisório*: um único job `./mvnw verify` (cumpre FR-014 e 1 run/PR); dividir em 2 jobs quando a 1ª integração com Testcontainers entrar. **Pergunta:** aceita adiar a divisão, ou TESTING.md prevalece já?
2. **Perfil `chaos`: quais serviços?** Spec: "só declara o conjunto"; nenhum doc define. Toxiproxy (ou similar) seria imagem/padrão nova, que `ARCHITECTURE.md` não lista. *Default provisório*: `chaos` = mesmos 3 serviços do `dev` com `restart: unless-stopped` e portas próprias; nada novo. **Pergunta:** definir conjunto (ADR) ou manter o default?
3. **Perfil `test`: papel.** Integração usa Testcontainers (TESTING.md), que sobe os próprios containers. *Default provisório*: `test` = 3 serviços efêmeros (`tmpfs`, sem volume, portas alternativas) para rodar a suíte contra infra "de verdade" localmente/manual. **Pergunta:** confirmar.
4. **Compatibilidade MyBatis × Boot 4.2** (`ARCHITECTURE.md` §Compatibilidade): `mybatis-spring-boot-starter` 4.1.0 declara Boot 4.1. Não verificável sem build; tarefa de verificação (T de compat: starter presente + `@SpringBootTest` com datasource real via Testcontainers uma vez, local). Se falhar → ADR antes de seguir (não escolher outra lib sozinho).

## Project Structure

### Documentation (this feature)

```text
specs/001-infra-setup-archunit/
├── plan.md  research.md  data-model.md  quickstart.md
├── contracts/{compose-profiles,archunit-rules,ci-workflow}.md
└── tasks.md   # /speckit-tasks (não criado aqui)
```

### Source Code (repository root)

```text
compose.yaml                      # novo; .env.example (sem segredo real)
.github/workflows/ci.yml          # novo
pom.xml                           # + dependências (D1)
src/main/java/dev/pedrolucazx/aetherpay/
├── AetherpayApplication.java
├── infrastructure/
│   ├── service/HealthService.java        # era application/
│   └── web/{HealthController,HealthResponse}.java
├── accounting/ payment/ settlement/ fiscal/ simulator/   # pacotes só quando houver classe 
src/main/resources/application.properties # + datasource/flyway via env
src/test/java/dev/pedrolucazx/aetherpay/
├── AetherpayApplicationTests.java
├── architecture/ArchitectureRulesTest.java  # nova suíte
└── infrastructure/web/{HealthControllerTest,HealthControllerWebTest}.java
README.md, docs/ARCHITECTURE.md (estado atual), docs/TESTING.md (CI, se divergir)
```

**Structure Decision**: estrutura de ARCHITECTURE.md/spec §5.1 sem desvio. `HealthService` vai para `infrastructure/service/` (ARCHITECTURE só cita `infrastructure/web/`; `application/` deixa de existir). Pacotes de módulo de negócio vazios não existem no filesystem (subpacotes só com conteúdo, FR-005); a suíte descobre módulos por convenção de nome, não por existência de classes (D4).

## Complexity Tracking

Sem violações; nenhuma justificativa necessária.
