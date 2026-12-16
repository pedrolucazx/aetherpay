# Estilo de código

Convenções do código atual + as obrigatórias da spec. Sem formatter/linter configurado ainda; até haver, siga o arquivo vizinho.

## Geral

- Indentação com tab (padrão dos fontes atuais).
- Injeção por construtor, campo `private final`. Sem `@Autowired` em campo no código de produção.
- DTO de request/response é `record`.
- Sem abstração especulativa: nada de interface com uma implementação, factory para um produto, config para valor fixo.
- Reusar antes de criar.

## Camadas e pacotes

- `<módulo>/domain/` não importa framework (Spring, MyBatis, Kafka, Jackson, Servlet).
- `<módulo>/web/` recebe DTO `record` e delega fino ao `<módulo>/service/`; sem regra de negócio no controller.
- `<módulo>/service/` coordena `@Transactional` e locks, chamando `domain/` e `repository/`. Sem interface de boundary especulativa (`InputBoundary`, `Presenter`), na linha do bullet de uma implementação só.
- Controller/consumer de negócio fica no próprio módulo; `infrastructure/` só tem o transversal (ADR 029).

## Dinheiro

- `long` em centavos, nome com sufixo `Cents` (`amountCents`, `refundedAmountCents`), espelhando as colunas `*_cents`.
- Divisão de valor só pelo algoritmo de split (spec §4.2): `Math.floorDiv` e resíduo explícito. Nunca `/` em `double`.
- Aritmética com risco de overflow (soma de muitos valores) usa `Math.addExact`/`multiplyExact`.

## Estados

- Cada máquina de estados (spec §2) é um `enum` que sabe suas transições válidas (ex.: `boolean canTransitionTo(Status next)`).
- Mudança de estado passa por um único método do domínio; nunca `setStatus` solto.

## Persistência (MyBatis)

- Mapper por módulo em `<módulo>/repository/*Mapper`.
- SQL explícito; só `#{}`.
- Query de lock termina em `FOR UPDATE` e recebe IDs já ordenados.
- Nome de coluna em `snake_case`, propriedade Java em `camelCase` (`mapUnderscoreToCamelCase`).

## Nomes

| Item | Convenção | Exemplo |
|---|---|---|
| Classe | PascalCase, sufixo pelo papel | `PaymentAuthorizationService`, `LedgerMapper` |
| Método / variável | camelCase | `lockBalanceForUpdate` |
| Constante | UPPER_SNAKE_CASE | |
| Tabela / coluna | snake_case plural / snake_case | `ledger_entries.amount_cents` |
| Tópico Kafka | `aetherpay.<domínio>.<evento>` | `aetherpay.payments.captured` |
| Evento | `<Algo>Event` / comando `<Algo>Command` | `PaymentCapturedEvent` |
| Código de erro | UPPER_SNAKE_CASE | `INSUFFICIENT_FUNDS_OR_LIMIT` |
| Método de teste | camelCase descritivo em português | `estornoParcialNaoExcedeCapturado` |

## Idioma

Código em inglês; documentação, `@Tag`/`@Operation`, nomes de teste e mensagens em português.

## Erros

- Não engolir exceção; não capturar `Exception` genérica sem relançar ou tratar.
- Erro de negócio é exceção de domínio com código; tradução para HTTP centralizada em `@RestControllerAdvice`.

## Comentários

Só para o porquê, trade-off ou comportamento não óbvio (ex.: por que a ordem do lock importa).

## Pendências

- Formatter (Spotless + google-java-format ou palantir) — ADR quando adotar.
