# Review — 001-infra-setup-archunit

## Decisões

Decisões vinculantes já tomadas em 2026-12-16 (`spec.md` §Clarifications e `tasks.md` §Decisões):

1. O CI terá dois jobs sequenciais: `test` (`./mvnw test`) e `integration` (`./mvnw verify`, com `needs: test`).
2. Os perfis Compose `dev`, `test` e `chaos` selecionam os mesmos três serviços (`mysql`, `redis`, `kafka`), sem variantes duplicadas nem portas específicas por perfil. Testes automatizados com banco usam Testcontainers; o perfil `test` é apenas infraestrutura manual. Toxiproxy/simuladores ficam para outra feature e exigem ADR.
3. Se a compatibilidade entre `mybatis-spring-boot-starter` 4.1.0 e Spring Boot 4.2.0 falhar no teste com MySQL real, a implementação para e uma ADR é necessária antes de continuar; nenhuma biblioteca será trocada unilateralmente.
4. `web/` e `kafka/` podem depender de `domain/` do próprio módulo. Dependência de `domain/` entre módulos é bloqueada; um shared kernel só poderá existir por ADR.
5. Dentro do módulo, `service/` usa os mappers concretos de `repository/`; `repository/` depende somente de `domain/`, conforme ADR 029 e `docs/ARCHITECTURE.md`.
6. A superfície pública entre módulos é `<módulo>/service/`; acesso a `repository/`, `domain/`, `web/` ou `kafka/` de outro módulo é proibido.
7. `AGENTS.md` pode ser atualizado para refletir o novo pacote raiz.

## Justificativa de dependências (regra 12)

Fonte: `research.md` D1.

| Dependência | Versão | Justificativa | Alternativa rejeitada |
|---|---|---|---|
| `mybatis-spring-boot-starter` | 4.1.0 | ADR 001/006 e regra 9: SQL explícito com MyBatis; compatibilidade exercitada por `DatasourceCompatibilityIT` | JPA, proibido |
| `spring-boot-starter-flyway` + `flyway-mysql` | gerenciada pelo Boot 4.2.0 | Migrações versionadas previstas na spec §3; Boot 4 exige o starter e o módulo MySQL | Liquibase, não decidido em ADR |
| `mysql-connector-j` | gerenciada | Driver do banco-alvo MySQL 8 | Driver MariaDB, fora do alvo |
| `testcontainers-mysql`, `testcontainers-junit-jupiter`, `spring-boot-testcontainers` (test) | gerenciadas | Integração com MySQL real, nunca H2, conforme `docs/TESTING.md` | H2, proibido |
| `archunit-junit5` (test) | 1.5.1 | ADR 029: fronteiras arquiteturais executáveis no `./mvnw test` | Convenção/revisão manual, não atende SC-001 |
| `maven-failsafe-plugin` | gerenciada pelo parent | Executa `*IT` em `integration-test`/`verify`, separando testes com Docker do ciclo rápido | Rodar Testcontainers no Surefire, que quebraria `./mvnw test` sem Docker |

Starters de Redis/Kafka não entram: esta feature não os consome.

## Evidência TDD

| Task / critério | Teste | Comando | RED (1–3 linhas da saída) | GREEN |
|---|---|---|---|---|
| T001/T002 — decisões, dependências e ignores | Sem RED: configuração de build/documentação sem comportamento novo; checkpoint de compilação exigido | `./mvnw -q compile` | N/A | `BUILD SUCCESS` (saída silenciosa, exit 0) |
| T003/T004 — contexto e slices sem Docker (FR-011) | `AetherpayApplicationTests` + suíte unitária | `./mvnw test` | `Tests run: 3, Failures: 0, Errors: 1, Skipped: 0`; `AetherpayApplicationTests.contextLoads`: `Failed to determine a suitable driver class` | `Tests run: 3, Failures: 0, Errors: 0, Skipped: 0`; `BUILD SUCCESS` |
| T005–T016 — A1–A6 e rename (FR-004–FR-012) | `ArchitectureRulesTest` e suíte completa | `./mvnw test -Dtest=ArchitectureRulesTest`; `./mvnw test` | `Tests run: 6, Failures: 1, Errors: 0, Skipped: 0`; `ArchitectureRulesTest.A6_ROOT_AND_MODULE_SENTINEL`: `A6: nenhuma classe analisada em dev.pedrolucazx.aetherpay` | Mesmo alvo: `Tests run: 6, Failures: 0, Errors: 0`; suíte: `Tests run: 9, Failures: 0, Errors: 0`; `BUILD SUCCESS`, 5,43 s |
| T017 — violações deliberadas A1–A5 (SC-001) | Uma classe temporária por regra, removida após cada execução | `./mvnw test -Dtest=ArchitectureRulesTest` | A1: `Tmp` anotada com `@Service`; A2: `PaymentRepository.paymentService`; A3: 2 violações (`settlementRepository` e `settlementType`); A4: `PaymentType.simulatorProbe`; A5: `InfrastructureProbe.paymentService` | Após cada reversão: `Tests run: 6, Failures: 0, Errors: 0`; `BUILD SUCCESS` |
| T018–T021 — Compose (US3) | Verificação operacional dos três serviços | `docker compose --profile <perfil> up -d --wait` | Sem RED: criação de configuração operacional; validação é o healthcheck real | `dev`, `test`, `chaos`: 3 serviços `healthy` (tempos abaixo) |
| T022 — MyBatis/Boot/Flyway com MySQL real (SC-007) | `DatasourceCompatibilityIT` | `./mvnw verify` | Sem RED prévio possível: teste novo de compatibilidade, escrito antes de qualquer ajuste e passou na 1ª execução (nenhuma correção necessária) | Failsafe: `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` |
| T023/T024 — CI (US4) | Inspeção do YAML e `actionlint`, se disponível | `actionlint .github/workflows/ci.yml` | Sem RED: workflow declarativo; execução real dos gatilhos só é possível no PR | `actionlint` não instalado; inspeção manual + `yaml.safe_load` (ver abaixo) |
| T025–T027 — documentação | Sem RED: documentação sem comportamento executável | Inspeção e `git grep` | N/A | README, ARCHITECTURE e ADR 030 atualizados; `git grep` do pacote antigo vazio fora de ADRs/specs |
| T028/T029 — aceite e gate final | Quickstart + suíte completa | `./mvnw verify` | N/A | `BUILD SUCCESS`; surefire `Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`; failsafe `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` |

## Validações e limitações

### Compose (T021, SC-002)

Máquina local, imagens já em cache (tempos de `up -d --wait` até os 3 serviços `healthy`; pull a frio não medido):

| Perfil | Tempo | Resultado |
|---|---|---|
| `dev` | 16 s | mysql, redis, kafka `healthy`; `down -v` removeu rede e volumes |
| `test` | 10 s | idem |
| `chaos` | 10 s | idem |

Conflito de porta: `MYSQL_PORT=3307 docker compose --profile dev up -d --wait` → mysql em `0.0.0.0:3307->3306`, redis 6379 e kafka 9092 inalterados. Não havia processo local em 3306/6379/9092, então o teste prova só o remapeamento por env, não a colisão real. `docker compose config -q` ok; os 3 serviços carregam `profiles: [dev, test, chaos]`; `down -v` não deixou volumes.

### DatasourceCompatibilityIT (T022, SC-007)

`./mvnw -B verify` (`Total time: 20,2 s`), failsafe:

```
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 12.85 s -- in dev.pedrolucazx.aetherpay.infrastructure.DatasourceCompatibilityIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

MyBatis 4.1.0 × Boot 4.2.0 sobem com MySQL 8.0 real; Flyway: `Successfully validated 0 migrations`, `No migrations found` (esperado, `db/migration` sem `V*`). Surefire: `Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`.

### CI (T023/T024)

`actionlint` não está instalado; revisão manual do YAML contra `contracts/ci-workflow.md` + `yaml.safe_load` (chaves `pull_request`, `workflow_dispatch`; jobs `test`, `integration`):

- Sem `push`; `pull_request` em `main` com `paths-ignore: docs/**, specs/**, '*.md'` → PR só de docs não dispara.
- `concurrency: ci-${{ github.ref }}` com `cancel-in-progress: true` → novo push cancela o run anterior.
- `permissions: contents: read`; Temurin 21 com `cache: maven`; sem artifacts; `integration` com `needs: test`.
- Execução real dos gatilhos só é observável no PR. Nota para a descrição do PR: com branch protection exigindo check, PR só de docs fica com o check "pendente" por causa de `paths-ignore`. `*.md` cobre só a raiz (`docs/**` cobre o resto).

### Quickstart (T028, SC-006)

1. `./mvnw test`: verde sem Docker (9 testes).
2. `grep -rn "dev.pedrolucazx.payments" . --exclude-dir={.git,target,graphify-out,.specify,specs}` → só `docs/DECISIONS.md` (histórico) e `.idea/` (IDE, fora do git). Com `dev` de pé e `./mvnw spring-boot:run`: `curl localhost:8080/health` → `{"service":"aetherpay","status":"UP"}`.
3. Compose `dev`/`test`/`chaos`: ver tabela acima.
4. `./mvnw verify`: verde.
5. CI: inspeção do YAML (sem PR real ainda).

### Critérios de aceite da issue #1

- [x] Regras de negócio e invariantes financeiras sem perda de centavos (`BIGINT`): N/A — sem código de dinheiro/mutação nesta feature.
- [x] `domain/` pura e fronteiras de módulo pelo ArchUnit: `ArchitectureRulesTest` A1–A6 verde (T016) e violações deliberadas A1–A5 derrubam o build (T017).
- [x] Idempotência e tratamento de erro padronizados: N/A — sem código de dinheiro/mutação nesta feature.
- [x] Validação local completa verde antes do PR: `./mvnw verify` verde, com `DatasourceCompatibilityIT` executado (`Skipped: 0`).
- [x] Ciclo Spec-Kit/revisão independente pré-PR: 3 reviews independentes (opus) — `code-reviewer` (correção/ADR), `pr-test-analyzer` (testes), `silent-failure-hunter` (segurança/config/integração); achados corrigidos em `449002d`..`1147fe4` (seção "Achados da revisão independente"); SF-6 adiado. Re-check do tier forte: mutation test das regras A1–A6 (10 mutações; a única sobrevivente — `web` → `repository` — ganhou fixture `a2b`) e `./mvnw clean verify` sem `.env`/`MYSQL_*` verde (surefire 22, failsafe 1, `Skipped: 0`). Nada enviado com `git push`.

Desvio de nome: a issue cita `docker-compose.yml`; o arquivo é `compose.yaml` (nome canônico do Compose v2, conforme plan/contrato).

## Achados da revisão independente

Corrigidos em 2026-12-16 (commits locais, sem push). SF-6 (fixar actions por SHA) **corrigido**: checkout v4.4.0 e setup-java v4.9.1 fixados por SHA; Dependabot (PR de tooling de review) mantém atualizado. Antes: adiado até existir Dependabot para manter os SHAs atualizados.

| ID | Correção | Teste que prova |
|---|---|---|
| TA-1 (alto) + TA-2 | A1–A5 viraram permanentes: regras extraídas para `ArchitectureRules(root)` e fixtures `architecture/fixtures/{a1..a5}` violam uma regra cada; `ClassFileImporter` + `.check()` deve lançar com o id (`A1:`…`A5:`). A6 "fora dos módulos" coberto por fixture `a6a/common/X` e por predicado sobre `...aetherpay.common.X`. `DoNotIncludeTests` mantém fixtures fora da análise real. | `ArchitectureRulesFixturesTest` (`a1_…`–`a5_…`, `a6_fails_for_class_outside_known_modules`, `a6_predicates_on_names`, `fixtures_are_excluded_from_main_analysis`) |
| CR-1 | A6 também exige que classe de módulo de negócio esteja em `{domain,service,repository,web,kafka}` (`infrastructure` isenta). | `a6_fails_for_business_class_outside_layers` (fixture `payment/PaymentFacade`) |
| CR-2 | Todos os padrões ancorados em `ROOT_PACKAGE` (`root.<módulo>..`, `root.*.<camada>..`). Durante a correção surgiu um bug: `service` estava na lista de internos da A3 (contrato permite `service` entre módulos); RED com `ok/payment/service/PaymentService` → `settlement.service`, corrigido. | `nested_package_named_like_a_module_is_not_that_module` (fixtures `ok/…`, incl. `settlement/service/payment`) |
| TA-4 / SF-1 | `disabledWithoutDocker` removido: sem Docker o `verify` falha. | `DatasourceCompatibilityIT` (sem skip) |
| TA-3 | Migração só de teste `db/it-migration/V1__probe.sql` (`spring.flyway.locations` no IT), `ProbeMapper` com `@Select`; asserta `applied()` com 1 item em `SUCCESS` e o valor lido pelo mapper. | `DatasourceCompatibilityIT` |
| TA-6 / SF-3 | Container com `--innodb-lock-wait-timeout=3`; asserta `SELECT @@innodb_lock_wait_timeout = 3`. Mutação para 50 → `expected: 3 but was: 50`. | `DatasourceCompatibilityIT` |
| SF-2 | Portas do compose em `127.0.0.1:${…}`; advertised listener do Kafka em `127.0.0.1:${KAFKA_PORT}`; contrato atualizado. Conferido com `docker compose ps` (`127.0.0.1:3306->3306`, idem redis/kafka). | `docker compose --profile dev up -d --wait` (3 `healthy`) |
| SF-4 / SF-5 | `spring.datasource.password=${MYSQL_PASSWORD}` sem default; `spring.config.import=optional:file:.env[.properties]`. `./mvnw test` e `verify` passam sem `.env`; `spring-boot:run` com `.env` + compose `dev` sobe e `/health` responde `UP`. README/quickstart exigem `cp .env.example .env`. | `AetherpayApplicationTests.mainConfigHasNoPasswordDefaultAndImportsOptionalDotEnv` (RED: valor era `${MYSQL_PASSWORD:aetherpay-local}`) |
| TA-5 | `application.properties` de teste renomeado para `application-test.properties`; perfil `test` via surefire `systemPropertyVariables` (failsafe/IT usa só a config principal); linhas duplicadas do springdoc removidas. | `AetherpayApplicationTests.mainConfigIsLoadedAlongsideTestProfile` (RED: `spring.flyway.locations` era `null`) |

Nota: a evidência da tabela TDD acima (T022, `Tests run: 1`, "Flyway: No migrations found") descreve o IT original; o IT atual aplica 1 migração de teste.

