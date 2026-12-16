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
| T018–T021 — Compose (US3) | Verificação operacional dos três serviços | `docker compose --profile <perfil> up -d --wait` | Sem RED: criação de configuração operacional; validação é o healthcheck real | Pendente |
| T022 — MyBatis/Boot/Flyway com MySQL real (SC-007) | `DatasourceCompatibilityIT` | `./mvnw verify` | Pendente: escrever e executar o IT antes de qualquer correção de compatibilidade | Pendente |
| T023/T024 — CI (US4) | Inspeção do YAML e `actionlint`, se disponível | `actionlint .github/workflows/ci.yml` | Sem RED: workflow declarativo; execução real dos gatilhos só é possível no PR | Pendente |
| T025–T027 — documentação | Sem RED: documentação sem comportamento executável | Inspeção e `git grep` | N/A | Pendente |
| T028/T029 — aceite e gate final | Quickstart + suíte completa | `./mvnw verify` | N/A | Pendente |

## Validações e limitações

Pendentes.
