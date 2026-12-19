# Data Model — 002 accounting-ledger

Fonte: spec §3 (DDL) e §4.0, com os desvios marcados **[Δ]**. Todo valor monetário é `BIGINT` em centavos. Engine `InnoDB`, `utf8mb4`, `utf8mb4_bin`.

## Entidades

### Account (`accounts`)

| Campo | Tipo | Regra |
|---|---|---|
| `id` | BIGINT PK AI | interno; nunca sai pela HTTP |
| `external_id` | VARCHAR(64) UNIQUE | chave natural de idempotência (ADR 032); padrão `[A-Za-z0-9._:-]{1,64}` **[Δ validação]** |
| `owner_external_id` | VARCHAR(64) NULL | NULL em `SYSTEM`; obrigatório nos demais **[Δ validação de domínio]** |
| `kind` | ENUM `CHECKING, CREDIT_CARD, MERCHANT, SYSTEM` | `SYSTEM` não é criável por `POST /accounts` |
| `system_code` | ENUM(5) NULL UNIQUE | só `SYSTEM`; uma conta por código |
| `status` | ENUM `ACTIVE, BLOCKED, SUSPENDED` DEFAULT `ACTIVE` | sem endpoint de mudança nesta feature |
| `statement_closing_day`, `statement_due_day` | TINYINT NULL | 1..28, só `CREDIT_CARD`; rejeitados nos demais |
| `created_at`, `updated_at` | TIMESTAMP | |

Validações (domínio, em `Account.open(...)`): tipo ≠ `SYSTEM`; `CREDIT_CARD` exige `creditLimitCents ≥ 0` e dias 1..28; demais tipos rejeitam limite/dias; `externalId` no padrão.

**[Δ] CHECKs adicionais** (defesa em profundidade; só leem a própria linha):
`ck_account_card_days CHECK (kind = 'CREDIT_CARD' OR (statement_closing_day IS NULL AND statement_due_day IS NULL))`,
`ck_account_card_range CHECK (statement_closing_day IS NULL OR statement_closing_day BETWEEN 1 AND 28)` (idem `due_day`),
`ck_account_system CHECK ((kind = 'SYSTEM') = (system_code IS NOT NULL))`,
`ck_account_owner CHECK ((kind = 'SYSTEM') = (owner_external_id IS NULL))`.

### BalanceRecord (`balance_records`)

Uma linha por conta, criada junto da conta (mesma transação). Campos da spec §3 (`available_balance`, `credit_limit`, `credit_used`, `credit_reserved`, `version`, `updated_at`), FK `account_id → accounts(id)`.

**[Δ] CHECKs**: `ck_balance_credit CHECK (credit_used >= 0 AND credit_reserved >= 0 AND credit_limit >= 0 AND credit_used + credit_reserved <= credit_limit)` (vale 0 ≤ 0 para contas que não são cartão). `available_balance >= 0` **não** vira CHECK: depende de `kind` (SYSTEM e MERCHANT podem ser negativos). Barreira de saldo é do domínio (research D3).

Consistência: `available_balance` (ou `credit_used`) = Σ pernas da conta, verificável por consulta (SC-001).

### LedgerEntry (`ledger_entries`) — append-only

Colunas da spec §3: `id`, `entry_uuid` VARCHAR(64) UNIQUE, `posting_id` VARCHAR(64), `leg_count` SMALLINT NOT NULL (nº de pernas do lançamento, igual em todas as pernas; `CHECK (leg_count >= 2)`), `posting_key` UNIQUE, `transaction_id` NULL, `pix_receipt_id` NULL, `account_id`, `entry_type`, `operation_type` (9 valores da spec), `amount_cents`, `balance_after_cents`, `description` (≤ 255), `created_at` (TIMESTAMP; sessão/banco em UTC).

**[Δ] FR-019**: removidos `fk_ledger_tx` e `fk_ledger_receipt` (as tabelas `transactions`/`pix_receipts` são do módulo `payment`, regra 14). Mantidos `fk_ledger_account` e `ck_ledger_ref CHECK ((transaction_id IS NULL) <> (pix_receipt_id IS NULL))`. A FK é promovida na migration da feature que criar essas tabelas.

**[Δ] CHECK**: `ck_ledger_amount CHECK (amount_cents > 0)` (FR-009; o banco rejeita o que o domínio já rejeitou).

Índices da spec: `idx_ledger_account_created (account_id, created_at)`, `idx_ledger_posting (posting_id)`, mais os UNIQUE de `entry_uuid` e `posting_key`.

`[Δ]` `BalanceRecord` 1:1 com `Account`: conta existente sem registro de saldo é inconsistência interna (`IllegalStateException` logada, 5xx), nunca `ACCOUNT_NOT_FOUND` nem `EXTERNAL_ID_CONFLICT`; `DuplicateKeyException` só é traduzida para conflito de negócio quando a constraint é `accounts.external_id` ou `ledger_entries.posting_key` (outras são relançadas com causa). Na repetição de lançamento, a verificação de duplicata trava só as `posting_key` pedidas (lock de registro) e confere `leg_count == nº de pernas pedidas` em cada linha, mesmo `posting_id` e conteúdo — subconjunto/sobra é `POSTING_KEY_CONFLICT`; não há leitura por `posting_id` (evita gap lock em `idx_ledger_posting`, ADR 034). `posting_key`/`entry_uuid` continuam `VARCHAR(64)`/`VARCHAR(160)` como na spec; `created_at` é escrito/lido com sessão UTC (`Hikari connection-init-sql`).

Sem `updated_at`: a linha nunca muda.

### Posting (conceito, sem tabela)

Conjunto de pernas com o mesmo `posting_id` (UUID gerado no 1º gravar). Invariantes: ≥ 2 pernas, Σ `DEBIT` = Σ `CREDIT`, `legKey` único, origem exatamente uma, `eventId`/`legKey` em `[A-Za-z0-9._-]+` (sem `:`/espaços), sentido/operação não nulos. `posting_key = eventId + ':' + legKey` (≤ 160).

### Plano de contas (seed)

| `system_code` | `external_id` | Papel (spec §4.0) |
|---|---|---|
| `ACQUIRER_CLEARING` | `SYSTEM:ACQUIRER_CLEARING` | devido aos lojistas até o repasse |
| `PIX_CLEARING` | `SYSTEM:PIX_CLEARING` | entrada/saída via SPI |
| `PIX_SUSPENSE` | `SYSTEM:PIX_SUSPENSE` | Pix recebido que será devolvido |
| `FEE_REVENUE` | `SYSTEM:FEE_REVENUE` | MDR e taxas de chargeback |
| `SETTLEMENT_DIFFERENCES` | `SYSTEM:SETTLEMENT_DIFFERENCES` | diferenças de liquidação absorvidas |

## Migrations (Flyway, `src/main/resources/db/migration/`)

| Arquivo | Conteúdo |
|---|---|
| `V1__accounting_schema.sql` | `accounts`, `balance_records`, `ledger_entries` + CHECKs [Δ] (inclui `ck_account_owner` e `VARCHAR(64)` conforme spec) |
| `V2__ledger_append_only_triggers.sql` | `ledger_entries_no_update` e `ledger_entries_no_delete`, cada um `FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entries é append-only'` (instrução única) |
| `V3__seed_system_accounts.sql` | 5 × `INSERT accounts` + 5 × `INSERT balance_records` (todos os saldos 0) |

O `.gitkeep` de `db/migration/` sai quando `V1` entrar. O diretório `src/test/resources/db/it-migration/` (probe da feature 001) não é tocado.

## Operações e transições

- **Sem máquina de estado nesta feature**: `status` é gravado, não transicionado (regra 8 N/A).
- **Aplicação de perna** (research D3): por tipo, sentido e barreira.
- **Reserva de crédito** (`credit_reserved`) existe na tabela e no CHECK, mas **nenhuma operação desta feature a altera** (FR-014; entra com `payment`).

## Relacionamentos

```text
accounts 1 ──── 1 balance_records
accounts 1 ──── N ledger_entries   (fk_ledger_account)
ledger_entries ··· transactions / pix_receipts   (colunas sem FK, FR-019)
```
