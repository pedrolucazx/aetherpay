CREATE TABLE accounts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    external_id VARCHAR(64) NOT NULL UNIQUE,
    owner_external_id VARCHAR(64) NULL,
    kind ENUM('CHECKING', 'CREDIT_CARD', 'MERCHANT', 'SYSTEM') NOT NULL,
    system_code ENUM('ACQUIRER_CLEARING', 'PIX_CLEARING', 'PIX_SUSPENSE', 'FEE_REVENUE', 'SETTLEMENT_DIFFERENCES') NULL UNIQUE,
    status ENUM('ACTIVE', 'BLOCKED', 'SUSPENDED') NOT NULL DEFAULT 'ACTIVE',
    statement_closing_day TINYINT NULL,
    statement_due_day TINYINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT ck_account_card_days CHECK (kind = 'CREDIT_CARD' OR (statement_closing_day IS NULL AND statement_due_day IS NULL)),
    CONSTRAINT ck_account_card_range CHECK (statement_closing_day IS NULL OR statement_closing_day BETWEEN 1 AND 28),
    CONSTRAINT ck_account_due_range CHECK (statement_due_day IS NULL OR statement_due_day BETWEEN 1 AND 28),
    CONSTRAINT ck_account_system CHECK ((kind = 'SYSTEM') = (system_code IS NOT NULL)),
    CONSTRAINT ck_account_owner CHECK ((kind = 'SYSTEM') = (owner_external_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE balance_records (
    account_id BIGINT PRIMARY KEY,
    available_balance BIGINT NOT NULL DEFAULT 0,
    credit_limit BIGINT NOT NULL DEFAULT 0,
    credit_used BIGINT NOT NULL DEFAULT 0,
    credit_reserved BIGINT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_balance_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    CONSTRAINT ck_balance_credit CHECK (credit_used >= 0 AND credit_reserved >= 0 AND credit_limit >= 0 AND credit_used + credit_reserved <= credit_limit)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE ledger_entries (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    entry_uuid VARCHAR(64) NOT NULL UNIQUE,
    posting_id VARCHAR(64) NOT NULL,
    leg_count SMALLINT NOT NULL,
    posting_key VARCHAR(160) NOT NULL UNIQUE,
    transaction_id BIGINT NULL,
    pix_receipt_id BIGINT NULL,
    account_id BIGINT NOT NULL,
    entry_type ENUM('DEBIT', 'CREDIT') NOT NULL,
    operation_type ENUM('PURCHASE_CAPTURE', 'PIX_RECEIPT', 'PIX_RETURN', 'SETTLEMENT_PAYOUT',
                        'FEE_DEDUCTION', 'REFUND', 'CHARGEBACK_CLAWBACK', 'CHARGEBACK_FEE',
                        'SETTLEMENT_ADJUSTMENT') NOT NULL,
    amount_cents BIGINT NOT NULL,
    balance_after_cents BIGINT NOT NULL,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ledger_account FOREIGN KEY (account_id) REFERENCES accounts(id),
    CONSTRAINT ck_ledger_ref CHECK ((transaction_id IS NULL) <> (pix_receipt_id IS NULL)),
    CONSTRAINT ck_ledger_amount CHECK (amount_cents > 0),
    CONSTRAINT ck_ledger_leg_count CHECK (leg_count >= 2),
    INDEX idx_ledger_account_created (account_id, created_at),
    INDEX idx_ledger_posting (posting_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
