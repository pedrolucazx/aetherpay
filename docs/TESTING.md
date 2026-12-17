# Testes

Critério de sucesso do PRD §3: **0 lançamentos duplicados, 0 saldos negativos indevidos, 0 transições inválidas**, inclusive sob concorrência.

## Comandos

```bash
./mvnw test                                   # suíte inteira
./mvnw test -Dtest=HealthControllerWebTest    # uma classe
./mvnw verify                                 # build + testes
```

## Tipos de teste

| Tipo | Como | Para quê |
|---|---|---|
| Unitário | JUnit puro, sem Spring | Máquinas de estado, split, cálculo de capacidade, regras de domínio |
| Fatia web | `@WebMvcTest` + `MockMvc` | Contrato HTTP, validação, mapeamento de erro (já existe: `HealthControllerWebTest`) |
| Integração | `@SpringBootTest` + **Testcontainers** (MySQL 8, Redis, Kafka) | Mappers MyBatis, locks, outbox, consumidores. Nunca H2 nem mock de mapper: lock e isolamento do InnoDB precisam do banco real |
| Concorrência | N threads com `ExecutorService` + `CountDownLatch` sobre o mesmo saldo/transação | Dupla autorização, estornos paralelos, deadlock por ordem de lock |
| Arquitetura (ArchUnit) | Regras de importação sobre as classes compiladas, no `./mvnw test`, sem Spring nem Docker | `<módulo>/domain/` sem framework; sem import cross-module de `repository/` ou internals; `simulator/` fora do domínio (ADR 029) |
| Carga | JMeter ou Gatling (Onda 4) | Integridade sob estresse |

## Testes obrigatórios por tema

- **Split:** para cada V e lista de percentuais, `Σ cotas == V` e `0 ≤ resíduo < N` (teste parametrizado com muitos valores, incluindo 1 centavo e primos).
- **Máquina de estados:** toda transição não listada na spec §2 é rejeitada.
- **Ledger:** após cada cenário, `Σ DEBIT == Σ CREDIT` e saldo consolidado == soma do ledger. Nenhum `UPDATE` em `ledger_entries`.
- **Idempotência:** mesma chave 2× = 1 efeito; mesma chave com payload diferente = erro.
- **Consumidor Kafka:** evento duplicado e fora de ordem não gera segundo lançamento.
- **Estorno:** soma dos parciais nunca excede o capturado, inclusive em paralelo.
- **Fiscal:** SEFAZ fora não altera o estado financeiro; esgotou retentativas → DLQ.

## Regras

- Toda mudança de comportamento vem com teste que falha sem ela.
- Um teste por critério de aceite da spec da feature.
- Teste espelha o pacote de `src/main`.

## Definition of Done

- `./mvnw test` passa
- Critérios de aceite cobertos
- Testes de arquitetura (ArchUnit) passam: isolamento de `<módulo>/domain/`, nenhum import cross-module entre `repository/`/internals e nenhum import de `simulator/`
- Feature que mexe em dinheiro tem teste de invariante de ledger e de concorrência
- Nenhum teste desabilitado sem justificativa no PR

## CI (GitHub Actions — conta Free, sem desperdício)

- `pedrolucazx/aetherpay` é **público**: runners Linux padrão (`ubuntu-latest`) têm minutos ilimitados no GitHub Actions, além de **CodeQL**, **Dependabot** e **Branch Protection** sem custo.
- **Revisão automática no PR (configurada em 2026-12-16; CodeRabbit removido em 2026-12-17, só revisava repositório com 10+ estrelas no plano gratuito):** CodeQL *default setup* (`java-kotlin`, suíte padrão, ligado nas configurações do repo); Dependabot semanal para Maven e GitHub Actions (`.github/dependabot.yml`), com actions fixadas por SHA.
- **Revisão por IA e análise estática (configuradas em 2026-12-17):**
  - **Sem revisor de IA automático por enquanto.** Copilot code review entrou no ruleset e foi retirado no mesmo dia: no Copilot Student ele recusou o PR #26 por falta de cota, mesmo no esforço Lite e com créditos sobrando. Gemini Code Assist só existe hoje na versão enterprise, que exige Google Cloud com cobrança. A revisão independente continua sendo a local (`AGENTS.md`, passo 4).
  - **SonarQube Cloud** (org `pedrolucazx`, projeto `pedrolucazx_aetherpay`, plano Free, Automatic Analysis desligada porque Java precisa dos binários): roda no job `integration` depois do `verify`, com cobertura do JaCoCo (`target/site/jacoco/jacoco.xml`, surefire e failsafe juntos). Autentica por **secretless analysis** (OIDC, `SonarSource/sonarqube-auth-action`, `id-token: write`), então não existe `SONAR_TOKEN` guardado. PR de Dependabot ou de fork não recebe OIDC e pula a análise. O quality gate aparece como check, mas **não** é obrigatório no ruleset.
- O limite mensal de **500 MB de storage** (Artifacts/Packages) segue ativo na conta Free: não subir relatórios/artifacts pesados a cada push e usar apenas cache enxuto do Maven (`actions/cache` em `~/.m2/repository`).
- **Regras obrigatórias do workflow (a criar na Onda 1, evitando o desperdício visto no `aprova`):**
  - `concurrency: { group: ci-${{ github.ref }}, cancel-in-progress: true }` para cancelar runs obsoletos imediatamente.
  - Disparar em `pull_request` (alvo `main`), `push` **só na `main`** e `workflow_dispatch`: não disparar `push` em branches de feature (o dev commita quantas vezes quiser localmente e só dispara CI no `git push` para o PR). O push na `main` existe só para o SonarQube Cloud ter a análise de referência com que o PR é comparado. No merge, `changes` compara com `github.event.before`, então merge só de docs também não roda Maven.
  - PR só de `docs/**`, `specs/**` ou `*.md` não roda Maven nem Docker: o job `changes` detecta isso e `test`/`integration` ficam *skipped*, que conta como sucesso no check obrigatório. **Não** usar `paths-ignore` no workflow: com `test` obrigatório na `main`, um workflow que não dispara deixa o PR pendente para sempre (aconteceu no PR #24).
  - Separar job rápido (`./mvnw test` unitário + ArchUnit, ~1 min) do job de integração (`Testcontainers` / `./mvnw verify`), mantendo tudo validado localmente **antes** de abrir o PR para mirar em **1 run verde por PR** (mesmo se o repo passar a privado no futuro sob teto de `2.000 min/mês` com arredondamento por minuto inteiro por job).
