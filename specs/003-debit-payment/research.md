# Research: Pagamento no débito com captura imediata

## D1 — Recusa gravada na mesma transação, decidida sob o lock

**Decision**: travar os saldos, decidir no domínio e inserir a transação já como `CAPTURED` ou `REJECTED`. A recusa faz commit normal.

**Rationale**: o caminho sugerido pela spec e pelo ADR 034 é inserir, chamar `post()`, sofrer rollback na recusa e gravar `REJECTED` em outra transação. A FK do FR-020 obriga o `INSERT` em `transactions` a vir antes do lançamento, então o rollback sempre solta a chave única. Com 3 ou mais requisições na mesma chave, as que esperavam recebem lock S juntas e cada uma pede X: deadlock.

Reproduzido em 2026-12-22 num container `mysql:8.0` descartável, com três sessões inserindo a mesma chave `UNIQUE`:

| Primeira sessão | Resultado das outras duas |
|---|---|
| `INSERT` → `ROLLBACK` (recusa em duas transações) | uma insere; a outra recebe `ERROR 1213 (40001) Deadlock found` |
| `INSERT` no estado final → `COMMIT` (este plano) | as duas recebem `ERROR 1062 Duplicate entry`, que vira repetição |

Além disso, todo débito trava `ACQUIRER_CLEARING` antes do `INSERT`, então requisições com a mesma chave se serializam ali mesmo com compradores diferentes. A janela "falha entre recusar e registrar a recusa" deixa de existir.

O reteste no projeto é o IT de 8 threads com a mesma chave e saldo insuficiente.

**Alternatives considered**:
- Duas transações com retry em deadlock: mais código, e a corrida continua.
- Travar o saldo antes, mas manter o rollback: o `INSERT` de `REJECTED` na segunda transação roda fora do lock e volta a disputar a chave.
- Gravar `INITIATED` em transação própria: uma queda deixaria a linha presa em `INITIATED` (viola FR-012).

## D2 — Onde fica a regra de capacidade

**Decision**: `payment/domain` decide `available >= amount` e o status das contas. `Balance.apply`, em `accounting`, continua como última barreira.

**Rationale**: `ARCHITECTURE.md` põe o cálculo de capacidade no fluxo de autorização. Como a decisão ocorre sob o mesmo lock que o `post()` usa, as duas checagens não divergem. Se `post()` ainda assim recusar, tudo é desfeito.

**Alternatives considered**: exceção de recusa em `accounting/service` (volta ao rollback da D1).

## D3 — Idempotência

**Decision**: header `Idempotency-Key`, `UNIQUE` em `transactions.idempotency_key` e comparação direta das colunas (origem, destino, valor, meio, parcelas). Busca prévia pela chave; `DuplicateKeyException` relê a linha fora da transação desfeita.

**Rationale**: todo o conteúdo do pedido já está na linha, então hash não agrega. A busca prévia evita travar saldo em repetição comum e dá ao `409` precedência sobre `404`. O tratamento da duplicata não interpreta mensagem de erro: se a releitura não achar a chave, a exceção original é relançada.

**Alternatives considered**: `idempotency_records` + Redis agora (é a #6); coluna `request_hash` (redundante); segundo `SELECT` da chave sob o lock (o `UNIQUE` já resolve e continua necessário para #4 e #5).

## D4 — Porta de `accounting`

**Decision**: dois acréscimos, `AccountService.findReference` e `PostingService.lockBalances` ([contrato](contracts/accounting-port.md)).

**Rationale**: `AccountView` não traz o id interno, exigido pelas pernas e por `transactions`. `Optional` evita que `payment` precise capturar `AccountingException`, que A3 proíbe. `lockBalances` reaproveita `BalanceView` e o `lockBalancesForUpdate` já existente.

**Alternatives considered**: incluir `id` em `AccountView` (quebra construtores de teste e aproxima o id interno da resposta HTTP); JOIN em `accounts` no mapper de `payment` (viola a regra 14).

## D5 — Um único `INSERT`, sem `UPDATE` de `INITIATED`

**Decision**: a transição `INITIATED → CAPTURED | REJECTED` acontece e é validada no domínio; só o estado final vai para o banco.

**Rationale**: `INITIATED` nunca seria visível fora da transação. Um `UPDATE` a mais não muda nada observável e o FR-012 passa a valer por construção.

**Alternatives considered**: `INSERT` + `UPDATE` (o `UPDATE` entra na #4, onde `AUTHORIZED` é persistido).

## D6 — Outbox

**Decision**: `infrastructure/service/OutboxService.append`, com `Propagation.MANDATORY`, serializa o evento com o `JsonMapper` do Spring e grava `PENDING`. `event_id` e o `eventId` do lançamento são o mesmo valor: `capture-<transaction_uuid>`.

**Rationale**: `MANDATORY` faz falhar quem chamar fora de transação, o que protege a regra 6. O id derivado do uuid faz o banco impedir uma segunda captura ou um segundo evento da mesma transação. A chave do cliente não serve: aceita caracteres e tamanho que `posting_key` recusa.

**Alternatives considered**: UUID aleatório por evento (perde essa proteção); mapper em `payment` (Conflict 4).

## D7 — Datas

**Decision**: `capturedAt` é `LocalDateTime.now(ZoneOffset.UTC)` truncado para segundos antes do `INSERT`. Resposta e evento usam a linha relida, convertida com `toInstant(ZoneOffset.UTC)`, como `LedgerEntryResponse` já faz.

**Rationale**:
- `TIMESTAMP` sem precisão arredonda a fração e poderia mostrar um segundo a mais na repetição.
- É o primeiro `TIMESTAMP` que a aplicação grava por conta própria. A sessão está em UTC (`connection-init-sql`), mas o Connector/J pode converter `Instant` e `Timestamp` pelo fuso da JVM. O valor ficaria deslocado no banco, e um teste de ida e volta não veria, porque a leitura desfaz a conversão. Por isso o teste compara `captured_at` com `created_at` em SQL, com a JVM fora de UTC.

**Alternatives considered**: `Instant` (risco acima); `CURRENT_TIMESTAMP` no SQL (correto, mas tira a data da transição de domínio); `TIMESTAMP(6)` (diverge do DDL da spec §3).

## D8 — Falha técnica

**Decision**: no advice de `payment`, falhas transitórias do Spring (`PessimisticLockingFailureException`, que cobre timeout e deadlock; demais `TransientDataAccessException`; `DataAccessResourceFailureException`; `CannotCreateTransactionException`) → `503`. Outras `DataAccessException`/`TransactionException` e `IllegalStateException` → `500`. `RecoverableDataAccessException` também é `503`. `TransactionSystemException` também: quando a conexão cai, o rollback falha e essa exceção substitui a original (reproduzido com `KILL` no MySQL 8.0). `UnexpectedRollbackException` continua `500`. Todas logadas com causa e respondidas com texto genérico, exceto `DuplicateKeyException`, logada só pela classe, porque a mensagem do MySQL traz a chave (FR-023).

**Rationale**: sem isso, o erro sairia no formato padrão do Spring, sem `code` (FR-010, FR-017). Não há handler de `Exception`: sem ordem definida entre os advices, ele poderia engolir a `AccountingException` que o advice de `accounting` traduz.

**Alternatives considered**: retry automático no servidor (a chave já torna seguro o retry do cliente).

## D9 — Migrations separadas

**Decision**: V4 (`transactions`), V5 (`transactional_outbox`), V6 (FK do ledger).

**Rationale**: DDL no MySQL faz commit implícito. Um arquivo com três comandos que falhe no meio deixa o esquema pela metade e o Flyway sem como desfazer. A V6 valida as linhas existentes; nenhum fluxo de produção gravou no ledger até aqui, então só um banco local alterado à mão poderia falhar.

A V6 cria índice e FK num único `ALTER TABLE`, pelo mesmo motivo, e sem ação de `ON DELETE`/`ON UPDATE`, porque a coluna participa de um `CHECK`.

**Alternatives considered**: migration única.
