# Especificação Pronta para Construção: AetherPay — Motor Financeiro e Fiscal Backend

## 1. Metadados do Projeto e Premissas Fundamentais

- **Versão:** 1.2 (escopo redefinido: arranjo aberto com quatro papéis, consumidores da API, Onda 5; ver ADR 031 e `docs/ESCOPO.md`)
- **Versões anteriores:** 1.1 (2026-12-15, conflitos C1–C12, ADR 010–027); 1.0 (2026-12-15, exportada do Google Drive)
- **Data:** 2026-12-17
- **Autor Responsável:** Pedro Lucas Silva Mesquita
- **Stack Tecnológica:** Java 21 LTS, Spring Boot 4.2 (ADR 001), MySQL 8.0 (InnoDB), MyBatis 3.5+, Redis 7.2+, Apache Kafka 3.7+, Docker & Docker Compose
- **Pacote raiz:** `dev.pedrolucazx.aetherpay` (ADR 021)
- **Janela de Execução:** Ondas 1–4 de 16/12/2026 a 28/02/2027 (2h a 4h por dia; sem código em 24/12, 25/12, 31/12 e 01/01); Onda 5 (extensão) de março a abril de 2027

### 1.1 Premissas Invioláveis de Domínio e Engenharia

- **Propósito técnico:** motor isolado de liquidação, roteamento, split e orquestração fiscal assíncrona. Sem GUI, sem app, sem POS/PIN Pad. Agentes externos são simuladores REST/Kafka internos.
- **Unidade monetária:** zero `float`/`double`. Todo valor é inteiro em centavos: `long` no Java, `BIGINT` no MySQL. R$ 10,50 = `1050L`. Percentuais são **basis points** (`bps`, 10000 = 100%).
- **Natureza contábil:** ledger append-only e imutável. Ciclo de fatura fechado nunca é reescrito; ajustes entram no ciclo aberto por lançamento compensatório (`parent_transaction_id`).
- **Papéis do AetherPay (ADR 031):** atua ao mesmo tempo como emissor (contas e cartão do comprador), credenciadora (agenda do lojista), PSP Pix e emissor fiscal **em nome do lojista**. O arranjo de cartão é **aberto, com bandeira simulada**: comprador e lojista AetherPay geram transação *on-us*; emissor e adquirente externos (Onda 5) vivem no simulador.

### 1.2 Atores

| Ator | Tipo | Papel |
|---|---|---|
| Pagador / Comprador | Interno | Titular de conta corrente (`CHECKING`, usada no débito) e/ou cartão de crédito (`CREDIT_CARD`). No Pix o pagador é **externo** (outro banco via simulador SPI) |
| Lojista / Recebedor | Interno | Recebe via agenda de repasse; sujeito a split, MDR, retenção e clawback |
| Cliente da API | Externo (OAuth2 client credentials) | App do comprador (lado emissor) ou sistema do lojista/plataforma (lado credenciadora e Pix). Um lojista só acessa os próprios dados. Onda 2 (ADR 031) |
| Simulador Externo | Test harness | Emula bandeira/autorizadora, SPI Pix e SEFAZ; na Onda 5 também emissor e adquirente externos |
| Engenheiro / Operador | Administrativo | Injeta caos, audita invariantes, força conciliação, gerencia DLQ |

### 1.3 Meios de Pagamento (ADR 010, 011)

| Meio | Fluxo | Capacidade verificada |
|---|---|---|
| Crédito à vista | 2 passos: `INITIATED → AUTHORIZED` (reserva) `→ CAPTURED` | `credit_limit − credit_used − credit_reserved` |
| Crédito parcelado (2–12x, sem juros) | Igual ao à vista; reserva e consome o **total** do limite | idem |
| Débito | Captura imediata: `INITIATED → CAPTURED` | `available_balance` da conta `CHECKING` |
| Pix | Cobrança emitida pelo lojista: `INITIATED → CAPTURED` (pago no prazo, valor exato) ou `EXPIRED` | nenhuma (pagador externo) |

### 1.4 Tabela de Taxas e Prazos (ADR 014)

Valores fixos em configuração (`application.yml`), iguais para todos os lojistas nesta versão. Contrato por lojista: fora de escopo (ROADMAP).

| Meio | MDR (bps) | Repasse |
|---|---|---|
| Crédito à vista | 299 | D+30 da captura |
| Crédito parcelado | 349 | Parcela k em D+30·k |
| Débito | 149 | D+1 |
| Pix | 99 | D+0 |
| Taxa de chargeback (perda) | 1500 centavos fixos | — |

## 2. Máquinas de Estados

Transição não listada é **proibida** e rejeitada pelo domínio. Consumidor que receber evento implicando transição inválida faz ACK e descarta sem efeito financeiro.

### 2.1 Transação (`TransactionStatus`) — ADR 010

| De | Para | Gatilho |
|---|---|---|
| `INITIATED` | `AUTHORIZED` | Crédito aprovado; reserva em `credit_reserved` |
| `INITIATED` | `CAPTURED` | Débito aprovado; ou Pix pago no prazo com valor exato |
| `INITIATED` | `REJECTED` | Capacidade insuficiente, conta do comprador ou do lojista bloqueada ou suspensa (ADR 035), falha de segurança |
| `INITIATED` | `EXPIRED` | Pix sem pagamento válido até `expires_at` |
| `AUTHORIZED` | `CAPTURED` | Captura (total; captura parcial fora de escopo) |
| `AUTHORIZED` | `VOIDED` | Cancelamento antes da captura; reserva liberada |
| `AUTHORIZED` | `EXPIRED` | Não capturada até `authorization_expires_at` (padrão 7 dias, configurável — ADR 028); reserva liberada e item `AUTHORIZATION` sai da fatura aberta |
| `CAPTURED` | `PARTIALLY_REFUNDED` | Estorno parcial |
| `CAPTURED` / `PARTIALLY_REFUNDED` | `REFUNDED` | Estorno que completa o valor capturado |
| `PARTIALLY_REFUNDED` | `PARTIALLY_REFUNDED` | Novo estorno parcial |
| `CAPTURED` / `PARTIALLY_REFUNDED` | `DISPUTED` | Abertura de disputa — **só crédito e débito** (estado anterior guardado na disputa) |
| `DISPUTED` | `CAPTURED` / `PARTIALLY_REFUNDED` | Disputa ganha pelo lojista: volta ao estado anterior |
| `DISPUTED` | `CHARGED_BACK` | Disputa perdida pelo lojista |

Estados finais: `REJECTED`, `EXPIRED`, `VOIDED`, `REFUNDED`, `CHARGED_BACK`.

Regras:
- Estorno é proibido enquanto `DISPUTED`.
- Soma dos estornos nunca excede `captured_amount_cents` (RF-07).
- Disputa só pode ser aberta uma vez por transação e só para `CREDIT_CARD`/`DEBIT_CARD`. Pix aceita apenas estorno iniciado pelo lojista; MED fora de escopo (ADR 024).

### 2.2 Cobrança Pix (`PixChargeStatus`) e Recebimento (`PixReceiptStatus`) — ADR 011

Cobrança: `ACTIVE → PAID` (recebimento casado) ou `ACTIVE → EXPIRED` (passou de `expires_at`).

Recebimento (cada notificação do SPI, identificada por `end_to_end_id`):
- `MATCHED`: chegou com a cobrança `ACTIVE` e valor exato → cobrança `PAID`, transação `CAPTURED`.
- `RETURNED` com `return_reason = LATE`: chegou após `expires_at` → devolução integral ao pagador; transação não muda (`EXPIRED`).
- `RETURNED` com `return_reason = DIVERGENT_AMOUNT`: valor diferente da cobrança → devolução integral; cobrança continua `ACTIVE` até expirar ou receber o valor exato.

### 2.3 Agenda de Repasse (`SettlementStatus`)

| Estado | Significado |
|---|---|
| `PENDING` | Parcela/repasse registrado, aguardando a data D+X |
| `SCHEDULED` | Agrupado no lote do dia, pronto para pagamento |
| `HELD` | Retido por disputa aberta (único motivo de retenção — ADR 025) |
| `PAID_OUT` | Creditado na conta `MERCHANT` (saque para banco externo fora de escopo) |
| `CLAWBACK` | Cancelado para cobrir chargeback ou estorno |

Transições: `PENDING → SCHEDULED → PAID_OUT`; `PENDING|SCHEDULED → HELD`; `HELD → PENDING|SCHEDULED` (disputa ganha); `PENDING|SCHEDULED|HELD → CLAWBACK`.

### 2.4 Disputa (`DisputeStatus`) — ADR 015

`OPEN → WON` (lojista ganha) ou `OPEN → LOST` (lojista perde).

### 2.5 Fatura do Cartão (`StatementStatus`) — ADR 013

`OPEN → CLOSED`. Fatura fechada é imutável. Itens `AUTHORIZATION` ainda não capturados no fechamento **não** entram no `total_cents` e são levados para a nova fatura `OPEN` (ADR 027).

### 2.6 Documento Fiscal (`FiscalStatus`) — ADR 016

| Estado | Significado |
|---|---|
| `PENDING_ISSUANCE` | Evento recebido; documento em preparação |
| `PROCESSING` | Enviado à SEFAZ simulada, aguardando retorno |
| `ISSUED` | Autorizado (protocolo + chave de acesso) |
| `REJECTED_SEFAZ` | Recusado por erro cadastral/tributário; reprocessamento manual sem impacto financeiro |
| `CANCELLED` | Cancelado dentro da janela por estorno total ou chargeback perdido |
| `AMENDED` | Original que recebeu nota de devolução (estorno parcial ou fora da janela) |

## 3. Modelo de Dados (DDL MySQL InnoDB)

```sql
CREATE TABLE accounts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    external_id VARCHAR(64) NOT NULL UNIQUE,
    owner_external_id VARCHAR(64) NULL,              -- pessoa/empresa dona; NULL em contas SYSTEM
    kind ENUM('CHECKING', 'CREDIT_CARD', 'MERCHANT', 'SYSTEM') NOT NULL,
    system_code ENUM('ACQUIRER_CLEARING', 'PIX_CLEARING', 'PIX_SUSPENSE', 'FEE_REVENUE', 'SETTLEMENT_DIFFERENCES') NULL UNIQUE,
    status ENUM('ACTIVE', 'BLOCKED', 'SUSPENDED') NOT NULL DEFAULT 'ACTIVE',
    statement_closing_day TINYINT NULL,              -- 1..28, só CREDIT_CARD
    statement_due_day TINYINT NULL,                  -- 1..28, só CREDIT_CARD
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE balance_records (
    account_id BIGINT PRIMARY KEY,
    available_balance BIGINT NOT NULL DEFAULT 0,     -- CHECKING, MERCHANT, SYSTEM
    credit_limit BIGINT NOT NULL DEFAULT 0,          -- CREDIT_CARD
    credit_used BIGINT NOT NULL DEFAULT 0,           -- CREDIT_CARD: capturado e não estornado
    credit_reserved BIGINT NOT NULL DEFAULT 0,       -- CREDIT_CARD: autorizado e não capturado
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_balance_account FOREIGN KEY (account_id) REFERENCES accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE transactions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transaction_uuid VARCHAR(64) NOT NULL UNIQUE,
    idempotency_key VARCHAR(128) NOT NULL UNIQUE,
    source_account_id BIGINT NOT NULL,               -- CHECKING, CREDIT_CARD ou PIX_CLEARING
    target_account_id BIGINT NOT NULL,               -- MERCHANT primário
    payment_method ENUM('PIX', 'CREDIT_CARD', 'DEBIT_CARD') NOT NULL,
    installments TINYINT NOT NULL DEFAULT 1,         -- 1..12; >1 só CREDIT_CARD
    status ENUM('INITIATED', 'AUTHORIZED', 'CAPTURED', 'PARTIALLY_REFUNDED', 'REFUNDED',
                'VOIDED', 'EXPIRED', 'REJECTED', 'DISPUTED', 'CHARGED_BACK') NOT NULL,
    rejection_code VARCHAR(64) NULL,
    amount_cents BIGINT NOT NULL,
    captured_amount_cents BIGINT NOT NULL DEFAULT 0,
    refunded_amount_cents BIGINT NOT NULL DEFAULT 0,
    authorization_expires_at TIMESTAMP NULL,         -- crédito: autorização + auth_expiry_days (ADR 028)
    captured_at TIMESTAMP NULL,
    parent_transaction_id BIGINT NULL,
    metadata_json JSON NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_tx_source FOREIGN KEY (source_account_id) REFERENCES accounts(id),
    CONSTRAINT fk_tx_target FOREIGN KEY (target_account_id) REFERENCES accounts(id),
    CONSTRAINT fk_tx_parent FOREIGN KEY (parent_transaction_id) REFERENCES transactions(id),
    CONSTRAINT ck_tx_amount CHECK (amount_cents > 0),
    CONSTRAINT ck_tx_captured CHECK (captured_amount_cents BETWEEN 0 AND amount_cents),
    CONSTRAINT ck_tx_refunded CHECK (refunded_amount_cents BETWEEN 0 AND captured_amount_cents),
    CONSTRAINT ck_tx_rejection CHECK ((status = 'REJECTED') = (rejection_code IS NOT NULL)),
    INDEX idx_tx_status (status),
    INDEX idx_tx_auth_expiry (status, authorization_expires_at),
    INDEX idx_tx_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE pix_charges (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transaction_id BIGINT NOT NULL UNIQUE,
    txid VARCHAR(35) NOT NULL UNIQUE,
    amount_cents BIGINT NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    status ENUM('ACTIVE', 'PAID', 'EXPIRED') NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_pix_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id),
    INDEX idx_pix_status_expires (status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE pix_receipts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    end_to_end_id VARCHAR(32) NOT NULL UNIQUE,       -- id do SPI; idempotência natural do webhook
    pix_charge_id BIGINT NULL,
    txid VARCHAR(35) NOT NULL,
    amount_cents BIGINT NOT NULL,
    received_at TIMESTAMP NOT NULL,
    status ENUM('MATCHED', 'RETURNED') NOT NULL,
    return_reason ENUM('LATE', 'DIVERGENT_AMOUNT', 'UNKNOWN_CHARGE') NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_receipt_charge FOREIGN KEY (pix_charge_id) REFERENCES pix_charges(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE ledger_entries (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    entry_uuid VARCHAR(64) NOT NULL UNIQUE,
    posting_id VARCHAR(64) NOT NULL,                 -- agrupa as pernas de um lançamento (Σ DEBIT = Σ CREDIT)
    leg_count SMALLINT NOT NULL,                     -- nº de pernas do lançamento, igual em todas; replay confere sem ler por posting_id (ADR 034)
    posting_key VARCHAR(160) NOT NULL UNIQUE,        -- '<event_id>:<perna>'; impede lançamento duplicado (ADR 012)
    transaction_id BIGINT NULL,
    pix_receipt_id BIGINT NULL,                      -- Pix sem cobrança conhecida não tem transação (ADR 026)
    account_id BIGINT NOT NULL,
    entry_type ENUM('DEBIT', 'CREDIT') NOT NULL,
    operation_type ENUM('PURCHASE_CAPTURE', 'PIX_RECEIPT', 'PIX_RETURN', 'SETTLEMENT_PAYOUT',
                        'FEE_DEDUCTION', 'REFUND', 'CHARGEBACK_CLAWBACK', 'CHARGEBACK_FEE',
                        'SETTLEMENT_ADJUSTMENT') NOT NULL,
    amount_cents BIGINT NOT NULL,                    -- sempre > 0; o sentido vem de entry_type
    balance_after_cents BIGINT NOT NULL,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- Sem FK para pix_receipts: a tabela entra na #5 (ADR 034).
    CONSTRAINT fk_ledger_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    CONSTRAINT fk_ledger_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(id),
    CONSTRAINT ck_ledger_ref CHECK ((transaction_id IS NULL) <> (pix_receipt_id IS NULL)),
    CONSTRAINT ck_ledger_amount CHECK (amount_cents > 0),
    CONSTRAINT ck_ledger_leg_count CHECK (leg_count >= 2),
    INDEX idx_ledger_account_created (account_id, created_at),
    INDEX idx_ledger_posting (posting_id),
    INDEX idx_ledger_transaction (transaction_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- Append-only também no banco (ADR 034; V2__ledger_append_only_triggers):
CREATE TRIGGER ledger_entries_no_update
BEFORE UPDATE ON ledger_entries
FOR EACH ROW
SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entries é append-only';

CREATE TRIGGER ledger_entries_no_delete
BEFORE DELETE ON ledger_entries
FOR EACH ROW
SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entries é append-only';

CREATE TABLE card_network_settlements (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transaction_id BIGINT NOT NULL UNIQUE,           -- um evento de liquidação por transação capturada (idempotente)
    settled_amount_cents BIGINT NOT NULL,
    difference_cents BIGINT NOT NULL,                -- settled − captured; ≠ 0 gera SETTLEMENT_ADJUSTMENT
    settlement_date DATE NOT NULL,
    received_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_cns_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE split_allocations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transaction_id BIGINT NOT NULL,
    recipient_account_id BIGINT NOT NULL,            -- MERCHANT
    share_bps INT NOT NULL,                          -- Σ por transação = 10000
    is_primary BOOLEAN NOT NULL,                     -- exatamente 1 por transação; recebe resíduo e paga o MDR
    amount_cents BIGINT NOT NULL,                    -- cota final após resíduo
    CONSTRAINT fk_split_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id),
    CONSTRAINT fk_split_recipient FOREIGN KEY (recipient_account_id) REFERENCES accounts(id),
    UNIQUE KEY uk_split_tx_recipient (transaction_id, recipient_account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE settlement_schedules (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transaction_id BIGINT NOT NULL,
    merchant_account_id BIGINT NOT NULL,
    installment_number TINYINT NOT NULL DEFAULT 1,
    gross_amount_cents BIGINT NOT NULL,
    platform_fee_cents BIGINT NOT NULL,
    net_amount_cents BIGINT NOT NULL,
    status ENUM('PENDING', 'SCHEDULED', 'HELD', 'PAID_OUT', 'CLAWBACK') NOT NULL DEFAULT 'PENDING',
    scheduled_settlement_date DATE NOT NULL,
    settled_at TIMESTAMP NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_sched_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id),
    CONSTRAINT fk_sched_merchant FOREIGN KEY (merchant_account_id) REFERENCES accounts(id),
    UNIQUE KEY uk_sched (transaction_id, merchant_account_id, installment_number),
    INDEX idx_settlement_date_status (scheduled_settlement_date, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE disputes (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transaction_id BIGINT NOT NULL UNIQUE,           -- uma disputa por transação
    status ENUM('OPEN', 'WON', 'LOST') NOT NULL DEFAULT 'OPEN',
    reason_category ENUM('FRAUD', 'AUTHORIZATION', 'PROCESSING_ERROR', 'CONSUMER_DISPUTE') NOT NULL, -- grupos da Visa (ADR 028)
    network_reason_code VARCHAR(10) NULL,            -- código da bandeira, ex.: Visa 10.4, Mastercard 4837
    description TEXT NOT NULL,
    disputed_amount_cents BIGINT NOT NULL,           -- captured − refunded no momento da abertura
    fee_cents BIGINT NOT NULL DEFAULT 1500,
    previous_transaction_status ENUM('CAPTURED', 'PARTIALLY_REFUNDED') NOT NULL,
    opened_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMP NULL,
    CONSTRAINT fk_dispute_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE dispute_evidences (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dispute_id BIGINT NOT NULL,
    submitted_by ENUM('BUYER', 'MERCHANT') NOT NULL,
    content TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_evidence_dispute FOREIGN KEY (dispute_id) REFERENCES disputes(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE card_statements (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NOT NULL,                      -- CREDIT_CARD
    cycle_ref CHAR(7) NOT NULL,                      -- 'YYYY-MM' do fechamento
    cycle_start DATE NOT NULL,
    cycle_end DATE NOT NULL,                         -- dia de fechamento
    due_date DATE NOT NULL,
    status ENUM('OPEN', 'CLOSED') NOT NULL DEFAULT 'OPEN',
    total_cents BIGINT NULL,                         -- snapshot no fechamento
    closed_at TIMESTAMP NULL,
    CONSTRAINT fk_statement_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    UNIQUE KEY uk_statement_cycle (account_id, cycle_ref)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE card_statement_items (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    statement_id BIGINT NOT NULL,
    transaction_id BIGINT NOT NULL,
    item_type ENUM('AUTHORIZATION', 'PURCHASE', 'INSTALLMENT', 'REFUND_CREDIT', 'CHARGEBACK_CREDIT') NOT NULL,
    installment_number TINYINT NOT NULL DEFAULT 0,   -- 0 = não parcelado (NULL quebraria o UNIQUE)
    amount_cents BIGINT NOT NULL,                    -- positivo = débito na fatura; crédito usa item_type *_CREDIT
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_item_statement FOREIGN KEY (statement_id) REFERENCES card_statements(id),
    CONSTRAINT fk_item_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id),
    UNIQUE KEY uk_item (statement_id, transaction_id, item_type, installment_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE fiscal_documents (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    transaction_id BIGINT NOT NULL,
    purpose ENUM('SALE', 'RETURN') NOT NULL DEFAULT 'SALE',
    parent_document_id BIGINT NULL,                  -- documento de venda devolvido
    status ENUM('PENDING_ISSUANCE', 'PROCESSING', 'ISSUED', 'REJECTED_SEFAZ', 'CANCELLED', 'AMENDED') NOT NULL DEFAULT 'PENDING_ISSUANCE',
    document_type ENUM('NFC_E', 'NF_E') NOT NULL DEFAULT 'NFC_E',
    amount_cents BIGINT NOT NULL,
    access_key VARCHAR(44) NULL UNIQUE,
    sefaz_protocol VARCHAR(64) NULL,
    sefaz_return_code VARCHAR(16) NULL,
    sefaz_return_message VARCHAR(255) NULL,
    issued_at TIMESTAMP NULL,                        -- início da janela de cancelamento
    retry_count INT NOT NULL DEFAULT 0,
    payload_request_xml LONGTEXT NULL,
    payload_response_xml LONGTEXT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_fiscal_tx FOREIGN KEY (transaction_id) REFERENCES transactions(id),
    CONSTRAINT fk_fiscal_parent FOREIGN KEY (parent_document_id) REFERENCES fiscal_documents(id),
    INDEX idx_fiscal_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE idempotency_records (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL UNIQUE,
    endpoint VARCHAR(128) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    response_body JSON NOT NULL,
    response_status_code INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE transactional_outbox (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id VARCHAR(64) NOT NULL UNIQUE,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id VARCHAR(64) NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    payload JSON NOT NULL,
    status ENUM('PENDING', 'PUBLISHED', 'FAILED') NOT NULL DEFAULT 'PENDING',
    retry_count INT NOT NULL DEFAULT 0,
    last_error VARCHAR(500) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_outbox_pending (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
```

## 4. Regras de Negócio e Algoritmos

### 4.0 Plano de Contas e Lançamentos (ADR 012)

Contas `SYSTEM` (uma de cada, criadas no seed): `ACQUIRER_CLEARING` (valores devidos aos lojistas até o repasse), `PIX_CLEARING` (entrada/saída via SPI), `PIX_SUSPENSE` (Pix recebido que será devolvido), `FEE_REVENUE` (MDR e taxas de chargeback), `SETTLEMENT_DIFFERENCES` (diferenças de liquidação da bandeira absorvidas pela plataforma).

Convenções:
- Todo lançamento tem ≥ 2 pernas com o mesmo `posting_id`; Σ `DEBIT` = Σ `CREDIT`.
- Conta `CHECKING`/`MERCHANT`/`SYSTEM`: `DEBIT` reduz `available_balance`, `CREDIT` aumenta.
- Conta `CREDIT_CARD`: `DEBIT` aumenta `credit_used`, `CREDIT` reduz.
- **Autorização e retenção não são lançamentos.** Reserva de crédito vive em `credit_reserved`; retenção de disputa vive no status `HELD` da agenda. Só movimento efetivo de valor vai para o ledger.
- Saldo negativo permitido apenas em contas `SYSTEM` e em `MERCHANT` por `CHARGEBACK_CLAWBACK`, `CHARGEBACK_FEE` ou `REFUND` após repasse (ADR 034). O negativo do lojista é amortizado pelos próximos repasses, que são creditados normalmente na conta (ADR 025).
- Lançamento referencia `transaction_id` ou, só no Pix sem cobrança conhecida, `pix_receipt_id` (exatamente um dos dois). `CHECKING` nunca negativa; `credit_used + credit_reserved ≤ credit_limit` sempre.

| Evento | Débito | Crédito |
|---|---|---|
| Captura crédito (V) | `CREDIT_CARD` comprador V | `ACQUIRER_CLEARING` V |
| Captura débito (V) | `CHECKING` comprador V | `ACQUIRER_CLEARING` V |
| Pix casado (V) | `PIX_CLEARING` V | `ACQUIRER_CLEARING` V |
| Pix a devolver (V) | `PIX_CLEARING` V | `PIX_SUSPENSE` V |
| Devolução Pix (V) | `PIX_SUSPENSE` V | `PIX_CLEARING` V |
| Repasse de parcela (G bruto, F taxa) | `ACQUIRER_CLEARING` G | `MERCHANT` G−F; `FEE_REVENUE` F |
| Estorno antes do repasse (R) | `ACQUIRER_CLEARING` R | conta de origem R (`CREDIT_CARD`/`CHECKING`/`PIX_CLEARING`) |
| Estorno após repasse (R, MDR devolvido F_r) | `MERCHANT` R − F_r (F_r só no primário); `FEE_REVENUE` F_r | conta de origem R |
| Chargeback perdido, valor (D) | `ACQUIRER_CLEARING` (parte não repassada) e/ou `MERCHANT` (parte repassada) | conta de origem D |
| Chargeback perdido, taxa (1500) | `MERCHANT` primário 1500 | `FEE_REVENUE` 1500 |
| Liquidação da bandeira com diferença Δ > 0 | `ACQUIRER_CLEARING` Δ | `SETTLEMENT_DIFFERENCES` Δ |
| Liquidação da bandeira com diferença Δ < 0 | `SETTLEMENT_DIFFERENCES` \|Δ\| | `ACQUIRER_CLEARING` \|Δ\| |

**Rateio de estorno e chargeback com split (ADR 022):** o valor devolvido R é dividido entre os recebedores pela mesma regra do split (`floor(R × share_bps / 10000)`, resíduo no primário). Para cada recebedor, a parte ainda não repassada sai das parcelas pendentes dele (da última para a primeira, recalculando `platform_fee_cents` do primário); a parte já repassada é debitada da conta `MERCHANT` dele. A taxa de chargeback é sempre do primário. **Estorno devolve o MDR proporcional** ao primário (ADR 014): antes do repasse, pelo recálculo de `platform_fee_cents` sobre o valor restante; depois, `F_r = floor(R × mdr_bps / 10000)` no lançamento "Estorno após repasse". Chargeback não devolve MDR.

### 4.1 Capacidade, Locks e Deadlocks (ADR 007, 011)

1. **Ordem determinística:** ao travar mais de uma linha de `balance_records`, ordenar por `account_id ASC` antes de `SELECT ... FOR UPDATE`.
2. **Transação curta:** `@Transactional` envolve só escrita local. HTTP para simuladores/SEFAZ fica fora. `innodb_lock_wait_timeout = 3`.
3. **Capacidade por meio:**
   - Crédito: `credit_limit − credit_used − credit_reserved ≥ amount_cents`
   - Débito: `available_balance ≥ amount_cents`
   - Pix: sem verificação (pagador externo)
   - Falha → `422 Unprocessable Entity`, código `INSUFFICIENT_FUNDS_OR_LIMIT`, transação `REJECTED`.

### 4.1.1 Conciliação da Liquidação da Bandeira (RF-03, ADR 023)

- Para cada transação de cartão `CAPTURED`, o simulador da bandeira envia um evento de liquidação (`POST /simulators/v1/card-network/settlement` ou tópico `aetherpay.card-network.settlement`) com `settled_amount_cents` e `settlement_date`.
- Idempotente por `transaction_id` (`card_network_settlements` UNIQUE).
- `difference_cents = settled − captured`. Se ≠ 0, gera lançamento `SETTLEMENT_ADJUSTMENT` entre `ACQUIRER_CLEARING` e `SETTLEMENT_DIFFERENCES`. A diferença é absorvida pela plataforma: lojista e comprador não são afetados, e o histórico original não é alterado.
- Onda 2.

### 4.2 Split Determinístico e Centavos Residuais (ADR 017)

Split é informado na requisição de pagamento como lista de recebedores com `share_bps` (Σ = 10000) e exatamente um `is_primary` (o lojista titular). Sem split explícito: 100% para o lojista titular.

- Cota preliminar: `C_i = floor(V × share_bps_i / 10000)`
- Resíduo: `R = V − Σ C_i`, com `0 ≤ R < N`
- `R` vai **sempre** para o recebedor primário. Invariante: `Σ C_i,final = V`.
- MDR: `F = floor(V × mdr_bps / 10000)`, cobrado **inteiro do recebedor primário**. Demais recebedores recebem a cota sem desconto.
- Parcelado: valor da parcela `P = floor(V / n)`; o resto `V − n·P` vai para a parcela 1. O split e o MDR são aplicados a cada parcela.

### 4.3 Pix (ADR 011)

- Cobrança tem `expires_at` obrigatório, calculado a partir de `expiracao` em segundos, como `calendario.expiracao` da API Pix do BCB: padrão 86400 (24h); o cliente pode informar menos (ex.: 1800 num checkout).
- Recebimento é idempotente por `end_to_end_id` (repetido = ACK sem efeito).
- **Casado** (cobrança `ACTIVE`, valor exato, antes de `expires_at`): recebimento `MATCHED`, cobrança `PAID`, transação `CAPTURED`, agenda D+0.
- **Atrasado** (após `expires_at`): recebimento `RETURNED/LATE`; lançamentos "Pix a devolver" e "Devolução Pix"; transação continua `EXPIRED`.
- **Divergente** (valor ≠ cobrança): recebimento `RETURNED/DIVERGENT_AMOUNT`; devolução integral; cobrança segue `ACTIVE`.
- **Desconhecido** (`txid` inexistente): `RETURNED/UNKNOWN_CHARGE`; devolução integral.
- Job agendado move cobranças `ACTIVE` vencidas para `EXPIRED` e a transação para `EXPIRED`.

### 4.4 Disputas, Chargeback e Clawback (ADR 015)

1. Abertura: só cartões (crédito/débito), a partir de `CAPTURED` ou `PARTIALLY_REFUNDED`. `disputed_amount = captured − refunded`. Transação → `DISPUTED`; `previous_transaction_status` guardado.
2. Retenção: a parte de cada recebedor (rateio da ADR 022; o primário inclui os 1500) é retida em parcelas `PENDING`/`SCHEDULED` dele, desta e de outras transações, mais antigas primeiro → `HELD`. Se não houver o suficiente, retém o que houver. Nada vai para o ledger nesta etapa.
3. **Lojista ganha (`WON`):** parcelas retidas voltam ao estado anterior; transação volta para `previous_transaction_status`; sem taxa.
4. **Lojista perde (`LOST`):** transação → `CHARGED_BACK`.
   - Por recebedor (rateio da ADR 022): parcelas desta transação ainda não pagas → `CLAWBACK`, com o valor saindo de `ACQUIRER_CLEARING`; a parte já repassada é debitada da conta `MERCHANT` dele.
   - A taxa de 1500 é debitada do `MERCHANT` primário. A conta pode ficar negativa.
   - Todas as parcelas retidas para esta disputa (inclusive de outras transações) voltam ao estado anterior e seguem o D+X normal. O crédito delas na conta `MERCHANT` amortiza o negativo (ADR 025).
5. Crédito ao comprador: lançamento na conta de origem; no cartão vira item `CHARGEBACK_CREDIT` na fatura aberta.

### 4.5 Fatura do Cartão de Crédito (ADR 013)

- Conta `CREDIT_CARD` tem `statement_closing_day` e `statement_due_day` (1–28).
- Existe sempre exatamente uma fatura `OPEN` por conta. No dia de fechamento, job fecha a fatura (`CLOSED`, `total_cents` = snapshot **sem** itens `AUTHORIZATION`), abre a próxima e move para ela os `AUTHORIZATION` ainda pendentes (ADR 027).
- **Visão imediata (RF-01):** autorização gera item `AUTHORIZATION` na fatura aberta; na captura ele é substituído por `PURCHASE` (ou pelas `INSTALLMENT`). Na fatura `OPEN` o item `AUTHORIZATION` pode ser removido (void ou expiração — ADR 028); em fatura `CLOSED`, nada muda.
- Parcelado: parcela k entra na fatura do ciclo (ciclo da captura + k − 1). Itens de ciclos futuros são criados quando a fatura daquele ciclo abre.
- Estorno e chargeback geram item `*_CREDIT` na fatura **aberta**, nunca em fatura fechada.
- **Pagamento de fatura (Onda 2, ADR 031):** a partir da conta `CHECKING` do titular, total ou parcial; libera `credit_used`. Estados, lançamentos e tabela são definidos na ADR da feature (risco Crítico).
- Fora de escopo: juros, rotativo, IOF.

### 4.6 Ciclo Fiscal (ADR 016)

- **Emitente é o lojista** (CNPJ, IE e certificado dele, simulados); o AetherPay emite em nome dele, como maquininhas fazem (ADR 031).
- Toda transação `CAPTURED` gera documento `SALE` (`NFC_E` padrão) via outbox → Kafka.
- SEFAZ indisponível: retentativa com backoff exponencial; esgotou → `aetherpay.fiscal.dead-letter`. A transação financeira nunca é revertida nem bloqueada.
- Janela de cancelamento a partir de `issued_at`: **NFC-e 30 min, NF-e 24h** (configurável).
- Estorno total ou chargeback perdido **dentro** da janela → documento `CANCELLED`.
- Estorno total ou chargeback perdido **fora** da janela, ou estorno **parcial** (sempre) → novo documento `RETURN` (com `parent_document_id`), original → `AMENDED`.
- Documento ainda não `ISSUED` quando o estorno chega: o estorno é registrado e a nota sai em seguida via RETURN/CANCELLED (o evento de estorno fica enfileirado até o documento de venda estar `ISSUED`).

## 5. Arquitetura de Software e Padrões de Implementação

### 5.1 Monólito Modular (ADR 004, 021)

```text
dev.pedrolucazx.aetherpay
├── accounting      # contas, saldos, ledger, invariantes, fatura do cartão
├── payment         # transação, máquinas de estado, autorização/captura, Pix, estorno, disputa
├── settlement      # split, MDR, agenda de repasse, clawback
├── fiscal          # documentos fiscais, consumidor Kafka, cliente SEFAZ simulada
├── infrastructure  # config MyBatis/Kafka/Redis, idempotência, outbox publisher
└── simulator       # caos, webhooks, mock SEFAZ/SPI/bandeira
```

Cada módulo de domínio: `domain/` (Java puro), `service/` (casos de uso e coordenação transacional), `repository/` (mappers MyBatis) e, quando aplicável, adaptadores `web/` (com `@RestControllerAdvice` próprio, ADR 033/035) e `kafka/` dentro do próprio módulo. `infrastructure/` fica restrito ao transversal: `/health`, idempotência HTTP, escrita (`OutboxService`) e publicação (`OutboxPublisherJob`) do outbox (ADR 035). Fronteiras travadas por ArchUnit (ADR 029).

### 5.2 MyBatis (SQL explícito)

Sem JPA/Hibernate. Leitura concorrente e escrita com SQL explícito, só `#{}`:

```xml
<mapper namespace="dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper">
    <select id="lockBalancesForUpdate" resultType="dev.pedrolucazx.aetherpay.accounting.domain.BalanceRecord">
        SELECT account_id, available_balance, credit_limit, credit_used, credit_reserved, version, updated_at
        FROM balance_records
        WHERE account_id IN <foreach item="id" collection="accountIds" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY account_id ASC
        FOR UPDATE
    </select>
</mapper>
```

### 5.3 Transactional Outbox com Kafka

1. Mudança de estado e inserção em `transactional_outbox` no mesmo `COMMIT`.
2. `@Scheduled` (pool isolado) publica `PENDING` por `created_at ASC` e marca `PUBLISHED`.
3. Chave de partição: `transaction_uuid` (ordem por transação).

### 5.4 Tópicos Kafka

| Tópico | Chave | Evento | Semântica |
|---|---|---|---|
| `aetherpay.payments.authorized` | `transaction_uuid` | `PaymentAuthorizedEvent` | At-least-once, consumidor idempotente |
| `aetherpay.payments.captured` | `transaction_uuid` | `PaymentCapturedEvent` | Dispara agenda/split e emissão fiscal |
| `aetherpay.payments.refunded` | `transaction_uuid` | `PaymentRefundedEvent` | Ajusta agenda e dispara cancelamento/devolução fiscal |
| `aetherpay.payments.disputed` | `transaction_uuid` | `PaymentDisputedEvent` | Retenção preventiva |
| `aetherpay.payments.dispute-resolved` | `transaction_uuid` | `DisputeResolvedEvent` | Libera retenção ou executa clawback; fiscal se perdida |
| `aetherpay.card-network.settlement` | `transaction_uuid` | `CardNetworkSettlementEvent` | Conciliação da liquidação (RF-03) |
| `aetherpay.fiscal.emissao` | `transaction_uuid` | `FiscalIssuanceCommand` | Fila assíncrona desacoplada da liquidação |
| `aetherpay.fiscal.dead-letter` | `transaction_uuid` | `FiscalExhaustedEvent` | Falha terminal após retentativas |

## 6. Endpoints de Simulação e Auditoria

Disponíveis apenas no profile `chaos` (ver `docs/SECURITY.md`).

### 6.1 Simulação

- `POST /simulators/v1/payments/process` — header `X-Simulator-Action: FORCE_TIMEOUT | FORCE_INSUFFICIENT_LIMIT | FORCE_OUT_OF_ORDER | SUCCESS`.
- `POST /simulators/v1/pix/expired-settlement` — envia recebimento Pix 2h após o `expires_at`.
- `POST /simulators/v1/pix/receipt` — envia recebimento Pix arbitrário (`txid`, `amount_cents`, `end_to_end_id`).
- `POST /simulators/v1/sefaz/mock-outage` — taxa de erro/latência da SEFAZ simulada (HTTP 500, timeout 15s, rejeição de schema).
- `POST /simulators/v1/disputes/{transactionUuid}/resolve` — força `WON` ou `LOST`.
- `POST /simulators/v1/card-network/settlement` — envia liquidação da bandeira (`transactionUuid`, `settledAmountCents`, `settlementDate`).

### 6.2 Auditoria (ADR 020)

- `GET /simulators/v1/audit/ledger/verify-invariants` → sempre `200`:
  ```json
  {"divergent": false, "checkedAccounts": 42, "diffs": []}
  ```
  Cada item de `diffs`: `accountId`, `ledgerBalanceCents`, `recordedBalanceCents`, `differenceCents`. Também verifica Σ DEBIT = Σ CREDIT por `posting_id`. `500` só para erro inesperado.

## 7. Plano de Execução por Ondas

| Onda | Período | Foco | Entregáveis e critérios de aceite |
|---|---|---|---|
| 1 | 16/12/2026 – 08/01/2027 | Core contábil e autorização | Docker Compose (MySQL, Redis, Kafka); rename para `dev.pedrolucazx.aetherpay`; contas, saldos, plano de contas e ledger com `posting_key`; crédito (autorizar/capturar/void) e débito com lock ordenado; fatura aberta com visão imediata; Pix (cobrança, casado, expiração) |
| 2 | 09/01 – 26/01/2027 | Idempotência, auth, estornos, disputas | Filtro de idempotência (Redis + MySQL); autenticação dos clientes da API (Keycloak, client credentials) e isolamento entre lojistas; pagamento de fatura (total ou parcial, sem juros); estorno parcial/total; disputas com retenção, WON/LOST, clawback e taxa; Pix atrasado/divergente/desconhecido com devolução; fechamento de fatura; expiração automática de autorização (job); conciliação da liquidação da bandeira (RF-03); consumidores imunes a duplicata/fora de ordem |
| 3 | 27/01 – 12/02/2027 | Split, repasses, parcelado, fiscal | Split com resíduo; MDR e agenda D+X; crédito parcelado sem juros; outbox worker; módulo fiscal (emissão, janela, cancelamento/devolução, DLQ); webhook para o lojista (HMAC, retry, DLQ); portal de documentação da API no GitHub Pages (OpenAPI + guias de auth, idempotência e webhook) |
| 4 | 13/02 – 28/02/2027 | Caos e carga | Simuladores completos; concorrência massiva multi-thread; auditoria de invariantes até o último centavo; relatório final de arquitetura |
| 5 (extensão) | 03/2027 – 04/2027 | Arranjo aberto e dinheiro saindo | Cartão de emissor externo aceito no lojista AetherPay; cartão AetherPay autorizado em adquirente externa (pedido de autorização vindo da bandeira); Pix enviado da conta do comprador com estado incerto e reconciliação |

## 8. Riscos de Engenharia e Mitigações

### 8.1 Sobrecarga humana
Janela diária com encerramento em 4h; pausas em 24/12, 25/12, 31/12 e 01/01; escopo sem GUI.

### 8.2 Corridas e deadlocks
Ordenação de chaves antes de `FOR UPDATE`; `innodb_lock_wait_timeout = 3`; transações curtas.

### 8.3 Duplicidade por Kafka redundante ou tardio
`posting_key UNIQUE` em `ledger_entries` (violação = evento já aplicado → ACK sem efeito) e validação de transição pela máquina de estados.

### 8.4 Bloqueio por indisponibilidade fiscal
Ciclo fiscal totalmente assíncrono; liquidação não depende da nota; DLQ para falha terminal.

## 9. Fora de Escopo (v1.2)

Juros/rotativo/IOF, parcelado com juros, saque do lojista para banco externo, MED do Pix, captura parcial, contrato de MDR por lojista, NFS-e da taxa cobrada do lojista, certificado digital e SEFAZ reais, múltiplas moedas, frontend e portal do lojista, POS, microsserviços (salvo ADR). Motivo de cada item: `docs/ESCOPO.md`.
