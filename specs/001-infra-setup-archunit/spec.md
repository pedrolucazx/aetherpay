# Feature Specification: Setup de infraestrutura local, rename do pacote raiz e fronteiras arquiteturais travadas

**Feature Branch**: `001-infra-setup-archunit`

**Created**: 2026-12-16

**Status**: Draft

**Issue**: [#1](https://github.com/pedrolucazx/aetherpay/issues/1) — Onda 1 · módulo `infrastructure` · risco **Médio**

**Referências**: ADR 001, ADR 004, ADR 021, ADR 029; `docs/requirements/03-spec.md` §5.1; `docs/TESTING.md` (CI)

**Input**: User description: "https://github.com/pedrolucazx/aetherpay/issues/1"

## Clarifications

### Session 2026-12-16

- Q: Qual a direção de dependência de código permitida entre `service/` e `repository/` dentro de um módulo? → A: Segue o ADR 029 (Clean Architecture **pragmática**): `service/` depende diretamente dos Mappers MyBatis concretos de `repository/`, sem interface/porta; `repository/` só pode depender de `domain/` (nunca de `service/`, `web/` ou `kafka/`); `domain/` não depende de `repository/`. `docs/ARCHITECTURE.md` foi corrigido para remover a contradição.
- Q: CI com 1 ou 2 jobs? → A: 2 jobs agora (`test` → `integration`), seguindo `docs/TESTING.md`; FR-014 ajustado.
- Q: O que os perfis `test` e `chaos` contêm? → A: Os mesmos 3 serviços de `dev` (perfis só selecionam serviços; sem duplicação). Toxiproxy/simuladores em feature própria com ADR.
- Q: `web/`/`kafka/` podem usar tipos de `domain/`? Módulo A pode usar `domain/` de B? → A: `web`/`kafka` → `domain` do **próprio** módulo é permitido; `domain` de outro módulo continua bloqueado (A3). Shared kernel (ex.: `Money`) vira ADR quando uma feature precisar de fato.
- Q: Risco e tier? → A: Tratado como **Alto** (config compartilhada de build/CI + rename global): consult antes de aprovar o plano, implementação no tier heavy, review de integração depois. O implementador pode atualizar `AGENTS.md` (linha do pacote antigo).

## User Scenarios & Testing *(mandatory)*

Os "usuários" desta feature são as pessoas (e agentes de IA) que desenvolvem o AetherPay. O valor é uma base estável: ambiente local reproduzível, estrutura de pacotes definitiva e regras de arquitetura verificadas automaticamente, antes de qualquer código de domínio financeiro.

### User Story 1 - Fronteiras arquiteturais verificadas no build (Priority: P1)

Quem desenvolve roda o build normal e recebe falha imediata se uma classe de `domain/` depender de framework (Spring, MyBatis, Jackson, Servlet, Redis), se uma dependência apontar para fora, ou se um módulo importar `repository/` ou tipos internos de outro módulo.

**Why this priority**: É o gate de TDD da issue e a razão de existir da feature: sem regras executáveis, a Clean Architecture pragmática (ADR 029) vira convenção esquecida. É a menor fatia que entrega valor sozinha.

**Independent Test**: Rodar a suíte de arquitetura contra a estrutura antiga (`application/`, `infrastructure/web/`) e ver falhar (RED); após a reorganização, ver passar (GREEN). Introduzir uma violação deliberada (ex.: import de Spring em `domain/`) e ver o build falhar.

**Acceptance Scenarios**:

1. **Given** uma classe em `<módulo>/domain/` que importa Spring, MyBatis, Jackson, Servlet ou Redis, **When** o build de testes roda, **Then** falha apontando a classe e a regra violada.
2. **Given** um módulo que importa `repository/` ou tipo interno de outro módulo, **When** o build de testes roda, **Then** falha apontando o módulo infrator.
3. **Given** a estrutura final de pacotes sem violações, **When** o build de testes roda, **Then** a suíte de arquitetura passa.
4. **Given** a estrutura antiga (`application/`, `infrastructure/web/`), **When** a suíte roda antes da reorganização, **Then** falha (evidência RED).

---

### User Story 2 - Pacote raiz e módulos na estrutura definitiva (Priority: P1)

Todo o código existente passa a viver sob `dev.pedrolucazx.aetherpay`, organizado nos módulos `payment`, `accounting`, `settlement`, `fiscal`, `simulator` e `infrastructure`, com o `/health` existente funcionando no mesmo contrato.

**Why this priority**: É pré-requisito da Story 1 (as regras são escritas sobre o pacote definitivo) e de toda feature seguinte da Onda 1; adiar multiplica o custo do rename.

**Independent Test**: Build e testes existentes passam sob o novo pacote; `GET /health` responde igual a antes; não resta referência ao pacote antigo.

**Acceptance Scenarios**:

1. **Given** o código atual em `dev.pedrolucazx.payments`, **When** o rename é concluído, **Then** nenhuma classe, teste ou configuração referencia o pacote antigo.
2. **Given** a aplicação iniciada, **When** `GET /health` é chamado, **Then** a resposta e o status são idênticos aos de antes do rename.
3. **Given** o ADR 029, **When** o `/health` é reposicionado, **Then** ele fica em `infrastructure/` (transversal), não em módulo de negócio.

---

### User Story 3 - Infraestrutura local com um comando (Priority: P2)

Quem desenvolve sobe MySQL 8, Redis 7.2+ e Kafka 3.7+ (modo KRaft, sem ZooKeeper) com um único comando, escolhendo um perfil: `dev` (uso diário), `test` (suporte à suíte de integração) ou `chaos` (cenários de falha).

**Why this priority**: Nenhuma dependência de dados existe ainda, então não bloqueia as Stories 1–2; mas é necessária para a primeira feature com persistência/outbox.

**Independent Test**: Em máquina limpa com Docker, subir o perfil `dev` e verificar que os três serviços ficam saudáveis; derrubar e subir de novo sem estado residual inesperado.

**Acceptance Scenarios**:

1. **Given** Docker disponível, **When** o perfil `dev` é iniciado, **Then** MySQL, Redis e Kafka ficam saudáveis e acessíveis em portas locais documentadas.
2. **Given** perfis `test` e `chaos` declarados, **When** cada um é iniciado, **Then** sobe apenas o conjunto de serviços definido para ele.
3. **Given** credenciais e endpoints, **When** a configuração é inspecionada, **Then** segredos vêm de variáveis de ambiente (com valores default só para uso local) e nenhum segredo real está versionado.

---

### User Story 4 - CI enxuto, uma passada por PR (Priority: P2)

O repositório ganha um workflow que valida o PR uma única vez, sem desperdiçar minutos da conta gratuita: runs obsoletos são cancelados, só roda quando arquivos relevantes mudam e o cache de dependências é reaproveitado.

**Why this priority**: Protege o fluxo "1 PR = 1 passada no Actions" definido em `docs/TESTING.md`; depende de a Story 1–2 existirem para ter o que validar.

**Independent Test**: Abrir PR alterando código → workflow roda e executa o build completo; empurrar novo commit durante a execução → run anterior cancelado; PR só de documentação fora dos filtros → workflow não dispara.

**Acceptance Scenarios**:

1. **Given** um PR para `main` que altera código ou build, **When** o workflow dispara, **Then** executa o build completo (incluindo a suíte de arquitetura) e reporta status.
2. **Given** um run em andamento, **When** chega novo commit no mesmo PR, **Then** o run anterior é cancelado.
3. **Given** um PR que altera apenas arquivos fora dos filtros, **When** é aberto, **Then** o workflow não roda.
4. **Given** push em branch de feature sem PR, **When** ocorre, **Then** nenhum run é disparado.

---

### Edge Cases

- Portas locais já ocupadas (MySQL 3306, Redis 6379, Kafka 9092): conflito deve ser evitável por configuração, não exigir editar o arquivo versionado.
- Kafka/MySQL ainda inicializando quando o primeiro cliente conecta: serviços expõem verificação de saúde para dependências esperarem.
- Pacote de teste fora do pacote raiz ou classes sem módulo identificável: a suíte de arquitetura deve falhar ou reportar, não ignorar silenciosamente.
- Regra de `domain/` sem nenhuma classe ainda (módulos vazios): a regra não pode falhar por "nenhuma classe analisada" nem passar vacuamente sem aviso; o comportamento esperado é explícito.
- Módulo `simulator` importado por domínio: deve ser barrado (AGENTS.md regra 14).
- Execução do build sem Docker disponível: `./mvnw test` da suíte de arquitetura e unitários deve funcionar sem containers.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: O projeto MUST fornecer uma definição de ambiente local com MySQL 8 (`mysql:8.0`, `innodb_lock_wait_timeout=3` — AGENTS.md regra 5), Redis 7.2 (`redis:7.2`) e Kafka 3.7 em modo KRaft (`apache/kafka:3.7.2`), iniciável com um único comando. Dados de `dev` ficam em volumes nomeados; reset = `docker compose --profile dev down -v`.
- **FR-002**: O ambiente local MUST oferecer os perfis `dev`, `test` e `chaos`. Nesta feature os três perfis selecionam os **mesmos** 3 serviços (sem serviços duplicados por perfil); Toxiproxy/simuladores entram no `chaos` em feature própria, com ADR.
- **FR-003**: Cada serviço do ambiente local MUST ter verificação de saúde, e segredos/credenciais MUST vir de variáveis de ambiente, sem segredo real versionado: defaults são valores locais não secretos, `.env` fica no `.gitignore` e `.env.example` é versionado; o CI não imprime credenciais (AGENTS.md regra 11).
- **FR-004**: Todo o código e testes existentes MUST residir sob o pacote raiz `dev.pedrolucazx.aetherpay`; nenhuma referência a `dev.pedrolucazx.payments` MAY permanecer.
- **FR-005**: O código MUST ser organizado nos módulos `payment`, `accounting`, `settlement`, `fiscal`, `simulator` e `infrastructure`, seguindo `<módulo>/{domain,service,repository,web,kafka}` conforme ADR 029 (subpacotes só quando houver conteúdo). Módulo de uma classe = 1º segmento de pacote após `dev.pedrolucazx.aetherpay`; a única classe permitida na raiz é `AetherpayApplication`.
- **FR-006**: O endpoint `GET /health` MUST manter contrato e comportamento atuais (status e corpo, cobertos por `HealthControllerTest`/`HealthControllerWebTest` sem alteração de asserções), com controller em `infrastructure/web/` e `HealthService` em `infrastructure/service/`.
- **FR-007**: O build MUST incluir as dependências de persistência/migração, mapeamento SQL, testes com containers e verificação de arquitetura, cada uma justificada na descrição do PR (AGENTS.md regra 12) a partir da tabela D1 de `research.md`; Flyway/MyBatis/driver MySQL entram aqui por exigência da issue #1 e são exercitados pelo teste de compatibilidade (T022), mesmo sem código de domínio.
- **FR-008**: A suíte de arquitetura MUST falhar se qualquer classe em `<módulo>/domain/` depender de Spring, MyBatis, Kafka, Jackson (2 e 3), Servlet ou Redis/Lettuce (lista única: contrato A1).
- **FR-009**: A suíte de arquitetura MUST falhar se as dependências de código não apontarem apenas para dentro (borda `web/`/`kafka/` → `service/` → `domain/`; `service/` → `repository/` → `domain/`; `repository/` nunca depende de `service/`, `web/` ou `kafka/`; nada depende de `web/`/`kafka/`).
- **FR-010**: A suíte de arquitetura MUST falhar se um módulo importar tipos internos de outro módulo (internos = `repository/`, `domain/`, `web/`, `kafka/`; superfície pública = todo `<módulo>/service/`), se qualquer módulo de domínio ou `infrastructure` depender de `simulator`, e se `infrastructure` importar módulo de domínio.
- **FR-010a**: A suíte MUST falhar se nenhuma classe do pacote raiz for analisada ou se alguma classe ficar fora dos 6 módulos, ou se classe de módulo de negócio ficar fora de `{domain,service,repository,web,kafka}` (sentinela A6; `infrastructure` isento). Regras por camada usam `allowEmptyShould(true)` para módulos ainda vazios; o sentinela impede o passe vácuo global. Mensagem de falha MUST citar a classe e a regra (id A1–A6).
- **FR-011**: A suíte de arquitetura MUST executar como parte do `./mvnw test`, sem exigir containers.
- **FR-012**: A feature MUST registrar evidência RED (suíte rodando contra a estrutura antiga em `dev.pedrolucazx.payments` falha pelo sentinela A6, pois nada é analisado em `dev.pedrolucazx.aetherpay`) e GREEN (passando após a reorganização) no `review.md` da spec.
- **FR-013**: O repositório MUST ter um workflow de CI disparado apenas por `pull_request` para `main` e `workflow_dispatch`, com cancelamento de runs obsoletos, filtros de caminho (`paths-ignore: docs/**, specs/**, *.md`) e cache de dependências Maven. Consequência aceita: se o check virar obrigatório no branch protection, PR só de docs fica "pendente" (anotar no PR).
- **FR-014**: O workflow de CI MUST ter 2 jobs (`docs/TESTING.md`): `test` (`./mvnw test`: unitários + ArchUnit) e `integration` (`./mvnw verify`, com Testcontainers), este com `needs: test`.
- **FR-015**: Esta feature MUST NOT introduzir regras de domínio financeiro, endpoints de negócio, consumidores Kafka nem simuladores de caos.
- **FR-016**: Os documentos afetados (`README.md` para stack/como rodar; `docs/ARCHITECTURE.md`/`docs/TESTING.md` se a estrutura ou o CI divergirem) MUST ser atualizados.

### Key Entities

Nenhuma entidade de domínio é criada. Conceitos estruturais:

- **Módulo**: unidade do monólito modular (`payment`, `accounting`, `settlement`, `fiscal`, `simulator`, `infrastructure`) com camadas internas próprias.
- **Regra de arquitetura**: verificação executável de uma fronteira (pureza de `domain/`, direção de dependência, isolamento entre módulos).
- **Perfil de ambiente**: conjunto nomeado de serviços locais (`dev`, `test`, `chaos`).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100% das violações deliberadas de fronteira — uma por regra: A1 (Spring em `domain/`), A2 (`repository` → `service`), A3 (`service` → `repository`/`domain` de outro módulo), A4 (domínio → `simulator`), A5 (`infrastructure` → módulo de domínio) — são detectadas pelo build local.
- **SC-002**: Uma pessoa com Docker instalado sobe o ambiente `dev` completo e saudável com um comando em até 5 minutos na primeira vez (imagens já baixadas: até 2 minutos), medido na máquina de desenvolvimento do autor e registrado em `review.md`.
- **SC-003**: Zero referências ao pacote antigo nos arquivos versionados (`git grep`, excluindo `specs/` e o histórico de `docs/DECISIONS.md`) após a feature, e `GET /health` com resposta idêntica à anterior.
- **SC-004**: O build de testes unitários e de arquitetura roda sem Docker e conclui em até 2 minutos na máquina de desenvolvimento do autor (tempo registrado em `review.md`).
- **SC-005**: Um PR típico consome exatamente uma execução de CI concluída por head commit (runs cancelados por `concurrency` e disparos manuais de `workflow_dispatch` não contam; verificável só no 1º PR) e PRs só de documentação fora dos filtros consomem zero.
- **SC-006**: Todos os critérios de aceite da issue #1 estão marcados com evidência no `review.md` antes de abrir o PR; os critérios de `BIGINT` em centavos e idempotência são marcados "N/A — sem código de dinheiro/mutação nesta feature", não como aprovados.
- **SC-007**: O teste de compatibilidade `DatasourceCompatibilityIT` executa de fato (failsafe `Tests run: 1, Skipped: 0`); skip por falta de Docker = não verificado, e falha = ADR antes de seguir.

## Assumptions

- Com datasource/Flyway no classpath, `./mvnw spring-boot:run` passa a exigir `docker compose --profile dev up -d --wait` (README documenta); os testes unitários excluem essas autoconfigs e seguem sem Docker.

- Quem desenvolve tem Docker e Docker Compose instalados; ambiente de CI é GitHub Actions em conta Free.
- A versão exata de cada imagem/dependência é decisão do plano, respeitando mínimos da spec (Redis 7.2+, Kafka 3.7+, MySQL 8.0).
- O perfil `chaos` nesta feature só declara o conjunto de serviços; os simuladores em si ficam para outra feature.
- Migrações de banco e schema real não entram aqui (Flyway é adicionado como dependência, sem migrations de domínio).
- Pacotes de módulo ficam vazios/mínimos agora; ArchUnit é configurado para não falhar por ausência de classes, e as regras passam a valer conforme o código chega.
- Critérios da issue sobre "centavos em `BIGINT`" e "idempotência padronizada" não têm código nesta feature (sem domínio financeiro); são verificados nas features seguintes e aqui apenas não podem ser violados.
- Risco Médio: review independente local e gate `./mvnw verify` antes do push; sem revisão humana obrigatória (não toca ledger/saldo/idempotência).
