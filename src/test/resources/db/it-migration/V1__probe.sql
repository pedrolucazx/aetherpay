-- Somente para DatasourceCompatibilityIT: prova Flyway aplicando e MyBatis lendo no MySQL real.
CREATE TABLE it_probe (
    id    BIGINT      NOT NULL PRIMARY KEY,
    label VARCHAR(32) NOT NULL
);
INSERT INTO it_probe (id, label) VALUES (1, 'aetherpay');
