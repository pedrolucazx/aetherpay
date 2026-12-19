INSERT INTO accounts (external_id, owner_external_id, kind, system_code, status)
VALUES ('SYSTEM:ACQUIRER_CLEARING', NULL, 'SYSTEM', 'ACQUIRER_CLEARING', 'ACTIVE');
INSERT INTO balance_records (account_id) SELECT id FROM accounts WHERE system_code = 'ACQUIRER_CLEARING';

INSERT INTO accounts (external_id, owner_external_id, kind, system_code, status)
VALUES ('SYSTEM:PIX_CLEARING', NULL, 'SYSTEM', 'PIX_CLEARING', 'ACTIVE');
INSERT INTO balance_records (account_id) SELECT id FROM accounts WHERE system_code = 'PIX_CLEARING';

INSERT INTO accounts (external_id, owner_external_id, kind, system_code, status)
VALUES ('SYSTEM:PIX_SUSPENSE', NULL, 'SYSTEM', 'PIX_SUSPENSE', 'ACTIVE');
INSERT INTO balance_records (account_id) SELECT id FROM accounts WHERE system_code = 'PIX_SUSPENSE';

INSERT INTO accounts (external_id, owner_external_id, kind, system_code, status)
VALUES ('SYSTEM:FEE_REVENUE', NULL, 'SYSTEM', 'FEE_REVENUE', 'ACTIVE');
INSERT INTO balance_records (account_id) SELECT id FROM accounts WHERE system_code = 'FEE_REVENUE';

INSERT INTO accounts (external_id, owner_external_id, kind, system_code, status)
VALUES ('SYSTEM:SETTLEMENT_DIFFERENCES', NULL, 'SYSTEM', 'SETTLEMENT_DIFFERENCES', 'ACTIVE');
INSERT INTO balance_records (account_id) SELECT id FROM accounts WHERE system_code = 'SETTLEMENT_DIFFERENCES';
