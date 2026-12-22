ALTER TABLE ledger_entries
    ADD INDEX idx_ledger_transaction (transaction_id),
    ADD CONSTRAINT fk_ledger_transaction FOREIGN KEY (transaction_id) REFERENCES transactions(id);
