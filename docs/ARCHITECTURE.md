# Arquitetura

Alvo definido em `requirements/03-spec.md` §5. Esta página resume o alvo e registra o estado atual.

## Estado atual (2026-12-22)

Spring Boot 4.2.0 Web MVC, Java 21, pacote raiz `dev.pedrolucazx.aetherpay`. `infrastructure/` mantém `GET /health` (`web/`, `service/`) e a escrita síncrona em `transactional_outbox` (`OutboxService` / `OutboxMapper`, ADR 035). Os módulos `accounting` e `payment` (débito) estão implementados:

- `accounting/`: `domain/` (`Account`, `Balance`, `Posting`, `LedgerEntry` e enums; Java puro), `repository/` (`AccountMapper`, `BalanceMapper`, `LedgerMapper`), `service/` (`PostingService` com `post` e `lockBalances`, `AccountService` com `create`, `get`, `ledger`, `balance`, `systemAccountId` e `findReference`, mais `AccountReference` e espelhos com `EnumParityTest`, ADR 034) e `web/` (`AccountController` e `AccountExceptionHandler` global, ADR 033).
- `payment/`: `domain/` (`Transaction`, `TransactionStatus`, `PaymentMethod`, `PaymentException`, `PaymentRejectedException`, `PaymentErrorCode`; Java puro), `repository/` (`TransactionMapper`), `service/` (`PaymentService` sem `@Transactional`, `DebitCaptureService` `@Transactional`, `PayCommand`, `PaymentCapturedEvent`) e `web/` (`PaymentController` em `POST /payments` e `PaymentExceptionHandler` restrito ao controller com `@Order(Ordered.HIGHEST_PRECEDENCE)`). Idempotência do débito usa o `UNIQUE` de `transactions.idempotency_key` até o filtro da Onda 2 (ADR 035); eventos de captura ficam `PENDING` no outbox até a #14.

Flyway aplica `V1` (schema accounting), `V2` (triggers append-only em `ledger_entries`), `V3` (seed das 5 contas `SYSTEM`), `V4` (`transactions` com 4 `CHECK`s), `V5` (`transactional_outbox`) e `V6` (`fk_ledger_transaction`) no MySQL. Fronteiras travadas por ArchUnit (`ArchitectureRulesTest` A1–A6). Redis e Kafka seguem sem uso no código; `compose.yaml` sobe MySQL, Redis e Kafka (perfis `dev`/`test`/`chaos`, mesmos três serviços).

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

Pacote raiz `dev.pedrolucazx.aetherpay` (ADR 021). Três pilares trabalham juntos (ADR 004, 029):

- **Monólito Modular:** deploy único, 6 módulos (`accounting`, `payment`, `settlement`, `fiscal`, `infrastructure`, `simulator`). Cada módulo de domínio é dono do próprio código e das próprias tabelas.
- **DDD:**
  - *Estratégico:* Bounded Contexts mapeados 1:1 para os 4 módulos de domínio, cada um com sua linguagem ubíqua (`docs/GLOSSARY.md`) e suas tabelas.
  - *Tático:* Value Objects imutáveis (`Money` em `long` centavos), enums de máquina de estado e invariantes dentro de `<módulo>/domain/`.
- **Clean Architecture pragmática:** os 4 anéis existem dentro de cada módulo, sem interfaces de boundary:

| Anel | Onde | Conteúdo |
|---|---|---|
| Núcleo | `<módulo>/domain/` | Java puro: entidades, Value Objects, estados, regras |
| Casos de uso | `<módulo>/service/` | Coordenação, `@Transactional`, lock ordenado `account_id ASC` |
| Adaptadores | `<módulo>/web/`, `repository/`, `kafka/` | Entrada (controller, consumer) e saída (mapper MyBatis, produtor); `web/` e `kafka/` só existem quando o módulo expõe endpoint ou consome evento |
| Drivers/frameworks | `infrastructure/` + libs | Só o transversal: `/health` (`infrastructure/web/`), filtro de idempotência, `@RestControllerAdvice` global quando aplicável (ou por módulo, ADR 033/035), escrita (`OutboxService`, ADR 035) e publicação (`OutboxPublisherJob`) do outbox, configs MyBatis/Redis/Kafka |

**Fluxo de execução em runtime** (borda → núcleo → borda):

```text
web/ | kafka/  →  service/  →  domain/  →  service/  →  repository/ (MySQL) | outbox
```

**Direção de dependência no código** (sempre para dentro):

```text
web/, kafka/  →  service/  →  repository/  →  domain/
                  service/  →  domain/
```

`service/` chama `repository/` e usa `domain/`; `domain/` não conhece ninguém. O fluxo vai e volta, a dependência não.

### Regras de dependência

- `domain/` não depende de Spring, MyBatis, Kafka, Redis, Servlet nem Jackson.
- Dependência de código só para dentro: `web/` e `kafka/` dependem de `service/`; `service/` usa os Mappers concretos de `repository/` (sem porta/interface, ADR 029); `repository/` depende só de `domain/`. Nunca o contrário.
- Classe de módulo de negócio só existe dentro de `{domain,service,repository,web,kafka}`; `infrastructure` é isento (ADR 030).
- Módulo não acessa o mapper/tabela de outro módulo; integra por serviço público do módulo ou por evento.
- `fiscal` e `settlement` reagem a eventos; não são chamados de forma síncrona no caminho de autorização.
- `simulator` nunca é dependência de módulo de domínio.
- Endpoints e consumers de negócio vivem no próprio módulo; `infrastructure/` não importa módulo de domínio.
- **Validação automática (ArchUnit, ADR 029):** as regras acima viram testes que rodam no `./mvnw test` (entram na Onda 1, sem subir Spring/Docker).

## Fluxo de autorização (síncrono)

1. Requisição com chave de idempotência → filtro consulta Redis/MySQL (`idempotency_records`, Onda 2); até lá, `POST /payments` usa `UNIQUE` em `transactions.idempotency_key` (ADR 035) e repetição devolve o resultado gravado.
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
