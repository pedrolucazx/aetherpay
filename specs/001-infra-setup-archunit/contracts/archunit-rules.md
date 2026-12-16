# Contrato: regras ArchUnit (`architecture/ArchitectureRulesTest`)

| # | Regra | FR |
|---|---|---|
| A1 | `..{módulo}.domain..` não depende de Spring, MyBatis, Kafka, Redis/Lettuce, Jackson 2/3, Servlet | FR-008 |
| A2 | Camadas: `web`/`kafka` → `service` → `repository` → `domain`; `web`/`kafka` → `domain` do próprio módulo permitido; `service` → `domain`; `repository` não depende de `service`/`web`/`kafka`; ninguém depende de `web`/`kafka` | FR-009 |
| A3 | Módulo A não acessa `repository`/`domain`/`web`/`kafka` de B; `service` de B é permitido (integração só por serviço público ou evento) | FR-010 |
| A4 | Nenhum módulo de domínio nem `infrastructure` depende de `simulator` | FR-010 |
| A5 | `infrastructure` não importa módulo de domínio | ARCHITECTURE.md |
| A6 | Sentinela: ≥1 classe analisada; toda classe pertence a módulo conhecido; toda classe de módulo de negócio (`payment`, `accounting`, `settlement`, `fiscal`, `simulator`) vive em `{domain,service,repository,web,kafka}` (`infrastructure` isento) | edge cases |

"Serviço público do módulo" = classes em `<módulo>/service` (A3 permite `service` de outro módulo; bloqueia `repository`, `domain` e `web`/`kafka`). Decidido (2026-12-16): `domain` de outro módulo (ex.: `Money`) continua bloqueado; shared kernel vira ADR quando uma feature precisar de fato, nunca exceção silenciosa.

Todos os padrões de pacote são ancorados no pacote raiz (`<raiz>.<módulo>..`, `<raiz>.*.<camada>..`): `settlement.service.payment` não conta como módulo `payment`. As regras são parametrizadas pela raiz (`ArchitectureRules`) e provadas por fixtures permanentes em `architecture/fixtures/` (`ArchitectureRulesFixturesTest`); `DoNotIncludeTests` as mantém fora da análise real.
