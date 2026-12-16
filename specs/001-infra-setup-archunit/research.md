# Research — 001-infra-setup-archunit

Sem NEEDS CLARIFICATION restantes além dos Conflicts do plan.md (decisão do desenvolvedor).

## D1 — Dependências (justificativa para o PR, regra 12)

| Dependência | Versão | Por quê | Alternativa rejeitada |
|---|---|---|---|
| `mybatis-spring-boot-starter` | 4.1.0 (Central, 2026-12-16; não gerenciada pelo BOM) | ADR 001/regra 9: SQL explícito | JPA — proibido |
| `spring-boot-starter-flyway` + `flyway-mysql` | gerenciada (Boot 4.2.0) | Migrações versionadas (spec §3); Boot 4 exige o starter, não só `flyway-core` | Liquibase — não decidido em ADR |
| `mysql-connector-j` | gerenciada | Driver MySQL 8 | MariaDB driver — não é o alvo |
| `testcontainers-mysql`, `testcontainers-junit-jupiter`, `spring-boot-testcontainers` (test) | gerenciada (TC 2.0.x) | TESTING.md: integração sempre com banco real, nunca H2 | H2 — proibido |
| `archunit-junit5` (test) | 1.5.1 (não gerenciada) | ADR 029: fronteiras executáveis | Checagem por convenção/revisão — viola SC-001 |

Redis/Kafka (starters, Testcontainers) **não** entram: sem consumo nesta feature; entram com a feature que os usa.

## D2 — Imagens do compose

MySQL `mysql:8.0` (mínimo da spec; `--innodb-lock-wait-timeout=3`), Redis `redis:7.2`, Kafka `apache/kafka:3.7.2` (KRaft, single-node; fixar o patch mais recente existente ao implementar). Healthchecks: `mysqladmin ping`, `redis-cli ping`, `kafka-broker-api-versions.sh`. Portas e credenciais por `${VAR:-default}` (edge case de porta ocupada sem editar arquivo versionado).

## D3 — Perfis

Compose `profiles:` por serviço; um comando: `docker compose --profile dev up -d --wait`. Definição de `test`/`chaos`: ver Conflicts 2 e 3.

## D4 — ArchUnit

- `@AnalyzeClasses(packages="dev.pedrolucazx.aetherpay", importOptions=DoNotIncludeTests)` — só classes de produção.
- Regras com `.allowEmptyShould(true)` onde puder haver zero classe (módulos vazios), mais um teste-sentinela que falha se **nenhuma** classe do pacote raiz for analisada (edge case "não passar vacuamente").
- Módulo = 1º segmento após o pacote raiz; classe fora de `{accounting,payment,settlement,fiscal,infrastructure,simulator}` (exceto `AetherpayApplication`) = falha explícita.
- Regras: `domain` sem `org.springframework..`, `org.apache.ibatis..`/`org.mybatis..`, `org.apache.kafka..`, `com.fasterxml.jackson..`/`tools.jackson..` (Boot 4 usa Jackson 3), `jakarta.servlet..`, `org.springframework.data.redis..`/`io.lettuce..`; camadas (`web|kafka → service → repository → domain`, `service → domain`); sem import de `repository`/internals entre módulos; domínio não depende de `simulator`; `infrastructure` não importa módulo de domínio.
- RED: a suíte é escrita primeiro e rodada contra `application/` + `infrastructure/web/`; evidência colada no `review.md`.

## D5 — `@SpringBootTest` sem Docker

Com starter de datasource, `contextLoads` falha sem banco. SC-004/FR-011 exigem `./mvnw test` sem containers. Decisão: `src/test/resources/application.properties` exclui `DataSourceAutoConfiguration`, Flyway e MyBatis autoconfig para os testes unitários/slice; verificação com MySQL real é a tarefa de compat (Conflict 4), com Testcontainers, fora do caminho do `test` rápido se Docker ausente (`@Testcontainers(disabledWithoutDocker=true)`). `spring-boot:run` passa a exigir `compose --profile dev up` — documentar no README.

## D6 — CI

Gatilho `pull_request` (branches: main) + `workflow_dispatch`; `concurrency` cancel-in-progress por ref; `paths-ignore: docs/**, specs/**, *.md`; `actions/setup-java` com `cache: maven` (cobre `~/.m2`, sem `actions/cache` extra); `./mvnw -B verify`. Risco: se `main` exigir o check como obrigatório, PR só de docs fica "pendente" com `paths-ignore` — decidir no branch protection (fora do escopo; anotar no README/PR).
