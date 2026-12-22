# Feature Specification: Pagamento no débito com captura imediata

**Feature Branch**: `003-debit-payment`

**Created**: 2026-12-22

**Status**: Draft

**Input**: User description: "https://github.com/pedrolucazx/aetherpay/issues/3 (spec em specs/003-debit-payment)" — `[Onda 1] Pagamento Debito: autorizacao/captura imediata com lock ordenado account_id ASC` (RF-02, RF-04, RF-05; ADR 007, 010, 011, 029; `docs/requirements/03-spec.md` §1.3, §2.1, §4.0, §4.1). Risco: **Crítico**. Depende de #2.

## Clarifications

### Session 2026-12-22

- Q: O evento da captura é gravado nesta feature ou na #14? → A: Gravado aqui em `transactional_outbox`; worker e publicação ficam na #14 (FR-019).
- Q: Mesma chave de idempotência com conteúdo diferente: 409 ou 422? → A: `409` (FR-015).
- Q: Como a conta `CHECKING` recebe saldo? → A: Fora de escopo; só os testes creditam, por lançamento balanceado (FR-022).
- Q: Lojista `BLOCKED` ou `SUSPENDED` recusa a venda? → A: Sim, `REJECTED` com `ACCOUNT_NOT_ACTIVE` (FR-006).
- Q: Código para tipo de conta errado? → A: `400 VALIDATION_ERROR`, sem criar transação (FR-009).
- Q: Conta não ativa e sem saldo: qual motivo prevalece? → A: `ACCOUNT_NOT_ACTIVE` (FR-006).
- Q: A recusa é gravada em transação própria ou na mesma do pagamento? → A: Na mesma, decidida sob o lock (FR-007, ADR 035).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Pagar no débito com saldo suficiente (Priority: P1)

O comprador paga um lojista usando a conta corrente. Se há saldo, o pagamento é concluído na hora: o valor sai da conta do comprador, fica registrado como devido ao lojista e o cliente da API recebe a confirmação da captura.

**Why this priority**: é o primeiro fluxo que movimenta dinheiro de ponta a ponta e a razão de existir da feature.

**Independent Test**: com uma conta `CHECKING` de saldo 2000, pagar 2000 e verificar transação `CAPTURED`, saldo 0 e um único lançamento balanceado de 2000.

**Acceptance Scenarios** (cenário C2.2, segunda metade):

1. **Given** uma conta `CHECKING` ativa com saldo 2000 e uma conta `MERCHANT` ativa, **When** o comprador paga exatamente 2000 no débito, **Then** a transação passa de `INITIATED` direto para `CAPTURED`, com valor capturado 2000, e o saldo do comprador fica 0.
2. **Given** o pagamento do cenário 1, **When** o ledger é consultado, **Then** existe exatamente um lançamento da captura, com débito de 2000 em `CHECKING` e crédito de 2000 em `ACQUIRER_CLEARING`, vinculado à transação.
3. **Given** o pagamento do cenário 1, **When** o saldo da conta `MERCHANT` é consultado, **Then** ele não mudou (o repasse ao lojista é da Onda 3).

---

### User Story 2 - Recusar pagamento sem capacidade (Priority: P1)

O comprador tenta pagar mais do que tem, ou com conta bloqueada. O pagamento é recusado com motivo explícito, nenhum dinheiro se move e a tentativa fica registrada para auditoria.

**Why this priority**: é o "menor teste que falha" da issue. Sem a recusa correta, a conta poderia ficar negativa.

**Independent Test**: com saldo 2000, tentar pagar 2500 e verificar a recusa, a transação `REJECTED` persistida, o saldo intacto e nenhum lançamento.

**Acceptance Scenarios** (cenário C2.2, primeira metade):

1. **Given** uma conta `CHECKING` com saldo 2000, **When** o comprador tenta pagar 2500, **Then** a resposta é `422` com código `INSUFFICIENT_FUNDS_OR_LIMIT` e o identificador da transação, que fica registrada como `REJECTED` com o motivo.
2. **Given** a recusa do cenário 1, **When** saldo e ledger são consultados, **Then** o saldo continua 2000 e nenhum lançamento foi gravado.
3. **Given** uma conta `CHECKING` `BLOCKED` ou `SUSPENDED` com saldo suficiente, **When** o comprador tenta pagar, **Then** a resposta é `422` com código `ACCOUNT_NOT_ACTIVE`, a transação fica `REJECTED` e nada se move.
4. **Given** uma transação `REJECTED`, **When** o comprador tenta um novo pagamento dentro do saldo com outra chave de idempotência, **Then** uma nova transação é capturada e a recusada não muda.

---

### User Story 3 - Repetir a requisição sem pagar duas vezes (Priority: P2)

O cliente da API perde a resposta (timeout, queda de rede) e reenvia o mesmo pagamento com a mesma chave de idempotência. O comprador é cobrado uma única vez e o cliente recebe o resultado original.

**Why this priority**: regra inegociável 7. A proteção precisa existir antes do filtro geral da Onda 2, porque aqui já há dinheiro.

**Independent Test**: enviar o mesmo pagamento duas vezes, em sequência e em paralelo, e verificar uma transação, um lançamento, um débito no saldo e respostas iguais.

**Acceptance Scenarios**:

1. **Given** um pagamento capturado, **When** a mesma requisição chega de novo com a mesma chave, **Then** a resposta traz o resultado original e não há nova transação, lançamento ou mudança de saldo.
2. **Given** um pagamento recusado por saldo, **When** a conta recebe saldo e a mesma requisição chega com a mesma chave, **Then** a resposta é a recusa original; para tentar de novo, o cliente usa outra chave.
3. **Given** duas requisições idênticas simultâneas com a mesma chave, **When** ambas são processadas, **Then** existe uma só transação com um só efeito financeiro.
4. **Given** uma chave já usada, **When** ela chega com conteúdo diferente (comprador, lojista ou valor), **Then** a requisição é rejeitada como conflito de chave e nada é gravado.
5. **Given** uma requisição sem chave de idempotência, **When** ela chega, **Then** é rejeitada como entrada inválida e nada é gravado.

---

### User Story 4 - Pagamentos simultâneos disputando o mesmo saldo (Priority: P2)

Dois pagamentos chegam ao mesmo tempo para a mesma conta e só há saldo para um. Exatamente um é aprovado.

**Why this priority**: garante RF-05 sob concorrência real. Depende das histórias 1 e 2.

**Independent Test**: com saldo 5000, disparar em paralelo dois pagamentos de 3000 com chaves diferentes e verificar um `CAPTURED`, um `REJECTED` e saldo 2000.

**Acceptance Scenarios** (C2.3 adaptado para débito):

1. **Given** uma conta `CHECKING` com saldo 5000, **When** dois pagamentos de 3000 com chaves diferentes chegam ao mesmo tempo, **Then** exatamente um fica `CAPTURED`, o outro fica `REJECTED` com `INSUFFICIENT_FUNDS_OR_LIMIT` e o saldo final é 2000.
2. **Given** vários compradores pagando ao mesmo tempo, **When** todos os pagamentos terminam, **Then** não houve deadlock e o saldo de cada conta é igual ao resultado dos seus lançamentos.

---

### Edge Cases

- **Conta de comprador ou lojista inexistente**: `404 ACCOUNT_NOT_FOUND`; nenhuma transação é criada, pois não há conta a vincular.
- **Tipo de conta errado** (origem que não é `CHECKING`, destino que não é `MERCHANT`): `400 VALIDATION_ERROR`, sem criar transação.
- **Conta não ativa e saldo insuficiente ao mesmo tempo**: o status é verificado primeiro; o motivo é `ACCOUNT_NOT_ACTIVE`.
- **Entrada inválida** (valor zero, negativo ou decimal, meio de pagamento diferente de `DEBIT_CARD`, mais de uma parcela): entrada recusada, sem criar transação.
- **Conta `MERCHANT` bloqueada ou suspensa**: a venda é recusada (`REJECTED`, `ACCOUNT_NOT_ACTIVE`).
- **Falha técnica no meio do processamento** (espera por lock acima de 3 s, queda do banco): não é recusa de negócio. Não grava `REJECTED`, não deixa efeito parcial, e o cliente pode repetir com a mesma chave.
- **Transição de estado fora da spec §2.1** (ex.: capturar uma transação `REJECTED`): rejeitada pelo domínio, sem efeito financeiro.

## Requirements *(mandatory)*

### Functional Requirements

**Pagamento e captura**

- **FR-001**: O sistema MUST aceitar pagamento no débito por `POST /payments`, informando conta do comprador, conta do lojista, valor em centavos e meio `DEBIT_CARD`. As contas são identificadas pelo `external_id` (ADR 034). Não há valor máximo próprio: o teto é o saldo do comprador.
- **FR-002**: O sistema MUST aprovar o pagamento quando o saldo disponível da conta `CHECKING` for maior ou igual ao valor (ADR 011), levando a transação de `INITIATED` direto para `CAPTURED`, com valor capturado igual ao solicitado e data da captura.
- **FR-003**: Toda captura MUST gerar exatamente um lançamento `PURCHASE_CAPTURE`: débito do valor em `CHECKING` do comprador e crédito do mesmo valor em `ACQUIRER_CLEARING`, vinculado à transação e com `posting_key` única por perna (spec §4.0, ADR 012).
- **FR-004**: Estado da transação, saldos, lançamento e evento da captura MUST ser gravados de forma atômica: tudo ou nada.
- **FR-005**: Valores MUST trafegar e ser guardados como inteiro em centavos, sem conversão decimal.

**Recusa**

- **FR-006**: Saldo insuficiente MUST resultar em `422` com código `INSUFFICIENT_FUNDS_OR_LIMIT` e transação `REJECTED`; conta do comprador ou do lojista `BLOCKED` ou `SUSPENDED` MUST resultar em `422` com código `ACCOUNT_NOT_ACTIVE` e transação `REJECTED`. Quando os dois motivos valem, prevalece `ACCOUNT_NOT_ACTIVE`. A resposta MUST NOT dizer se a conta não ativa é a do comprador ou a do lojista.
- **FR-007**: A transação `REJECTED` MUST ser gravada com o código do motivo na mesma transação de banco em que a recusa foi decidida, sob o lock dos saldos (ADR 035), e MUST NOT alterar saldo nem ledger.
- **FR-008**: A resposta de sucesso e a de recusa MUST trazer o identificador público e o estado da transação. Identificadores internos MUST NOT sair pela API.
- **FR-009**: Entrada inválida, conta inexistente e tipo de conta incompatível MUST ser rejeitados sem criar transação: `400 VALIDATION_ERROR` para entrada inválida e tipo incompatível, `404 ACCOUNT_NOT_FOUND` para conta inexistente. A precedência entre erros MUST ser: formato da entrada, chave já usada, conta inexistente, tipo de conta, status da conta, saldo.
- **FR-010**: Erros MUST seguir Problem Details com `code` de domínio estável (ADR 033) e MUST NOT expor stack trace, SQL ou nome de classe. Exceção: `406` por `Accept` incompatível sai sem `code`, recusado antes de processar.

**Estados**

- **FR-011**: O domínio MUST validar toda mudança de estado contra a tabela da spec §2.1 e rejeitar transição não listada, como erro interno, porque nenhum pedido do cliente chega a esse caso. Esta feature exercita apenas `INITIATED → CAPTURED` e `INITIATED → REJECTED`.
- **FR-012**: Nenhuma transação de débito MUST permanecer `INITIATED` depois da resposta ao cliente. Só o estado final é gravado; a passagem por `INITIATED` é validada no domínio e não precisa ficar registrada.

**Idempotência**

- **FR-013**: `POST /payments` MUST exigir chave de idempotência de 1 a 128 caracteres ASCII visíveis, sem espaço; sem ela, a requisição é rejeitada. A chave é global e não expira, até existir cliente autenticado (Onda 2). Ela só é consumida quando uma transação é gravada: depois de `400`, `404` ou falha técnica sem gravação, continua livre.
- **FR-014**: Repetir a mesma chave com o mesmo conteúdo MUST devolver o resultado original (captura ou recusa), sem novo efeito, inclusive com requisições simultâneas. Nesta feature o estado gravado é final para o débito; preservar a resposta original após estorno ou disputa é requisito da #7 e da #10 (ADR 035).
- **FR-015**: A mesma chave com conteúdo diferente MUST ser rejeitada sem gravar nada, com `409`, como o ADR 032 faz em `POST /accounts`. Conteúdo é comprador, lojista, valor, meio e parcelas (ausente equivale a 1). Nesta feature, meio ou parcelas fora do débito à vista dão `400` antes, pela precedência do FR-009; passam a gerar `409` quando a #4 aceitar outros valores.

**Concorrência**

- **FR-016**: A verificação de saldo e o débito MUST ocorrer sob o mesmo lock, com contas travadas em ordem crescente de `account_id` (ADR 007), e `CHECKING` MUST NOT ficar negativa em nenhuma hipótese. O status das contas é lido antes do lock, porque nenhuma operação altera status hoje; a feature que criar essa operação MUST trazer a leitura para dentro do lock.
- **FR-017**: Falha técnica, incluindo espera por lock acima de 3 s, MUST NOT ser registrada como recusa, MUST NOT deixar efeito parcial e MUST responder `503 SERVICE_UNAVAILABLE` quando vale repetir com a mesma chave ou `500 INTERNAL_ERROR` nos demais casos.
- **FR-018**: Nenhuma comunicação externa MUST ocorrer dentro da transação de banco.

**Evento e integridade**

- **FR-019**: A captura MUST gravar o evento de pagamento capturado em `transactional_outbox`, no mesmo commit da mudança de estado (regra inegociável 6). A publicação no Kafka fica para a #14; até lá, os eventos permanecem pendentes. O evento MUST trazer identificador da transação, comprador, lojista, meio, parcelas, valor capturado e data da captura, sem identificadores internos.
- **FR-020**: A referência do ledger à transação MUST passar a ter integridade garantida pelo banco, como previsto no ADR 034 para a feature que cria as transações. A referência a recebimento Pix fica para a #5. Se já existir lançamento sem transação correspondente, a migração MUST falhar, sem corrigir dados.
- **FR-021**: A camada de domínio de `payment` MUST ser Java puro, e o módulo MUST usar `accounting` só pela porta pública de serviço, com as fronteiras verificadas por teste de arquitetura.
- **FR-023**: O log de um pagamento MUST se limitar a identificador público da transação, estado e código de erro, e MUST NOT conter a chave de idempotência nem o corpo da requisição. Falha técnica pode registrar também a causa, desde que sem a chave: a mensagem de chave duplicada do MySQL traz o valor dela.

**Preparação de saldo**

- **FR-022**: A feature MUST NOT criar operação de entrada de saldo. Contas nascem com saldo zero; só os testes creditam `CHECKING`, por lançamento balanceado. A captura não é demonstrável só pela API até a #30, que trata da entrada de saldo.

### Key Entities *(include if feature involves data)*

- **Transação (Transaction)**: um pagamento e seu ciclo de vida. Tem identificador público, chave de idempotência única, conta de origem (`CHECKING`), conta de destino (`MERCHANT`), meio, valor, valor capturado, estado, motivo da recusa e data da captura.
- **Estado da transação (TransactionStatus)**: estados e transições da spec §2.1. No débito: `INITIATED`, `CAPTURED` e `REJECTED` (final).
- **Lançamento da captura**: lançamento de duas pernas já suportado pelo módulo `accounting` (#2), vinculado à transação.
- **Conta e saldo**: entidades existentes do módulo `accounting`, consumidas pela porta pública.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100% dos pagamentos com saldo suficiente e contas ativas terminam capturados na própria requisição, inclusive quando o valor é exatamente o saldo, ressalvada falha técnica (FR-017), que não deixa efeito e pode ser repetida com a mesma chave.
- **SC-002**: 100% das recusas deixam saldo e ledger idênticos ao estado anterior e ficam registradas com o motivo.
- **SC-003**: Repetir o mesmo pagamento, em sequência ou com pelo menos 8 requisições simultâneas, resulta em exatamente uma transação e um débito.
- **SC-004**: Em teste com pelo menos 8 pagamentos simultâneos sobre contas compartilhadas: 0 deadlocks, 0 saldos `CHECKING` negativos e 0 débitos perdidos.
- **SC-005**: Ao final de qualquer sequência de pagamentos, a soma dos débitos é igual à dos créditos em cada lançamento, e o saldo de cada conta bate com o ledger, ao centavo.
- **SC-006**: 100% das transições de estado não listadas na spec §2.1 são rejeitadas.

## Assumptions

**Fora de escopo**: crédito (#4), Pix (#5), filtro geral de idempotência (#6), estorno (#7), disputa (#10), split, MDR e agenda de repasse (#12), publicação de eventos no Kafka (#14), fiscal (#15), autenticação e isolamento entre lojistas (Onda 2) e consulta de pagamento (`GET /payments/{id}`, não pedida na issue).

**Auditoria da recusa**: nesta onda a transação `REJECTED` é consultada direto no banco; a consulta pela API fica para quando existir `GET /payments/{id}`.

**Padrões adotados**

- A chave vem no header `Idempotency-Key`, nome sugerido em `docs/API.md` e adotado pela #6. Até o filtro da Onda 2, a unicidade da chave na própria transação garante a regra 7, na mesma linha do ADR 032. Registrado no ADR 035.
- A repetição devolve o status e o corpo originais, conforme `docs/API.md`.
- Conta `MERCHANT` bloqueada ou suspensa recusa a venda. A spec §2.1 lista "conta bloqueada" como motivo de `REJECTED` sem distinguir comprador de lojista. O `accounting` não barra esse caso, porque a conta do lojista não participa do lançamento da captura; a verificação é do `payment`. Confirmado em 2026-12-22 (ver Clarifications).
- O recebedor é sempre um único lojista, com 100% do valor.
- `POST /payments` fica sem autenticação até a Onda 2 (ADR 031). O risco é aceito com a condição de `docs/SECURITY.md`: não expor a API publicamente sem proteção de rede.

**Dependências e riscos para o plano**

- Depende da porta pública de lançamentos da #2, que já trava os saldos em ordem de `account_id` e aplica as regras de saldo e status.
- Um erro de negócio nessa porta desfaz a transação do chamador (ADR 034). Por isso o `payment` decide a recusa sob o lock, antes de chamar o lançamento, e não depende do erro da porta (ADR 035).
- A integridade referencial do FR-020 pode quebrar testes da #2 que usam identificadores de transação arbitrários.
- Todo pagamento no débito trava a mesma conta `ACQUIRER_CLEARING`, o que serializa as capturas. É correto, mas limita a vazão; a medição fica para a #17.
