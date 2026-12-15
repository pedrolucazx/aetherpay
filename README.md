# aetherpay

**AetherPay** — motor backend de pagamentos, ledger contábil, disputas, split e ciclo fiscal assíncrono (laboratório de engenharia, sem frontend). Requisitos em `docs/requirements/`, regras para agentes em `AGENTS.md`.

## Stack atual

- Java 21
- Spring Boot 4.2.0 (Spring Web MVC)
- Maven Wrapper (`./mvnw`)
- JUnit 5 e MockMvc
- SpringDoc OpenAPI 3.2.1 (Swagger UI)

## Estrutura

```text
src/main/java/dev/pedrolucazx/payments/
├── application/          # Casos de uso e serviços de aplicação, desacoplados de HTTP
└── infrastructure/
    └── web/              # Controladores REST e contratos de resposta
```

## Pré-requisitos

- JDK 21

## Como rodar e testar

```bash
# Executar testes
./mvnw test

# Subir aplicação localmente
./mvnw spring-boot:run
```

## Endpoints disponíveis

Com a aplicação rodando em `http://localhost:8080`:

- `GET /health` — verificação de disponibilidade (`{"service":"aetherpay","status":"UP"}`)
- `GET /swagger-ui.html` — interface interativa do Swagger UI
- `GET /v3/api-docs` — especificação OpenAPI em JSON

## Documentação

- `AGENTS.md` — regras para agentes de IA e fonte de verdade
- `docs/` — PRD, arquitetura, API, segurança, estilo, testes e decisões (ADR)

### Produto

- [`docs/DIAGRAMS.md`](docs/DIAGRAMS.md) — diagramas Mermaid: módulos, Kafka, máquinas de estado, sequências, ER e ledger
- [`docs/SCENARIOS.md`](docs/SCENARIOS.md) — cenários de aceite Dado/Quando/Então dos 7 casos de uso
- [`docs/GLOSSARY.md`](docs/GLOSSARY.md) — glossário PT ↔ EN/código
