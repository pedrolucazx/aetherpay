# AetherPay

Motor backend de pagamentos em **BRL** (crédito à vista e parcelado, débito e Pix) com ledger de partidas dobradas, split, chargebacks e emissão fiscal assíncrona. Sem frontend: o foco é consistência financeira sob concorrência.

## O que tem de interessante

- Dinheiro sempre em centavos (`BIGINT`), nunca ponto flutuante.
- Ledger append-only: todo lançamento soma zero e é idempotente por `posting_key`.
- Locks pessimistas na ordem `account_id ASC` para evitar deadlock.
- Idempotência na API, no Pix (`end_to_end_id`) e nos consumidores Kafka.
- Transactional Outbox + Kafka para settlement e fiscal.

## Arquitetura

Monólito modular (`payment`, `accounting`, `settlement`, `fiscal`, `simulator`) com DDD e Clean Architecture pragmática: o `domain/` de cada módulo é Java puro e as fronteiras são checadas por ArchUnit. Detalhes em [ARCHITECTURE.md](docs/ARCHITECTURE.md) e [ADR 029](docs/DECISIONS.md).

## Status

Bootstrap: Java 21 + Spring Boot, `GET /health`, módulo `accounting` (`/accounts` e extrato do ledger), pagamento no débito (`POST /payments`) e Swagger. Ainda não há entrada de saldo pela API (#30), então conta nova só recebe recusa por saldo. O roadmap (4 ondas, issues #1–#17) está no [Project](https://github.com/users/pedrolucazx/projects/11).

```bash
cp .env.example .env                           # obrigatório antes do spring-boot:run: MYSQL_PASSWORD não tem default no código
docker compose --profile dev up -d --wait      # MySQL 8, Redis 7.2 e Kafka 3.7 (KRaft) saudáveis
./mvnw spring-boot:run                         # sobe em :8080 (/health, Swagger em /docs)
docker compose --profile dev down -v           # derruba e limpa os volumes

./mvnw test      # unitários + ArchUnit, sem Docker
./mvnw verify    # inclui os *IT (Testcontainers), exige Docker
```

## Docs

[Escopo](docs/ESCOPO.md) · [PRD](docs/PRD.md) · [Spec](docs/requirements/03-spec.md) · [Arquitetura](docs/ARCHITECTURE.md) · [ADRs](docs/DECISIONS.md) · [Diagramas](docs/DIAGRAMS.md) · [Cenários](docs/SCENARIOS.md) · [Glossário](docs/GLOSSARY.md) · [API](docs/API.md) · [Testes](docs/TESTING.md)
