# Quickstart — validação de 002 accounting-ledger

Guia de validação; implementação fica em `tasks.md`. Comandos do projeto (`docs/TESTING.md`).

## Pré-requisitos

- Java 21, Docker rodando (os `*IT` usam Testcontainers MySQL 8; sem Docker o `verify` **falha**, não pula).
- `.env` local só se for subir a aplicação (`MYSQL_PASSWORD`); os testes não precisam.

## 1. Gate rápido (sem Docker)

```bash
./mvnw test
```

Esperado: domínio (`Posting`, `Balance`, barreiras por tipo, status, overflow), `AccountControllerWebTest`, paridade de enums, `ArchitectureRulesTest` (A1–A6 com as classes novas) e `AetherpayApplicationTests` (com os mappers mockados) verdes.

## 2. Gate completo (com Docker)

```bash
./mvnw verify
```

Esperado (cada item é um critério da spec):

| Critério | Prova |
|---|---|
| US1-1/2 lançamento balanceado e repetição | `PostingServiceIT`: 1 cópia das pernas, saldos mudam 1×, `duplicate = true` |
| US1-3/4/5 inválido, saldo/limite, `SYSTEM` negativo | `PostingServiceIT` + testes de domínio: nada gravado; `SYSTEM` aceita |
| FR-011 mesma chave, conteúdo diferente | `PostingServiceIT`: `POSTING_KEY_CONFLICT` |
| US2-1 banco novo | `SystemSeedIT`: 5 contas `SYSTEM`, `ACTIVE`, saldo 0 |
| US2-2/3/4 abertura e validação | `AccountServiceIT` + `AccountControllerWebTest` |
| `external_id` repetido | `AccountServiceIT`: mesmo payload → existente; divergente → `EXTERNAL_ID_CONFLICT` |
| US3 consulta e extrato | `AccountServiceIT`: último `balance_after` = saldo; ordem determinística; 404 sem detalhe interno |
| FR-013 append-only | `LedgerAppendOnlyIT`: `UPDATE`/`DELETE` por SQL cru → `SQLSTATE 45000` |
| SC-001 invariantes | consulta: Σ DEBIT = Σ CREDIT por `posting_id`; saldo = Σ pernas, para todas as contas tocadas |
| SC-002 / SC-004 concorrência | `PostingConcurrencyIT`: N execuções do mesmo lançamento = 1 efeito; contas em ordens opostas = 0 deadlock, 0 update perdido |

Pontos que **não** dependem de a feature estar "verde": se o `LedgerAppendOnlyIT` falhar na criação da trigger com ERRO 1419, aplicar `--log-bin-trust-function-creators=1` (research D6) e registrar no ADR 034.

## 3. Verificação manual opcional

```bash
docker compose --profile dev up -d
./mvnw spring-boot:run
curl -s -X POST localhost:8080/accounts -H 'Content-Type: application/json' \
  -d '{"externalId":"demo-chk","ownerExternalId":"cli-1","kind":"CHECKING"}'
curl -s localhost:8080/accounts/demo-chk
curl -s 'localhost:8080/accounts/demo-chk/ledger?page=0&size=50'
curl -s localhost:8080/accounts/SYSTEM:FEE_REVENUE
```

Esperado: `201` com saldo 0; `200` igual; extrato `items: []`; conta `SYSTEM` com `ownerExternalId: null`. Repetir o `POST` → `200`; trocar `kind` mantendo `externalId` → `409` com `code: EXTERNAL_ID_CONFLICT`.

## 4. Antes de abrir o PR (AGENTS.md, passo 4)

`./mvnw verify` verde → review independente (`adr-compliance-checker`, `code-reviewer`, `security-review`, `database-optimizer`) → revisão humana (risco Crítico) → só então `git push`. Docs afetados atualizados (plan → Conflicts #4).
