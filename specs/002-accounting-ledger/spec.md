# Feature Specification: Módulo accounting — contas, saldos, plano de contas e ledger append-only

**Feature Branch**: `002-accounting-ledger`

**Created**: 2026-12-19

**Status**: Draft

**Input**: User description: "https://github.com/pedrolucazx/aetherpay/issues/2" — `[Onda 1] Modulo accounting: contas, saldos, plano de contas e ledger append-only com posting_key` (RF-16; ADR 005, 006, 007, 012, 029; `docs/requirements/03-spec.md` §3 e §4.0). Risco: **Crítico**. Depende de #1.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Lançamento em partidas dobradas, idempotente (Priority: P1)

Os demais módulos (pagamento, repasse, fiscal) precisam registrar movimento de valor sem nunca perder nem duplicar um centavo. O módulo `accounting` recebe um lançamento (conjunto de pernas de débito e crédito de um mesmo evento), grava todas as pernas de forma atômica, atualiza o saldo das contas afetadas e devolve sempre o mesmo resultado se o mesmo evento chegar de novo.

**Why this priority**: é o coração contábil e o "menor teste que falha" da issue. Sem ele nenhum fluxo financeiro das Ondas 1–4 pode existir, e é a base da idempotência contábil (ADR 012).

**Independent Test**: gravar duas vezes o mesmo lançamento (mesma `posting_key` por perna) e verificar que existe uma única cópia das pernas no ledger, que os saldos mudaram uma vez só e que, para todo agrupador de lançamento, Σ débitos = Σ créditos.

**Acceptance Scenarios**:

1. **Given** contas existentes com saldos conhecidos, **When** um lançamento balanceado (Σ DEBIT = Σ CREDIT) é gravado, **Then** todas as pernas ficam registradas com o mesmo `posting_id`, cada saldo afetado muda exatamente pelo valor da perna e cada perna guarda o saldo resultante da conta.
2. **Given** um lançamento já gravado, **When** o mesmo lançamento (mesmas `posting_key`) é gravado de novo, **Then** nenhuma linha nova é criada, nenhum saldo muda e o chamador recebe indicação de que o lançamento já existia (não um erro de falha).
3. **Given** um lançamento cujas pernas não se equilibram (Σ DEBIT ≠ Σ CREDIT), com uma única perna, ou com valor ≤ 0, **When** a gravação é pedida, **Then** nada é gravado e o chamador recebe erro de domínio explícito.
4. **Given** um lançamento que deixaria uma conta `CHECKING` negativa, ou levaria `credit_used + credit_reserved` acima de `credit_limit`, **When** a gravação é pedida, **Then** nada é gravado (todas as pernas ou nenhuma) e o chamador recebe erro de domínio.
5. **Given** um lançamento que tenta debitar uma conta `SYSTEM` além do saldo, **When** a gravação é pedida, **Then** é aceito (saldo negativo permitido apenas em `SYSTEM`, e em `MERCHANT` nas situações da spec §4.0).

---

### User Story 2 - Plano de contas e abertura de contas (Priority: P2)

Quem opera a plataforma precisa que as contas `SYSTEM` do plano de contas existam desde o início (uma de cada: `ACQUIRER_CLEARING`, `PIX_CLEARING`, `PIX_SUSPENSE`, `FEE_REVENUE`, `SETTLEMENT_DIFFERENCES`) e que um cliente possa abrir contas dos tipos `CHECKING`, `CREDIT_CARD` e `MERCHANT` com saldo/limite inicial controlado.

**Why this priority**: sem contas não há lançamento; mas o registro de contas é simples e depende do P1 só para o saldo inicial.

**Independent Test**: subir o sistema vazio e verificar que as cinco contas `SYSTEM` existem com saldo zero; criar uma conta de cada tipo de cliente e consultá-la.

**Acceptance Scenarios**:

1. **Given** um banco novo, **When** a aplicação inicializa, **Then** existe exatamente uma conta `SYSTEM` para cada código do plano de contas, todas ativas e com saldo zero.
2. **Given** dados válidos, **When** o cliente cria uma conta `CHECKING` ou `MERCHANT`, **Then** a conta nasce `ACTIVE` com saldo zero e é devolvida com seu identificador externo.
3. **Given** dados válidos de cartão, **When** o cliente cria uma conta `CREDIT_CARD` informando limite, dia de fechamento e dia de vencimento (1–28), **Then** a conta nasce com `credit_used = 0`, `credit_reserved = 0` e o limite informado.
4. **Given** uma requisição inválida (tipo `SYSTEM`, dia fora de 1–28, limite negativo, campos de cartão em conta que não é cartão), **When** a criação é pedida, **Then** nada é criado e o erro é de validação/domínio explícito.
5. **Given** uma conta já criada, **When** o mesmo `external_id` é enviado de novo com o mesmo payload, **Then** a conta existente é devolvida (200) sem criar outra; com payload divergente, **Then** a resposta é conflito (409) (ADR 032).

---

### User Story 3 - Consultar conta e extrato do ledger (Priority: P3)

O cliente da API (e o operador, na auditoria) precisa ver o estado de uma conta e a trilha imutável de lançamentos que a compõem, para provar que o saldo bate com o ledger.

**Why this priority**: leitura; sem ela a trilha não é verificável externamente, mas nenhum outro módulo depende dela.

**Independent Test**: com lançamentos gravados, consultar a conta e o extrato e verificar que o último `balance_after` do extrato é igual ao saldo da conta.

**Acceptance Scenarios**:

1. **Given** uma conta existente, **When** é consultada, **Then** retorna tipo, status, e os saldos relevantes ao tipo (saldo disponível, ou limite/usado/reservado para cartão), todos em centavos inteiros.
2. **Given** uma conta com lançamentos, **When** o extrato é consultado, **Then** as pernas vêm em ordem cronológica determinística, paginadas, cada uma com tipo da perna, valor, operação, saldo após e agrupador do lançamento.
3. **Given** um identificador de conta inexistente, **When** é consultado, **Then** a resposta é "não encontrado" sem expor detalhes internos.

---

### Edge Cases

- Mesma `posting_key` reaparecendo com conteúdo diferente (outra conta, outro valor): deve ser rejeitado como conflito, nunca tratado como duplicata silenciosa.
- Duas gravações concorrentes tocando as mesmas contas em ordens opostas: nunca pode haver deadlock nem perda de atualização (lock em ordem determinística de conta, `innodb_lock_wait_timeout = 3`).
- Duas gravações concorrentes do mesmo lançamento: exatamente uma efetiva; a outra reconhece como duplicata.
- Lançamento com várias pernas na mesma conta: saldo final correto e `balance_after` coerente por perna, na ordem das pernas.
- Conta `BLOCKED`/`SUSPENDED` recebendo lançamento: `CHECKING`/`CREDIT_CARD` recusam `DEBIT` (`ACCOUNT_NOT_ACTIVE`) e aceitam `CREDIT`; `MERCHANT`/`SYSTEM` aceitam tudo (ADR 034).
- Valor acima do máximo representável: erro, nunca overflow silencioso.
- Tentativa de alterar ou apagar uma entrada do ledger: inexistente na API do módulo; correção é lançamento compensatório referenciando a origem.

## Clarifications

### Session 2026-12-19

- Q: Origem de cada perna (`transaction_id`/`pix_receipt_id`), sendo que as tabelas são do `payment`? → A: colunas sem FK + `CHECK` de exatamente uma preenchida; FK promovida na feature de `payment` (FR-019).
- Q: Idempotência de `POST /accounts` antes do filtro da Onda 2? → A: `external_id` UNIQUE como chave natural (mesmo payload = devolve existente; divergente = 409), registrado no ADR 032.
- Q: Como garantir o ledger append-only? → A: trigger MySQL `BEFORE UPDATE`/`BEFORE DELETE` com `SIGNAL` + teste de integração (FR-013).
- Q (review-plan): enums da porta pública? → A: espelhos em `accounting/service/` + teste de paridade (ADR 034).
- Q (review-plan): `MERCHANT` negativo por quais operações? → A: `CHARGEBACK_CLAWBACK`, `CHARGEBACK_FEE`, `REFUND`; spec §4.0 corrigida (ADR 034).
- Q (review-plan): conta `BLOCKED`/`SUSPENDED`? → A: `CHECKING`/`CREDIT_CARD` recusam `DEBIT`, aceitam `CREDIT`; `MERCHANT`/`SYSTEM` aceitam tudo (ADR 034).
- Q (review-plan): idempotência do lançamento sem deadlock? → A: `INSERT` primeiro, classifica duplicata/conflito só em `DuplicateKeyException` (ADR 034).
- Q: Formato do corpo de erro? → A: Problem Details (RFC 9457) com campo `code` de domínio, registrado no ADR 033 (FR-018).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: O sistema MUST representar todo valor monetário como inteiro em centavos, sem nenhuma conversão decimal (R$ 10,50 = 1050).
- **FR-002**: O sistema MUST manter o plano de contas padrão com exatamente uma conta `SYSTEM` para cada um de `ACQUIRER_CLEARING`, `PIX_CLEARING`, `PIX_SUSPENSE`, `FEE_REVENUE` e `SETTLEMENT_DIFFERENCES`, criadas na inicialização de forma repetível sem duplicar.
- **FR-003**: O sistema MUST suportar contas dos tipos `CHECKING`, `CREDIT_CARD`, `MERCHANT` e `SYSTEM`, com status `ACTIVE`, `BLOCKED` ou `SUSPENDED`.
- **FR-004**: O sistema MUST permitir criar contas `CHECKING`, `CREDIT_CARD` e `MERCHANT` por `POST /accounts`; contas `SYSTEM` MUST NOT ser criáveis por essa rota. `external_id` MUST seguir `[A-Za-z0-9._:-]{1,64}` e `owner_external_id` (1–64) é obrigatório.
- **FR-005**: Conta `CREDIT_CARD` MUST ter limite e dias de fechamento/vencimento entre 1 e 28; esses campos MUST ser rejeitados nos demais tipos.
- **FR-006**: O sistema MUST manter, por conta, um registro de saldo atualizado atomicamente com a gravação das pernas: saldo disponível (`CHECKING`, `MERCHANT`, `SYSTEM`) e limite/usado/reservado (`CREDIT_CARD`).
- **FR-007**: O sistema MUST gravar lançamentos como conjunto de pernas (uma linha por perna) agrupadas por `posting_id`, com ≥ 2 pernas e Σ `DEBIT` = Σ `CREDIT`; lançamento desbalanceado MUST ser rejeitado por inteiro.
- **FR-008**: O sistema MUST aplicar a regra de sentido por tipo de conta: em `CHECKING`/`MERCHANT`/`SYSTEM`, débito reduz e crédito aumenta o saldo disponível; em `CREDIT_CARD`, débito aumenta `credit_used` e crédito reduz.
- **FR-009**: Toda perna MUST ter valor > 0 (o sentido vem do tipo da perna) e MUST registrar o saldo resultante da conta após a perna.
- **FR-010**: Cada perna MUST ter `posting_key` única (`<event_id>:<perna>`); regravar a mesma chave MUST ter efeito zero no ledger e nos saldos e MUST ser sinalizado ao chamador como duplicata idempotente, não como falha (ADR 012).
- **FR-011**: A mesma `posting_key` com conteúdo divergente do original MUST ser rejeitada como conflito.
- **FR-012**: O sistema MUST impedir saldo negativo em `CHECKING` e MUST impedir `credit_used + credit_reserved > credit_limit`; saldo negativo é permitido em `SYSTEM` e, por `CHARGEBACK_CLAWBACK`, `CHARGEBACK_FEE` ou `REFUND`, em `MERCHANT` (spec §4.0/§4.4, ADR 034). Violação MUST abortar o lançamento inteiro.
- **FR-013**: O ledger MUST ser append-only: nenhuma operação do módulo atualiza ou remove entrada gravada; o banco MUST rejeitar também tentativas por fora da aplicação, via trigger `BEFORE UPDATE` e `BEFORE DELETE` em `ledger_entries` que aborta com `SIGNAL`, coberto por teste de integração.
- **FR-014**: Reserva de autorização e retenção de disputa MUST NOT gerar entradas de ledger (spec §4.0).
- **FR-015**: Ao travar mais de uma conta, o sistema MUST travar em ordem `account_id` crescente e MUST NOT executar I/O externo dentro da transação de banco.
- **FR-016**: O módulo MUST expor porta pública de serviço para gravar lançamentos e consultar saldo, utilizável pelos outros módulos sem acesso ao armazenamento do `accounting`.
- **FR-017**: `{id}` nas rotas é o `external_id` (o identificador interno não sai pela API, ADR 034). `GET /accounts/{id}` MUST devolver a conta e seus saldos; `GET /accounts/{id}/ledger` MUST devolver as pernas da conta, paginadas, em ordem determinística.
- **FR-018**: Erros MUST usar código de domínio explícito (ex.: lançamento desbalanceado, conta inexistente, saldo insuficiente, chave conflitante) e MUST NOT expor stack trace, SQL ou nome de classe.
- **FR-019**: A referência de origem de cada perna (`transaction_id` ou `pix_receipt_id`, exatamente uma) MUST ser guardada nas colunas `transaction_id`/`pix_receipt_id` sem FK, com `CHECK` exigindo exatamente uma preenchida. As tabelas pertencem ao módulo `payment` (regra 14); a FK é promovida na feature que as criar.
- **FR-020**: A camada de domínio do módulo MUST ser Java puro e as fronteiras entre módulos MUST ser verificadas por teste de arquitetura.

### Key Entities *(include if feature involves data)*

- **Conta (Account)**: participante do plano de contas. Tem identificador interno e externo único, tipo (`CHECKING`, `CREDIT_CARD`, `MERCHANT`, `SYSTEM`), código de sistema (só `SYSTEM`, único), dono externo (nulo em `SYSTEM`), status e, em cartão, dias de fechamento/vencimento.
- **Registro de saldo (BalanceRecord)**: um por conta; saldo disponível, limite, usado, reservado e versão. Sempre consistente com a soma das pernas da conta.
- **Lançamento (Posting)**: conjunto balanceado de pernas de um mesmo evento, identificado por `posting_id`.
- **Perna do ledger (LedgerEntry)**: uma linha imutável: conta, sentido (`DEBIT`/`CREDIT`), valor > 0, tipo de operação, saldo após, descrição, `posting_key` única e referência de origem.
- **Plano de contas**: as cinco contas `SYSTEM` fixas e seus papéis (spec §4.0).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Em qualquer momento, para 100% dos lançamentos gravados, a soma dos débitos é igual à soma dos créditos, e o saldo de cada conta é igual ao resultado de aplicar todas as suas pernas — divergência zero, ao centavo.
- **SC-002**: Regravar o mesmo lançamento N vezes (incluindo concorrente) resulta em exatamente uma cópia no ledger e em exatamente um efeito nos saldos.
- **SC-003**: 100% dos lançamentos inválidos (desbalanceado, perna única, valor ≤ 0, violação de limite/saldo) são rejeitados sem nenhuma alteração parcial.
- **SC-004**: Em teste com gravações concorrentes sobre conjuntos de contas sobrepostos em ordens opostas, 0 deadlocks e 0 atualizações perdidas.
- **SC-005**: Não existe, na API do módulo, nenhum caminho que altere ou remova uma entrada do ledger.
- **SC-006**: O gate local (`./mvnw verify`, incluindo testes de integração e de arquitetura) passa antes da abertura do PR.

## Assumptions

- Esta feature entrega o módulo `accounting` de ponta a ponta (domínio, serviço, persistência e os três endpoints), mas **nenhum fluxo de pagamento**: captura, estorno, Pix, fatura do cartão e repasse apenas consumirão a porta pública em features posteriores.
- Depende da fundação da issue #1 (pacote raiz `dev.pedrolucazx.aetherpay`, infraestrutura de banco/testes). Se algo dela faltar, é pergunta aberta, não preenchimento.
- Autenticação e isolamento entre lojistas são da Onda 2 (ADR 031): nesta feature os endpoints não exigem credencial.
- Idempotência HTTP via filtro (Redis + MySQL, ADR 009) é da Onda 2. A regra inegociável 7 exige chave de idempotência em toda escrita. Nesta feature, `POST /accounts` usa o `external_id` UNIQUE como chave de idempotência natural: repetir com o mesmo payload devolve a conta existente; mesmo `external_id` com payload divergente devolve 409. ADR 032 registra que isso cumpre a regra 7 até o filtro da Onda 2. Idempotência contábil (`posting_key`) é plena nesta feature.
- Formato do corpo de erro: Problem Details (RFC 9457, `ProblemDetail` nativo do Spring) com campo extra `code` carregando o código de domínio. Registrado no ADR 033, que sai de `docs/API.md` "Em aberto".
- Moeda única (BRL); sem conversão e sem juros.
- Conta `BLOCKED`/`SUSPENDED`: regra no ADR 034 (ver Edge Cases), sem alterar a máquina de estados da spec. Nenhum endpoint muda `status` nesta feature.
- Tipos de operação do ledger são os da spec §3; novos tipos exigem atualização da spec.
- `GET /accounts/{id}/ledger` pagina por ordem cronológica crescente com desempate pelo identificador da entrada.
