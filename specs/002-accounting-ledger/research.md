# Research — 002 accounting-ledger

Decisão · Racional · Alternativas. Sem `NEEDS CLARIFICATION`; itens que dependem do desenvolvedor estão em `plan.md` → Conflicts.

## D1 — Zero dependência nova

- **Decisão**: usar só o que o `pom.xml` já tem (MyBatis 4.1.0, Flyway, MySQL, Testcontainers, ArchUnit, SpringDoc). Compatibilidade MyBatis × Boot 4.2 já provada por `DatasourceCompatibilityIT` (feature 001).
- **Racional**: regra 12 e instrução vinculante do desenvolvedor. Tudo que a feature precisa (SQL explícito, migration, trigger, `ProblemDetail`) é plataforma.
- **Alternativas**: `spring-boot-starter-validation` (rejeitado, Conflicts #2); jOOQ/JPA (proibido, regra 9).

## D2 — Sem `Money` Value Object

- **Decisão**: `long ...Cents` direto; `Math.addExact`/`subtractExact` em todo cálculo de saldo (overflow vira `AMOUNT_OVERFLOW`, nunca silencioso).
- **Racional**: `CODE_STYLE.md` manda `long` com sufixo `Cents`; um VO de um campo não protege nada além do que o construtor de `Leg` já valida (valor > 0). "Sem abstração especulativa."
- **Alternativas**: `Money` record (`ARCHITECTURE.md` o cita como exemplo de DDD tático; fica para quando houver conversão/arredondamento, que é do split, outra feature).

## D3 — Aplicação do sentido e invariantes (domínio)

`Balance.apply(kind, status, side, amountCents, operation)`:

| Tipo | DEBIT | CREDIT | Barreira |
|---|---|---|---|
| `CHECKING` | `available -= v` | `available += v` | `available >= 0` |
| `MERCHANT` | `available -= v` | `available += v` | pode ficar `< 0` só se `operation ∈ {CHARGEBACK_CLAWBACK, CHARGEBACK_FEE, REFUND}` (Conflicts #5) |
| `SYSTEM` | `available -= v` | `available += v` | sem barreira |
| `CREDIT_CARD` | `credit_used += v` | `credit_used -= v` | `credit_used + credit_reserved <= credit_limit` e `credit_used >= 0` |

- `balance_after_cents` por perna = `available_balance` pós-perna (ou `credit_used` no cartão). Várias pernas na mesma conta são aplicadas **na ordem das pernas**, cada uma vendo o saldo da anterior; as invariantes valem a cada perna (uma perna intermediária que viola aborta, mesmo que a soma final fosse válida: determinístico e simples).
- Status: Conflicts #6.
- `Posting`: ≥ 2 pernas, cada `amountCents > 0`, `legKey` único no lançamento, `eventId`/`legKey` no padrão `[A-Za-z0-9._-]+` (sem `:`/espaços, garante separação unívoca e evita PAD SPACE de `posting_key = eventId + ":" + legKey`), sentido e operação não nulos (`INVALID_POSTING`, nunca `NullPointerException`), Σ `DEBIT` = Σ `CREDIT` (com `addExact`), origem exatamente uma de `transactionId`/`pixReceiptId`, `description` não vazia.
- **Alternativa rejeitada**: validar saldo só no `CHECK` do banco. `CHECKING >= 0` depende de `kind` (precisaria de join), então a barreira de saldo é do domínio; o banco tem os `CHECK`s que não dependem de outra tabela (data-model).

## D4 — Lock ordenado, em tabela única

- **Decisão**: `findKindAndStatusByIds(ids)` lê `kind`/`status` **sem lock** em `accounts` antes de travar saldos (conta ausente → `ACCOUNT_NOT_FOUND` sem tocar `balance_records`); em seguida `lockBalancesForUpdate(ids)` lê só `balance_records` (`WHERE account_id IN (...) ORDER BY account_id ASC FOR UPDATE`), igual à spec §5.2. O serviço ordena e deduplica os ids antes de chamar e confere `locked.size() == ids.size()`; faltar saldo com conta existente é inconsistência interna (`IllegalStateException`, log `error`, 5xx), não `ACCOUNT_NOT_FOUND`.
- **Racional**: no InnoDB, `FOR UPDATE` trava as linhas na ordem em que o plano de acesso as visita, **não** na ordem do `ORDER BY` se houver filesort. Em tabela única com range na PK a visita é ascendente. Um `JOIN` com `accounts` poderia reordenar a visita e reabrir deadlock. `kind` é imutável e `status` só muda por API futura; a leitura sem lock anterior é aceita como risco residual até existir transição de status concorrente.
- **Alternativas**: `JOIN ... FOR UPDATE OF b` (frágil ao otimizador); um `SELECT ... FOR UPDATE` por conta em loop (mais round-trips, mesma ordem; só se o `IN` provar problema no IT).
- Escrita do saldo: `UPDATE balance_records SET ..., version = version + 1 WHERE account_id = ? AND version = ?`; `rows != 1` → erro interno (não deveria ocorrer com o lock; é a checagem adicional de `ARCHITECTURE.md`).

## D5 — Idempotência do lançamento sem gap lock (ADR 034)

Ordem dentro do `@Transactional` (REQUIRED) de `PostingService.post`:

1. Validar `Posting` no domínio (sem tocar no banco).
2. Ler `kind`/`status` sem lock (`ACCOUNT_NOT_FOUND` sem tocar saldos); faltar conta/registro de saldo depois é anomalia interna.
3. `lockBalancesForUpdate` (ordenado ASC, deduplicado) → serializa lançamentos sobre as mesmas contas.
4. **Pré-checagem sem lock**: `SELECT` simples (leitura consistente, sem `FOR UPDATE`/`FOR SHARE`) das `posting_key` pedidas. Se todas são visíveis, **não tenta o `INSERT`** e vai à classificação (passo 7); se só algumas são visíveis, `POSTING_KEY_CONFLICT` direto, sem leitura travante (cada lançamento é commitado atômico, então a chave ausente não pertence ao original); isso vale mesmo que saldo/status já não permitissem o lançamento.
5. Aplicar as pernas em memória (`Balance.apply`) dentro de `try/catch (AccountingException)`: se a regra de saldo/limite/status falhar com chaves ainda não visíveis, consultar as `posting_key` com `FOR UPDATE` (passo 7) e, se existirem, devolver `duplicate = true`; senão relançar o erro original (`resolveExisting(..., mustResolve=false)`).
6. `INSERT` multi-linha das pernas (INSERT-first quando nenhuma chave era visível). `DuplicateKeyException` (o MySQL reverte só a instrução, não a transação): classificar apenas se a constraint for `ledger_entries.posting_key` (`DuplicateKeyConstraints.isOn`); duplicata em `entry_uuid` ou outra constraint é logada e relançada sem tradução, com causa. Em `posting_key`, ir ao passo 7.
7. **Classificação** (todas as chaves pedidas visíveis, ou vindo de `DuplicateKeyException`/falha de regra: `FOR UPDATE` nas `posting_key`; só `REC_NOT_GAP` quando todas existem):
   - **todas** as chaves pedidas existem, com o mesmo `posting_id` não nulo, `leg_count` de cada linha igual ao nº de pernas pedidas (gravado em toda perna; o original não tem pernas além das pedidas) e mesmo conteúdo (conta, sentido, valor, operação, origem, descrição) → `PostingResult(duplicate = true)` com o original, **zero efeito** nos saldos; não há leitura por `posting_id` (`FOR SHARE` em `idx_ledger_posting` pegaria next-key/gap lock até o commit do chamador);
   - qualquer outra combinação (subconjunto, perna faltante/extra, `posting_id` misto, conteúdo divergente) → `POSTING_KEY_CONFLICT` com `cause` encadeada quando veio do banco (FR-011);
   - nenhum registro visível após o lock, vindo de `DuplicateKeyException` ou de chave que a pré-checagem viu → erro interno (`IllegalStateException`, log `error`), nunca duplicata.
8. Só se o insert passou: conferir linhas afetadas (`== entries.size()`) e `UPDATE` dos saldos (`rows == 1`). Anomalias de contagem viram `IllegalStateException` logada, nunca duplicata/`ACCOUNT_NOT_FOUND`.

- **Tetos verificados (MySQL 8.0, sessões cruas e `PostingReplayLockIT`)**: (a) duplicata verdadeiramente concorrente, não visível no snapshot `REPEATABLE READ` do chamador, ainda chega ao `INSERT`; a instrução revertida deixa lock X no supremum de `PRIMARY`, X,GAP em `entry_uuid` e S (next-key) na `posting_key` duplicada (bloqueia também inserts no gap antes dela) até o chamador commitar, serializando novos inserts do ledger nesse intervalo. Duas requisições idênticas simultâneas sempre caem aqui (snapshot tomado antes de esperar o lock de saldo). (b) Falha de regra de negócio com chaves não visíveis: a leitura travante do passo 5 pega gap lock até o rollback. Aceito: toda `AccountingException` da porta marca a transação do chamador como rollback-only; o chamador não pode continuar na mesma transação (ex.: `payment` grava DECLINED em transação própria). Caracterizado por `PostingServiceIT.erroDeNegocioMarcaTransacaoDoChamadorComoRollbackOnly` (`UnexpectedRollbackException`).
- **Rejeitado**: leitura travante das `posting_key` antes do insert. Chave inexistente no índice UNIQUE pega **gap lock**; gap locks são compatíveis entre si, então dois lançamentos novos em contas disjuntas (chaves no mesmo gap, quase sempre o supremum num ledger pequeno) travam o gap e bloqueiam o insert um do outro → deadlock. Isolamento por método não resolve: o chamador (`payment`, regra 6) abre a transação e o REQUIRED ignora o isolamento interno.
- **Rejeitado**: `INSERT IGNORE`/`ON DUPLICATE KEY` (esconde divergência de conteúdo); READ COMMITTED no datasource (decisão de projeto todo).
- Erros de lock (`CannotAcquireLockException`, timeout 3 s) **não são engolidos**: sobem ao chamador (teste `PostingServiceIT.lockWaitTimeoutNaoEVistoComoDuplicata`). O mesmo vale para anomalias internas: não viram erro de domínio.
- Causas encadeadas (`AccountingException(code, message, cause)`) e log `error` nas anomalias internas/duplicatas inesperadas preservam diagnóstico sem vazar SQL na resposta.
- Prova: T017(c) contas disjuntas com chaves novas; T042 replay após saldo insuficiente/bloqueio, subset de 4 pernas, snapshot REPEATABLE READ antigo, timeout de lock e divergência concorrente.

## D6 — Append-only no banco (FR-013) e seus tetos

- **Decisão**: `V2` cria `ledger_entries_no_update` (`BEFORE UPDATE`) e `ledger_entries_no_delete` (`BEFORE DELETE`), cada um **uma instrução** `SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = ...`. Sem `BEGIN ... END`, logo sem `DELIMITER` no Flyway.
- **Riscos verificáveis**: (a) criar trigger com binlog ligado exige `SUPER` ou `log_bin_trust_function_creators=1` (ERRO 1419) para usuário não-root; o `compose.yaml` usa `MYSQL_USER` e leva `--log-bin-trust-function-creators=1`; `SchemaConstraintsIT` migra um banco novo via Flyway como usuário `aetherpay` (não-root) e confere os dois triggers. (b) Flyway com `flyway-mysql` aceita a instrução única. (c) `compose.yaml` fixa `--default-time-zone=+00:00` e `--collation-server=utf8mb4_bin`; além disso a aplicação fixa a sessão com `spring.datasource.hikari.connection-init-sql=SET time_zone = '+00:00'`. O IT do MySQL roda o servidor em `--default-time-zone=-03:00` e `SchemaConstraintsIT` confere `@@global.time_zone = -03:00`, `@@session.time_zone = +00:00` (Hikari) e collation `utf8mb4_bin`, provando que o `createdAt` UTC não depende do TZ do servidor nem do host da JVM. `SchemaConstraintsIT` também confere tipos `VARCHAR(64)` e flags do Compose/`application.properties`.
- **Tetos conhecidos (documentar no ADR 034)**: `TRUNCATE` e `DROP TABLE` não disparam trigger; quem tem `DROP/ALTER` ou `TRIGGER` pode removê-lo. Mitigação fora desta feature: usuário da aplicação sem `UPDATE/DELETE/TRUNCATE` em `ledger_entries` (privilégio). O `GRANT` fica de fora porque o Compose usa um único usuário; registrar como pendência de hardening, não fingir cobertura.
- **Efeito em teste**: ver plan (Armadilhas). `INSERT` continua livre.

## D7 — Seed das contas `SYSTEM` via migration

- **Decisão**: `V3__seed_system_accounts.sql` insere 5 `accounts` (`external_id = 'SYSTEM:<CODE>'`, `kind='SYSTEM'`, `system_code`, `owner_external_id` NULL) e as 5 linhas de `balance_records` zeradas.
- **Racional**: "repetível sem duplicar" (FR-002) já é garantia do versionamento do Flyway (roda uma vez) e do `UNIQUE (system_code)`. Sem `ApplicationRunner`, sem código a testar além de um IT que conta as 5 contas. O `IT` roda `flyway.migrate()` num banco novo, cobrindo o cenário "banco novo".
- **Alternativas**: `ApplicationRunner` com `INSERT IGNORE` (código novo e corrida entre instâncias); `R__` repeatable migration (reexecuta por checksum, útil só se o seed mudar).
- `external_id` de cliente com prefixo `SYSTEM:` colide por `UNIQUE` → 409 normal; o charset do `external_id` aceita `:`.

## D8 — Mapeamento MyBatis de objetos de domínio Java puro

- **Decisão**: mapper XML com `resultMap` explícito (constructor/`<arg>` ou `<id>`/`<result>`) para os objetos de domínio; `mybatis.configuration.map-underscore-to-camel-case=true` (CODE_STYLE; **ainda não está** no `application.properties`) e `mybatis.mapper-locations=classpath:mappers/**/*.xml`. Enums por nome (`EnumTypeHandler` padrão casa com `ENUM` do MySQL); tempo como `java.time.Instant`/`LocalDateTime` conforme o IT provar.
- **Risco**: records/construtores imutáveis no MyBatis dependem de `-parameters` (o parent do Boot ativa) ou de `<arg name=...>`; usar `resultMap` explícito remove a dependência de magia. Validado por `AccountServiceIT`/`PostingServiceIT` contra MySQL real, não por mock.
- `AccountMapper`/`BalanceMapper`/`LedgerMapper` com `@Mapper` em `repository/` (o scan do Boot os acha, como o `ProbeMapper`).

## D9 — `POST /accounts` idempotente por `external_id` (ADR 032)

- **Decisão**: dentro de `@Transactional`: `INSERT accounts` + `INSERT balance_records`; `DuplicateKeyException` em `external_id` → ler a conta existente e comparar `(kind, ownerExternalId, creditLimitCents, closingDay, dueDay)`: igual → devolve a existente (`200`); diferente → `EXTERNAL_ID_CONFLICT` (`409`). Criação nova → `201`.
- **Racional**: cumpre a regra 7 até o filtro da Onda 2 (ADR 009) sem tabela nova. A corrida de dois `POST` iguais: um insere, o outro cai no `UNIQUE` e relê; o commit do primeiro já é visível porque o `DuplicateKeyException` só retorna após o lock de índice ser liberado. **Decisão validada no IT**: a releitura no `DuplicateKeyException` usa `FOR SHARE` (`findByExternalIdForShare`/`findByAccountIdForShare`), leitura corrente que enxerga o commit mesmo se o chamador já tiver snapshot REPEATABLE READ antigo na transação externa; sem isso, um `create` idempotente dentro de transação com leitura prévia devolveria `409` em vez da conta existente. `DuplicateKeyException` só é classificada como `EXTERNAL_ID_CONFLICT` se a constraint for `accounts.external_id`; conta/saldo ausente após duplicata, `INSERT` com contagem divergente e anomalias de saldo viram `IllegalStateException` logada com `cause` (erro interno/5xx), nunca `ACCOUNT_NOT_FOUND`/`EXTERNAL_ID_CONFLICT`; o conflito real encadeia a `DuplicateKeyException` como causa. Corrida com payloads divergentes no `AccountServiceIT` cobre 1 criada + 1 existente do payload vencedor + N-2 conflitos.
- **Alternativas**: exigir header `Idempotency-Key` já (duplicaria o filtro da Onda 2 e "nome do header a definir"); `SELECT` antes do `INSERT` (TOCTOU).

## D10 — Problem Details (ADR 033)

- **Decisão**: `ProblemDetail` (RFC 9457) com propriedade extra `code`. Mapa:

| `code` | HTTP | Origem |
|---|---|---|
| `VALIDATION_ERROR` | 400 | campo inválido (tipo `SYSTEM`, dia fora de 1–28, limite negativo, campos de cartão fora de cartão, `externalId` fora do padrão) |
| `ACCOUNT_NOT_FOUND` | 404 | `GET`; também lançamento com conta inexistente |
| `EXTERNAL_ID_CONFLICT` | 409 | `POST /accounts` com payload divergente |
| `POSTING_KEY_CONFLICT` | 409 | porta Java (sem HTTP nesta feature) |
| `UNBALANCED_POSTING`, `INVALID_POSTING` | 422 | porta Java |
| `INSUFFICIENT_FUNDS_OR_LIMIT` | 422 | saldo `CHECKING` ou limite do cartão (código já definido na spec §4.1/API.md) |
| `CREDIT_EXCEEDS_USED` | 422 | crédito maior que `credit_used` |
| `ACCOUNT_NOT_ACTIVE` | 422 | Conflicts #6 |
| `AMOUNT_OVERFLOW` | 422 | `addExact` estourou |

- `type` (`about:blank`), `title` e `detail` em português; `detail` nunca carrega SQL, stack nem nome de classe (FR-018). O advice do módulo (`AccountExceptionHandler`, em `accounting/web/`) trata diretamente `AccountingException`, `HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException`, `HttpRequestMethodNotSupportedException` (405 `VALIDATION_ERROR`) e `HttpMediaTypeNotSupportedException` (415 `VALIDATION_ERROR`). Ele é registrado **sem escopo de controller** (`@RestControllerAdvice`): 405/415 chegam ao resolver com `HandlerMethod == null`, e advice restrito por `basePackageClasses` não é consultado nesse caso; sem escopo, também cobre `AccountingException` lançada via porta pública por controllers de outros módulos. `detail` de 405/415 é mensagem genérica, sem nome de método/classe.
- Também coberto: JSON malformado/`kind` desconhecido → 400; todos os 6 códigos de negócio 422 → Problem Details + `code`; 405 `PUT /accounts/x` e 415 `POST /accounts` `text/plain` no `AccountControllerWebTest`.

## D11 — Paginação do extrato

- **Decisão**: `ORDER BY created_at ASC, id ASC LIMIT size+1 OFFSET page*size` sobre `idx_ledger_account_created (account_id, created_at)`. Resposta `{items, page, size, hasNext}`.
- **Racional**: o ledger por conta só cresce no fim e as pernas da mesma conta são serializadas pelo lock de saldo (id crescente = ordem da cadeia de `balance_after`), então o offset é estável para ordem ascendente. Sem `COUNT(*)` (caro e desnecessário).
- **Teto**: offset profundo custa O(offset); keyset (`id > ?`) é o upgrade se um extrato passar de dezenas de milhares de linhas. Mantido simples (ponytail).
- `page` 0–10000 e `size` 1–200; fora disso → `VALIDATION_ERROR`. O teto de `page` limita o `OFFSET` máximo (2.000.000 linhas em `size=200`) em endpoint ainda sem autenticação.

## D12 — Testes (mapa spec → teste)

| Alvo | Tipo | Cobre |
|---|---|---|
| `Posting`/`Leg`/`Balance` | unitário puro | US1 cen. 3, 4, 5; Σ; overflow (crédito, débito, `credit_used`, `credit_used + credit_reserved` em cartão); barreiras por tipo; status; perna nula em `Posting` |
| `AccountControllerWebTest` | `@WebMvcTest` | US2 cen. 4, US3 cen. 3; Problem Details; sem vazamento (FR-018); 405/415 e os 6 códigos 422 |
| `AccountServiceTest` / `PostingServiceTest` | unitário Mockito | classificação de `DuplicateKeyException` (constraint esperada vs inesperada), anomalias internas sem causa/visibilidade, contagem de linhas de INSERT/UPDATE, replay quando `apply` falha, causas encadeadas, subset/misto/conteúdo divergente |
| `PostingServiceIT` | Testcontainers | US1 cen. 1–2; atomicidade; `balance_after` por perna; duplicata; conflito; invariante Σ e saldo = Σ pernas (SC-001); replay após saldo/status mudarem; subset de 4 pernas; snapshot READ REPEATABLE antigo; timeout de lock (3 s) sem efeito parcial |
| `PostingConcurrencyIT` | N threads, `CountDownLatch` | SC-002 (mesmo posting N vezes), SC-004 (contas em ordens opostas, 0 deadlock, 0 update perdido); mesmo `eventId` com payloads divergentes → 1 efeito + replays + conflitos |
| `LedgerAppendOnlyIT` | Testcontainers | FR-013: `UPDATE`/`DELETE` por SQL cru falham com `SQLSTATE 45000`; `INSERT` ok |
| `AccountServiceIT` / `SystemSeedIT` | Testcontainers | US2 cen. 1–3; idempotência/409 de `POST /accounts` (inclui snapshot REPEATABLE READ antigo e corrida com payloads divergentes); validações `VALIDATION_ERROR` e `balance` de conta inexistente; extrato e `balance_after` = saldo (US3 cen. 1–2) |
| `SchemaConstraintsIT` | Testcontainers | servidor MySQL em `--default-time-zone=-03:00` e sessão Hikari em `+00:00`; collation `utf8mb4_bin`; `createdAt` sem deslocamento; `VARCHAR(64)` da spec; CHECKs `accounts`/`balance_records`; flags de Compose/`application.properties`; Flyway como usuário não-root criando os 2 triggers |
| `ArchitectureRulesTest` (existente) | ArchUnit | FR-020: A1–A6 passam com as classes novas; sem regra nova |
| paridade de enums | unitário | espelhos em `service/` = enums de `domain/` (Conflicts #1) |

Funding em teste: saldo inicial é sempre zero; saldo nasce de lançamento (ex.: `DEBIT PIX_CLEARING` / `CREDIT checking`, `PIX_RECEIPT`), nunca de `UPDATE` direto, para o SC-001 valer.
