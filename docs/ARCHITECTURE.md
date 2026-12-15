# Arquitetura

Alvo definido em `requirements/03-spec.md` §5. Esta página resume o alvo e registra o estado atual.

## Estado atual (2026-12-15)

Spring Boot 4.2.0 Web MVC, Java 21, só `GET /health`. Pacotes `application/` e `infrastructure/web/` (camadas, anterior à spec). Sem banco, Redis, Kafka ou Docker Compose.

## Alvo

**Monólito modular** (ADR 004), um único deployable, módulos por domínio:

| Módulo | Responsabilidade | Requisitos |
|---|---|---|
| `accounting` | Plano de contas, ledger append-only, saldos, fatura do cartão, invariantes | RF-01, RF-03, RF-16, RF-17 |
| `payment` | Transação, máquinas de estado, autorização/captura, Pix (cobrança/recebimento), estornos, disputas | RF-02, RF-04..RF-09 |
| `settlement` | Split em bps, MDR, agenda D+X, parcelas, retenção e clawback | RF-10, RF-11, RF-18 |
| `fiscal` | Documento fiscal, consumo do Kafka, cliente SEFAZ (simulada) | RF-12..RF-14 |
| `infrastructure` | Config MyBatis/Kafka/Redis, idempotência, outbox publisher | RNFs |
| `simulator` | Endpoints de caos, webhooks, mock SEFAZ | RF-15 |

Pacote raiz `dev.pedrolucazx.aetherpay` (ADR 021). Dentro de cada módulo: `domain/`, `repository/` (mappers MyBatis), `service/` (spec §5.1).

### Regras de dependência

- `domain/` não depende de Spring, MyBatis nem Kafka.
- Módulo não acessa o mapper/tabela de outro módulo; integra por serviço público do módulo ou por evento.
- `fiscal` e `settlement` reagem a eventos; não são chamados de forma síncrona no caminho de autorização.
- `simulator` nunca é dependência de módulo de domínio.

## Fluxo de autorização (síncrono)

1. Requisição com chave de idempotência → filtro consulta Redis/MySQL (`idempotency_records`); repetição devolve a resposta gravada.
2. Abre transação de banco curta:
   - `SELECT ... FOR UPDATE` nas contas, em ordem `account_id ASC`
   - calcula capacidade por meio (spec §4.1: crédito = limite − usado − reservado; débito = saldo; Pix não verifica) → insuficiente = `422 INSUFFICIENT_FUNDS_OR_LIMIT`
   - grava `transactions`, `balance_records`, item na fatura aberta (crédito), lançamentos no ledger (só quando há movimento efetivo: captura; autorização só altera `credit_reserved`, ADR 012) e evento em `transactional_outbox`
   - `COMMIT`
3. Nenhuma chamada HTTP externa entre 2a e 2d.

## Fluxo assíncrono

```text
transactions + transactional_outbox (mesmo COMMIT)
        → OutboxPublisherJob (@Scheduled, ordem created_at)
        → Kafka (chave = transaction_uuid)
        → consumidores settlement / fiscal (idempotentes, at-least-once)
        → falha terminal → aetherpay.fiscal.dead-letter
```

Tópicos e semântica: spec §5.4.

## Transações e concorrência

- `innodb_lock_wait_timeout = 3`.
- Lock pessimista (`FOR UPDATE`) para saldo; coluna `version` como checagem adicional (spec §5.2).
- `@Transactional` só envolve escrita local.

## Infra local (Onda 1)

Docker Compose com MySQL 8, Redis 7.2+, Kafka 3.7+. Configuração externalizada (12-factor), preparada para Oracle Free Tier / AWS / Render.

## Compatibilidade a verificar

`mybatis-spring-boot-starter` 4.1.x declara suporte a Spring Boot 4.1; o repo está no 4.2.0. Validar ao adicionar a dependência (ver ADR 001).
