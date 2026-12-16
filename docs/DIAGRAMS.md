# Diagramas

Visão gráfica da spec v1.1 (`requirements/03-spec.md`). Cada diagrama cita a seção de origem. Se um diagrama divergir da spec, **vale a spec**: corrija o diagrama.

Paleta e mapeamento de domínio (o mesmo em todos os blocos):

| Domínio | Cor | Uso |
|---|---|---|
| payment | pêssego `#F9C98F` | transação, autorização/captura, estorno |
| ledger | menta `#BFE3C0` | accounting: contas, saldos, ledger, fatura |
| pix | céu `#BFDDF2` | cobrança e recebimento Pix |
| dispute | rosa `#F2C2C8` | disputa, chargeback |
| settlement | lavanda `#CFC6F2` | split, MDR, agenda de repasse |
| fiscal | manteiga `#F3E3A1` | documentos fiscais, SEFAZ |
| infra | creme `#F4EEE3`, borda sólida | MySQL, Redis, Kafka, outbox, idempotência |
| simulator | creme `#F4EEE3`, borda tracejada | módulo `simulator`, só no profile `chaos` |

Para renderizar localmente: `npx -y @mermaid-js/mermaid-cli -i x.mmd -o x.png -b '#F4EEE3'`.

## 1. Mapa de módulos

*Origem: spec §5.1 (módulos), §5.3 (outbox), §6 (simuladores no profile `chaos`); regras de dependência de `ARCHITECTURE.md`.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','clusterBkg':'#F4EEE3','clusterBorder':'#1F1B16','titleColor':'#1F1B16','textColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'},'flowchart':{'curve':'basis','padding':12}}}%%
flowchart TB
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef infra fill:#F4EEE3,stroke:#1F1B16,stroke-width:2px,color:#1F1B16
    classDef simulator fill:#F4EEE3,stroke:#1F1B16,stroke-width:1.5px,stroke-dasharray:6 4,color:#1F1B16

    CLI["Cliente REST<br/>comprador · lojista"]:::infra
    OPR["Operador / Engenheiro"]:::infra

    subgraph APP["dev.pedrolucazx.aetherpay — monólito modular (ADR 004, 021)"]
        direction TB
        subgraph INFRA["infrastructure"]
            IDEM["Filtro de idempotência<br/>Redis + idempotency_records"]:::infra
            PUB["OutboxPublisherJob<br/>@Scheduled · created_at ASC"]:::infra
        end
        PAY["payment<br/>transação · máquinas de estado<br/>autorização/captura · Pix<br/>estorno · disputa"]:::payment
        ACC["accounting<br/>contas · saldos · ledger<br/>fatura do cartão · invariantes"]:::ledger
        SET["settlement<br/>split · MDR · agenda D+X<br/>retenção · clawback"]:::settlement
        FIS["fiscal<br/>documentos fiscais<br/>consumidor Kafka · cliente SEFAZ"]:::fiscal
        subgraph CHAOS["simulator — só no profile chaos (ADR 020)"]
            SIM["caos · auditoria<br/>/simulators/v1/*"]:::simulator
            SPI["SPI Pix simulado"]:::simulator
            NET["Bandeira simulada"]:::simulator
            SEFAZ["SEFAZ simulada"]:::simulator
        end
    end

    subgraph DATA["Infra local (Docker Compose)"]
        MYSQL[("MySQL 8 InnoDB<br/>lock_wait_timeout = 3")]:::infra
        OUTBOX[("transactional_outbox")]:::infra
        REDIS[("Redis 7.2+")]:::infra
        KAFKA{{"Kafka 3.7+<br/>chave = transaction_uuid"}}:::infra
    end

    CLI -->|"escrita + chave"| IDEM
    IDEM <--> REDIS
    IDEM --> PAY
    PAY -->|"serviço público<br/>mesma transação"| ACC
    PAY -->|"FOR UPDATE<br/>account_id ASC"| MYSQL
    ACC --> MYSQL
    PAY -->|"mesmo COMMIT"| OUTBOX
    OUTBOX --> PUB
    PUB -->|"publica PENDING"| KAFKA
    KAFKA -->|"eventos"| SET
    KAFKA -->|"eventos"| FIS
    KAFKA -->|"liquidação RF-03"| ACC
    SET -->|"lançamentos de repasse"| ACC
    FIS -->|"HTTP fora da @Transactional"| SEFAZ
    SPI -->|"notificação de recebimento"| PAY
    NET -->|"card-network.settlement"| KAFKA
    OPR --> SIM
    SIM -->|"verify-invariants"| ACC
    SIM -.->|"força WON/LOST"| PAY
```

## 2. Fluxo Kafka

*Origem: spec §5.3 (outbox) e §5.4 (tópicos), §4.1.1 (liquidação), §4.6 (DLQ). Linha tracejada = ligação que a spec não especifica.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','clusterBkg':'#F4EEE3','clusterBorder':'#1F1B16','titleColor':'#1F1B16','textColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'},'flowchart':{'curve':'basis','padding':12}}}%%
flowchart LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef infra fill:#F4EEE3,stroke:#1F1B16,stroke-width:2px,color:#1F1B16
    classDef simulator fill:#F4EEE3,stroke:#1F1B16,stroke-width:1.5px,stroke-dasharray:6 4,color:#1F1B16

    subgraph PROD["Produtores"]
        P_PAY["payment<br/>via transactional_outbox"]:::payment
        P_NET["simulator: bandeira<br/>(também via POST)"]:::simulator
        P_FIS["fiscal<br/>retentativas esgotadas"]:::fiscal
        P_UNK["produtor<br/>não especificado"]:::infra
    end

    subgraph TOP["Tópicos (chave = transaction_uuid, at-least-once)"]
        T_AUT(["aetherpay.payments.authorized<br/>PaymentAuthorizedEvent"]):::payment
        T_CAP(["aetherpay.payments.captured<br/>PaymentCapturedEvent"]):::payment
        T_REF(["aetherpay.payments.refunded<br/>PaymentRefundedEvent"]):::payment
        T_DIS(["aetherpay.payments.disputed<br/>PaymentDisputedEvent"]):::dispute
        T_RES(["aetherpay.payments.dispute-resolved<br/>DisputeResolvedEvent"]):::dispute
        T_NET(["aetherpay.card-network.settlement<br/>CardNetworkSettlementEvent"]):::ledger
        T_EMI(["aetherpay.fiscal.emissao<br/>FiscalIssuanceCommand"]):::fiscal
        T_DLQ(["aetherpay.fiscal.dead-letter<br/>FiscalExhaustedEvent · DLQ"]):::fiscal
    end

    subgraph CONS["Consumidores (idempotentes)"]
        C_SET["settlement"]:::settlement
        C_FIS["fiscal"]:::fiscal
        C_ACC["accounting<br/>conciliação RF-03"]:::ledger
        C_OPR["Operador<br/>gerencia DLQ"]:::infra
        C_UNK["consumidor<br/>não especificado"]:::infra
    end

    P_PAY --> T_AUT & T_CAP & T_REF & T_DIS & T_RES
    P_NET --> T_NET
    P_UNK -.-> T_EMI
    P_FIS --> T_DLQ

    T_AUT -.-> C_UNK
    T_CAP -->|"agenda + split"| C_SET
    T_CAP -->|"emissão SALE"| C_FIS
    T_REF -->|"ajusta agenda"| C_SET
    T_REF -->|"cancelamento / devolução"| C_FIS
    T_DIS -->|"retenção HELD"| C_SET
    T_RES -->|"libera ou clawback"| C_SET
    T_RES -->|"só se LOST"| C_FIS
    T_NET -->|"SETTLEMENT_ADJUSTMENT"| C_ACC
    T_EMI --> C_FIS
    T_DLQ --> C_OPR
```

## 3. Máquinas de estado

### 3.1 Transação (`TransactionStatus`)

*Origem: spec §2.1 (ADR 010; `AUTHORIZED → EXPIRED` da ADR 028). Estados finais declarados pela spec: `REJECTED`, `EXPIRED`, `VOIDED`, `REFUNDED`, `CHARGED_BACK`.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','transitionColor':'#1F1B16','transitionLabelColor':'#1F1B16','stateLabelColor':'#1F1B16','compositeBackground':'#F4EEE3','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'}}}%%
stateDiagram-v2
    direction LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16

    [*] --> INITIATED
    INITIATED --> AUTHORIZED : Crédito aprovado, reserva em credit_reserved
    INITIATED --> CAPTURED : Débito aprovado, ou Pix pago no prazo com valor exato
    INITIATED --> REJECTED : Capacidade insuficiente, conta bloqueada, falha de segurança
    INITIATED --> EXPIRED : Pix sem pagamento válido até expires_at
    AUTHORIZED --> CAPTURED : Captura total
    AUTHORIZED --> VOIDED : Cancelamento antes da captura, reserva liberada
    AUTHORIZED --> EXPIRED : Não capturada até authorization_expires_at (ADR 028)
    CAPTURED --> PARTIALLY_REFUNDED : Estorno parcial
    CAPTURED --> REFUNDED : Estorno que completa o capturado
    PARTIALLY_REFUNDED --> REFUNDED : Estorno que completa o capturado
    PARTIALLY_REFUNDED --> PARTIALLY_REFUNDED : Novo estorno parcial
    CAPTURED --> DISPUTED : Abertura de disputa (só cartões)
    PARTIALLY_REFUNDED --> DISPUTED : Abertura de disputa (só cartões)
    DISPUTED --> CAPTURED : Disputa ganha, volta ao estado anterior
    DISPUTED --> PARTIALLY_REFUNDED : Disputa ganha, volta ao estado anterior
    DISPUTED --> CHARGED_BACK : Disputa perdida pelo lojista

    REJECTED --> [*]
    EXPIRED --> [*]
    VOIDED --> [*]
    REFUNDED --> [*]
    CHARGED_BACK --> [*]

    class INITIATED,AUTHORIZED,CAPTURED,PARTIALLY_REFUNDED,REFUNDED,VOIDED,EXPIRED,REJECTED payment
    class DISPUTED,CHARGED_BACK dispute
```

### 3.2 Cobrança Pix (`PixChargeStatus`)

*Origem: spec §2.2 e §4.3 (ADR 011). Divergência de valor não muda a cobrança.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','transitionColor':'#1F1B16','transitionLabelColor':'#1F1B16','stateLabelColor':'#1F1B16','compositeBackground':'#F4EEE3','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'}}}%%
stateDiagram-v2
    direction LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16

    [*] --> ACTIVE : Cobrança emitida, expires_at = criação + expiracao (padrão 86400 s)
    ACTIVE --> PAID : Recebimento casado (MATCHED), transação CAPTURED
    ACTIVE --> EXPIRED : Passou de expires_at (job), transação EXPIRED
    ACTIVE --> ACTIVE : Recebimento com valor divergente, devolvido
    PAID --> [*]
    EXPIRED --> [*]

    class ACTIVE,PAID,EXPIRED pix
```

### 3.3 Recebimento Pix (`PixReceiptStatus`)

*Origem: spec §2.2 (`LATE`, `DIVERGENT_AMOUNT`) e §4.3 + DDL `pix_receipts` (`UNKNOWN_CHARGE`, ADR 026). Cada notificação do SPI é identificada por `end_to_end_id`; repetida = ACK sem efeito.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','transitionColor':'#1F1B16','transitionLabelColor':'#1F1B16','stateLabelColor':'#1F1B16','compositeBackground':'#F4EEE3','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'}}}%%
stateDiagram-v2
    direction LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16

    state "RETURNED · LATE" as RET_LATE
    state "RETURNED · DIVERGENT_AMOUNT" as RET_DIV
    state "RETURNED · UNKNOWN_CHARGE" as RET_UNK

    [*] --> MATCHED : Cobrança ACTIVE, valor exato, antes de expires_at
    [*] --> RET_LATE : Chegou após expires_at, devolução integral
    [*] --> RET_DIV : Valor diferente da cobrança, devolução integral
    [*] --> RET_UNK : txid inexistente, devolução integral (§4.3)
    MATCHED --> [*]
    RET_LATE --> [*]
    RET_DIV --> [*]
    RET_UNK --> [*]

    class MATCHED,RET_LATE,RET_DIV,RET_UNK pix
```

### 3.4 Agenda de repasse (`SettlementStatus`)

*Origem: spec §2.3 e §4.4 (ADR 025). A spec não declara estados finais; `PAID_OUT` e `CLAWBACK` aparecem como finais por não terem transição de saída.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','transitionColor':'#1F1B16','transitionLabelColor':'#1F1B16','stateLabelColor':'#1F1B16','compositeBackground':'#F4EEE3','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'}}}%%
stateDiagram-v2
    direction LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16

    [*] --> PENDING : Parcela registrada, aguarda D+X
    PENDING --> SCHEDULED : Agrupada no lote do dia
    SCHEDULED --> PAID_OUT : Creditada na conta MERCHANT
    PENDING --> HELD : Disputa aberta
    SCHEDULED --> HELD : Disputa aberta
    HELD --> PENDING : Disputa ganha (§2.3) ou perdida, parcela de outra transação (§4.4)
    HELD --> SCHEDULED : Disputa ganha (§2.3) ou perdida, parcela de outra transação (§4.4)
    PENDING --> CLAWBACK : Cancelada por chargeback ou estorno
    SCHEDULED --> CLAWBACK : Cancelada por chargeback ou estorno
    HELD --> CLAWBACK : Disputa perdida, parcela desta transação
    PAID_OUT --> [*]
    CLAWBACK --> [*]

    class PENDING,SCHEDULED,PAID_OUT settlement
    class HELD,CLAWBACK dispute
```

### 3.5 Disputa (`DisputeStatus`)

*Origem: spec §2.4 e §4.4 (ADR 015, 024).*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','transitionColor':'#1F1B16','transitionLabelColor':'#1F1B16','stateLabelColor':'#1F1B16','compositeBackground':'#F4EEE3','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'}}}%%
stateDiagram-v2
    direction LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16

    [*] --> OPEN : Transação de cartão CAPTURED ou PARTIALLY_REFUNDED
    OPEN --> WON : Lojista ganha, sem taxa
    OPEN --> LOST : Lojista perde, CHARGED_BACK + taxa 1500
    WON --> [*]
    LOST --> [*]

    class OPEN,WON,LOST dispute
```

### 3.6 Fatura do cartão (`StatementStatus`)

*Origem: spec §2.5 e §4.5 (ADR 013, 027).*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','transitionColor':'#1F1B16','transitionLabelColor':'#1F1B16','stateLabelColor':'#1F1B16','compositeBackground':'#F4EEE3','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'}}}%%
stateDiagram-v2
    direction LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16

    [*] --> OPEN : Sempre exatamente uma OPEN por conta CREDIT_CARD
    OPEN --> CLOSED : Job no statement_closing_day, total_cents sem itens AUTHORIZATION
    CLOSED --> [*]
    note right of CLOSED
        Imutável. AUTHORIZATION pendentes
        vão para a nova fatura OPEN (ADR 027).
        Estorno e chargeback entram como
        *_CREDIT na fatura aberta.
    end note

    class OPEN,CLOSED ledger
```

### 3.7 Documento fiscal (`FiscalStatus`)

*Origem: spec §2.6 (estados) e §4.6 (gatilhos), ADR 016. A spec §2.6 lista estados sem tabela de transições nem estados finais; as setas abaixo vêm só do texto da §4.6.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','transitionColor':'#1F1B16','transitionLabelColor':'#1F1B16','stateLabelColor':'#1F1B16','compositeBackground':'#F4EEE3','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'}}}%%
stateDiagram-v2
    direction LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16

    [*] --> PENDING_ISSUANCE : Evento de captura (SALE) ou estorno (RETURN) recebido
    PENDING_ISSUANCE --> PROCESSING : Enviado à SEFAZ simulada
    PROCESSING --> ISSUED : Autorizado, protocolo + chave de acesso
    PROCESSING --> REJECTED_SEFAZ : Erro cadastral/tributário
    ISSUED --> CANCELLED : Estorno total ou chargeback perdido dentro da janela
    ISSUED --> AMENDED : Estorno parcial, ou total/chargeback fora da janela

    note right of PROCESSING
        SEFAZ indisponível: retentativa com
        backoff exponencial. Esgotou:
        aetherpay.fiscal.dead-letter.
        A spec não nomeia estado para isso.
    end note
    note left of REJECTED_SEFAZ
        Reprocessamento manual,
        sem impacto financeiro.
    end note
    note right of AMENDED
        Gera novo documento RETURN
        com parent_document_id.
    end note

    class PENDING_ISSUANCE,PROCESSING,ISSUED,REJECTED_SEFAZ,CANCELLED,AMENDED fiscal
```

## 4. Diagramas de sequência

### 4.1 Crédito: autorizar → capturar → repasse D+30

*Origem: spec §1.3, §4.0 (lançamentos), §4.1 (locks e capacidade), §4.5 (fatura), §5.3 (outbox), §1.4 (MDR 299 bps, D+30). Valores: compra de 10000 centavos sem split.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','textColor':'#1F1B16','actorBkg':'#F4EEE3','actorBorder':'#1F1B16','actorTextColor':'#1F1B16','actorLineColor':'#1F1B16','signalColor':'#1F1B16','signalTextColor':'#1F1B16','labelBoxBkgColor':'#F4EEE3','labelBoxBorderColor':'#1F1B16','labelTextColor':'#1F1B16','loopTextColor':'#1F1B16','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','activationBkgColor':'#F4EEE3','activationBorderColor':'#1F1B16','sequenceNumberColor':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'},'sequence':{'mirrorActors':false,'messageAlign':'left','boxMargin':8}}}%%
sequenceDiagram
    autonumber
    box rgb(244,238,227) Cliente
        actor CLI as Cliente REST
    end
    box rgb(249,201,143) payment
        participant PAY as payment
    end
    box rgb(191,227,192) accounting
        participant ACC as accounting
    end
    box rgb(244,238,227) infra
        participant DB as MySQL
        participant PUB as OutboxPublisherJob
        participant K as Kafka
    end
    box rgb(207,198,242) settlement
        participant SET as settlement
    end

    CLI->>PAY: autorizar crédito 10000 + chave de idempotência
    rect rgba(31,27,22,0.07)
        Note over PAY,DB: @Transactional curta, sem I/O externo
        PAY->>DB: SELECT balance_records FOR UPDATE (account_id ASC)
        PAY->>PAY: credit_limit − credit_used − credit_reserved ≥ 10000
        PAY->>DB: transação INITIATED → AUTHORIZED<br/>credit_reserved += 10000 · authorization_expires_at = +7 dias
        PAY->>ACC: item AUTHORIZATION 10000 na fatura OPEN (RF-01)
        Note over ACC: Sem lançamento no ledger (ADR 012)
        PAY->>DB: INSERT transactional_outbox PaymentAuthorizedEvent
        DB-->>PAY: COMMIT
    end
    PAY-->>CLI: AUTHORIZED

    CLI->>PAY: capturar
    rect rgba(31,27,22,0.07)
        PAY->>DB: SELECT balance_records FOR UPDATE (account_id ASC)
        PAY->>DB: AUTHORIZED → CAPTURED<br/>credit_reserved −= 10000 · credit_used += 10000
        PAY->>ACC: lançamento "Captura crédito"
        ACC->>DB: D CREDIT_CARD 10000 · C ACQUIRER_CLEARING 10000 (mesmo posting_id)
        PAY->>ACC: AUTHORIZATION substituído por PURCHASE 10000
        PAY->>DB: INSERT transactional_outbox PaymentCapturedEvent
        DB-->>PAY: COMMIT
    end
    PAY-->>CLI: CAPTURED

    PUB->>DB: lê PENDING por created_at ASC
    PUB->>K: aetherpay.payments.captured (chave transaction_uuid)
    PUB->>DB: marca PUBLISHED
    K->>SET: PaymentCapturedEvent (também vai para fiscal)
    SET->>DB: split_allocations 100% primário<br/>settlement_schedules PENDING: bruto 10000 · taxa 299 · líquido 9701 · D+30

    Note over SET: D+30 da captura
    SET->>DB: PENDING → SCHEDULED (lote do dia)
    rect rgba(31,27,22,0.07)
        SET->>DB: SELECT balance_records FOR UPDATE (account_id ASC)
        SET->>ACC: lançamento "Repasse de parcela"
        ACC->>DB: D ACQUIRER_CLEARING 10000 · C MERCHANT 9701 · C FEE_REVENUE 299
        SET->>DB: SCHEDULED → PAID_OUT · settled_at
        DB-->>SET: COMMIT
    end
```

### 4.2 Pix casado vs atrasado (devolução)

*Origem: spec §2.2, §4.3 (ADR 011), §4.0 (lançamentos Pix), §6.1 (`/simulators/v1/pix/expired-settlement`), §1.4 (MDR 99 bps, D+0). Valores: cobrança de 2500 com `expiracao` = 1800 s, criada às 10:00.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','textColor':'#1F1B16','actorBkg':'#F4EEE3','actorBorder':'#1F1B16','actorTextColor':'#1F1B16','actorLineColor':'#1F1B16','signalColor':'#1F1B16','signalTextColor':'#1F1B16','labelBoxBkgColor':'#F4EEE3','labelBoxBorderColor':'#1F1B16','labelTextColor':'#1F1B16','loopTextColor':'#1F1B16','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','activationBkgColor':'#F4EEE3','activationBorderColor':'#1F1B16','sequenceNumberColor':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'},'sequence':{'mirrorActors':false,'messageAlign':'left','boxMargin':8}}}%%
sequenceDiagram
    autonumber
    box rgb(244,238,227) Cliente
        actor LOJ as Lojista
    end
    box rgb(244,238,227) simulator · chaos
        participant SPI as SPI Pix simulado
    end
    box rgb(191,221,242) pix
        participant PAY as payment (Pix)
        participant JOB as Job de expiração
    end
    box rgb(191,227,192) accounting
        participant ACC as accounting
    end
    box rgb(207,198,242) settlement
        participant SET as settlement
    end

    LOJ->>PAY: criar cobrança 2500, expiracao 1800
    PAY->>PAY: transação INITIATED · pix_charges ACTIVE · expires_at 10:30
    PAY-->>LOJ: txid

    alt Casado: chega 10:12 com 2500
        SPI->>PAY: recebimento end_to_end_id E1 · txid · 2500
        rect rgba(31,27,22,0.07)
            PAY->>PAY: E1 inédito · cobrança ACTIVE · valor exato · antes de expires_at
            PAY->>PAY: pix_receipts MATCHED · cobrança PAID · transação CAPTURED
            PAY->>ACC: "Pix casado": D PIX_CLEARING 2500 · C ACQUIRER_CLEARING 2500
            PAY->>PAY: INSERT outbox PaymentCapturedEvent · COMMIT
        end
        PAY-)SET: OutboxPublisherJob → Kafka: agenda D+0 · bruto 2500 · taxa 24 · líquido 2476
        SPI->>PAY: mesmo E1 de novo
        PAY-->>SPI: ACK sem efeito (end_to_end_id UNIQUE)
    else Atrasado: ninguém paga até 10:30
        JOB->>PAY: 10:30 · cobrança ACTIVE vencida → EXPIRED · transação → EXPIRED
        SPI->>PAY: 12:30 (expired-settlement) · E2 · txid · 2500
        rect rgba(31,27,22,0.07)
            PAY->>PAY: pix_receipts RETURNED · return_reason LATE
            PAY->>ACC: "Pix a devolver": D PIX_CLEARING 2500 · C PIX_SUSPENSE 2500
            Note over PAY,ACC: COMMIT · transação continua EXPIRED
        end
        PAY-->>SPI: devolução integral de 2500 ao pagador (fora da transação de banco)
        PAY->>ACC: "Devolução Pix": D PIX_SUSPENSE 2500 · C PIX_CLEARING 2500
    end
```

### 4.3 Chargeback perdido com clawback e dívida amortizada

*Origem: spec §4.4 (ADR 015, 022, 025), §4.0 (lançamentos de chargeback), §5.4 (tópicos de disputa), §1.4 (débito 149 bps D+1, crédito 299 bps D+30, taxa 1500). Valores: transação A débito 20000 já repassada (líquido 19702); o mesmo lojista tem a transação B, crédito 5000, ainda `PENDING` (líquido 4851).*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','textColor':'#1F1B16','actorBkg':'#F4EEE3','actorBorder':'#1F1B16','actorTextColor':'#1F1B16','actorLineColor':'#1F1B16','signalColor':'#1F1B16','signalTextColor':'#1F1B16','labelBoxBkgColor':'#F4EEE3','labelBoxBorderColor':'#1F1B16','labelTextColor':'#1F1B16','loopTextColor':'#1F1B16','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','activationBkgColor':'#F4EEE3','activationBorderColor':'#1F1B16','sequenceNumberColor':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'},'sequence':{'mirrorActors':false,'messageAlign':'left','boxMargin':8}}}%%
sequenceDiagram
    autonumber
    box rgb(244,238,227) Atores
        actor CMP as Comprador
        participant SIM as simulator (chaos)
    end
    box rgb(242,194,200) dispute
        participant PAY as payment (disputa)
    end
    box rgb(244,238,227) infra
        participant K as Kafka
    end
    box rgb(207,198,242) settlement
        participant SET as settlement
    end
    box rgb(191,227,192) accounting
        participant ACC as accounting
    end

    Note over ACC: MERCHANT = 19702 (repasse D+1 de A já creditado)
    CMP->>PAY: abrir disputa em A · FRAUD · network_reason_code 10.4
    rect rgba(31,27,22,0.07)
        PAY->>PAY: A é DEBIT_CARD e CAPTURED · sem disputa anterior
        PAY->>PAY: disputes OPEN · disputed_amount 20000 · fee 1500<br/>previous_transaction_status CAPTURED · A → DISPUTED
        PAY->>PAY: INSERT outbox PaymentDisputedEvent · COMMIT
    end
    PAY-)K: OutboxPublisherJob publica
    K->>SET: aetherpay.payments.disputed
    SET->>SET: retém 21500 em parcelas PENDING/SCHEDULED do lojista, mais antigas primeiro
    SET->>SET: parcela de B (5000) → HELD · não cobre tudo, retém o que houver
    Note over SET,ACC: Retenção não é lançamento (§4.0)

    SIM->>PAY: POST /simulators/v1/disputes/{A}/resolve LOST
    rect rgba(31,27,22,0.07)
        PAY->>PAY: disputa LOST · A → CHARGED_BACK
        PAY->>PAY: INSERT outbox DisputeResolvedEvent · COMMIT
    end
    PAY-)K: OutboxPublisherJob publica
    K->>SET: aetherpay.payments.dispute-resolved
    rect rgba(31,27,22,0.07)
        SET->>SET: A já foi repassada: nada para CLAWBACK na agenda
        SET->>ACC: "Chargeback perdido, valor": D MERCHANT 20000 · C CHECKING comprador 20000
        SET->>ACC: "Chargeback perdido, taxa": D MERCHANT 1500 · C FEE_REVENUE 1500
        SET->>SET: parcela de B: HELD → PENDING (estado anterior)
        Note over ACC: MERCHANT = 19702 − 20000 − 1500 = −1798
    end
    Note over K: fiscal também consome (cancelamento ou devolução, §4.6)

    Note over SET: D+30 da captura de B
    SET->>SET: parcela de B: PENDING → SCHEDULED
    SET->>ACC: "Repasse de parcela": D ACQUIRER_CLEARING 5000 · C MERCHANT 4851 · C FEE_REVENUE 149
    SET->>SET: SCHEDULED → PAID_OUT
    Note over ACC: MERCHANT = −1798 + 4851 = 3053 · dívida amortizada (ADR 025)
```

### 4.4 Estorno após repasse com devolução proporcional do MDR

*Origem: spec §4.0 ("Estorno após repasse"), regra de rateio (ADR 022), ADR 014/028 (MDR devolvido), §2.1 e §4.6. Valores: débito 20000 já repassado (taxa 298, líquido 19702), estorno parcial de 5000.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','textColor':'#1F1B16','actorBkg':'#F4EEE3','actorBorder':'#1F1B16','actorTextColor':'#1F1B16','actorLineColor':'#1F1B16','signalColor':'#1F1B16','signalTextColor':'#1F1B16','labelBoxBkgColor':'#F4EEE3','labelBoxBorderColor':'#1F1B16','labelTextColor':'#1F1B16','loopTextColor':'#1F1B16','noteBkgColor':'#F4EEE3','noteBorderColor':'#1F1B16','noteTextColor':'#1F1B16','activationBkgColor':'#F4EEE3','activationBorderColor':'#1F1B16','sequenceNumberColor':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'},'sequence':{'mirrorActors':false,'messageAlign':'left','boxMargin':8}}}%%
sequenceDiagram
    autonumber
    box rgb(244,238,227) Cliente
        actor LOJ as Lojista
    end
    box rgb(249,201,143) payment
        participant PAY as payment
    end
    box rgb(191,227,192) accounting
        participant ACC as accounting
    end
    box rgb(244,238,227) infra
        participant K as Kafka
    end
    box rgb(207,198,242) settlement
        participant SET as settlement
    end
    box rgb(243,227,161) fiscal
        participant FIS as fiscal
    end

    Note over ACC: Parcela PAID_OUT · MERCHANT recebeu 19702 · FEE_REVENUE recebeu 298
    LOJ->>PAY: estornar 5000 + chave de idempotência
    rect rgba(31,27,22,0.07)
        PAY->>PAY: CAPTURED, não DISPUTED · refunded 0 + 5000 ≤ captured 20000
        PAY->>ACC: SELECT balance_records FOR UPDATE (account_id ASC)
        PAY->>PAY: F_r = floor(5000 × 149 / 10000) = 74
        PAY->>ACC: lançamento "Estorno após repasse"
        Note over ACC: D MERCHANT 4926 · D FEE_REVENUE 74<br/>C CHECKING comprador 5000
        PAY->>PAY: CAPTURED → PARTIALLY_REFUNDED · refunded_amount_cents 5000
        PAY->>PAY: INSERT outbox PaymentRefundedEvent · COMMIT
    end
    PAY-->>LOJ: PARTIALLY_REFUNDED
    PAY-)K: OutboxPublisherJob publica
    K->>SET: aetherpay.payments.refunded · nada pendente na agenda
    K->>FIS: aetherpay.payments.refunded
    FIS->>FIS: estorno parcial: novo documento RETURN 5000 · original → AMENDED
    Note over ACC: MERCHANT = 19702 − 4926 = 14776 · MDR líquido retido = 298 − 74 = 224
```

## 5. Modelo de dados

*Origem: spec §3 (DDL v1.1), 16 tabelas. Só as colunas principais; tipos `ENUM(...)` aparecem como `enum`.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','textColor':'#1F1B16','attributeBackgroundColorOdd':'#F4EEE3','attributeBackgroundColorEven':'#FBF8F2','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'13px'},'er':{'layoutDirection':'LR'}}}%%
erDiagram
    accounts {
        bigint id PK
        varchar external_id UK
        varchar owner_external_id "NULL em SYSTEM"
        enum kind "CHECKING CREDIT_CARD MERCHANT SYSTEM"
        enum system_code UK "ACQUIRER_CLEARING PIX_CLEARING ..."
        enum status "ACTIVE BLOCKED SUSPENDED"
        tinyint statement_closing_day "1..28"
        tinyint statement_due_day "1..28"
    }
    balance_records {
        bigint account_id PK, FK
        bigint available_balance
        bigint credit_limit
        bigint credit_used
        bigint credit_reserved
        bigint version
    }
    transactions {
        bigint id PK
        varchar transaction_uuid UK
        varchar idempotency_key UK
        bigint source_account_id FK
        bigint target_account_id FK "MERCHANT primário"
        enum payment_method "PIX CREDIT_CARD DEBIT_CARD"
        tinyint installments "1..12"
        enum status "TransactionStatus"
        bigint amount_cents
        bigint captured_amount_cents
        bigint refunded_amount_cents
        timestamp authorization_expires_at
        bigint parent_transaction_id FK
    }
    pix_charges {
        bigint id PK
        bigint transaction_id FK, UK
        varchar txid UK
        bigint amount_cents
        timestamp expires_at
        enum status "ACTIVE PAID EXPIRED"
    }
    pix_receipts {
        bigint id PK
        varchar end_to_end_id UK
        bigint pix_charge_id FK "NULL se desconhecida"
        varchar txid
        bigint amount_cents
        enum status "MATCHED RETURNED"
        enum return_reason "LATE DIVERGENT_AMOUNT UNKNOWN_CHARGE"
    }
    ledger_entries {
        bigint id PK
        varchar entry_uuid UK
        varchar posting_id "agrupa as pernas"
        varchar posting_key UK "event_id:perna"
        bigint transaction_id FK "exatamente um"
        bigint pix_receipt_id FK "dos dois (CHECK)"
        bigint account_id FK
        enum entry_type "DEBIT CREDIT"
        enum operation_type
        bigint amount_cents "sempre > 0"
        bigint balance_after_cents
    }
    card_network_settlements {
        bigint id PK
        bigint transaction_id FK, UK
        bigint settled_amount_cents
        bigint difference_cents "settled − captured"
        date settlement_date
    }
    split_allocations {
        bigint id PK
        bigint transaction_id FK
        bigint recipient_account_id FK
        int share_bps "soma 10000"
        boolean is_primary
        bigint amount_cents
    }
    settlement_schedules {
        bigint id PK
        bigint transaction_id FK
        bigint merchant_account_id FK
        tinyint installment_number
        bigint gross_amount_cents
        bigint platform_fee_cents
        bigint net_amount_cents
        enum status "SettlementStatus"
        date scheduled_settlement_date
        bigint version
    }
    disputes {
        bigint id PK
        bigint transaction_id FK, UK
        enum status "OPEN WON LOST"
        enum reason_category "FRAUD AUTHORIZATION ..."
        varchar network_reason_code
        bigint disputed_amount_cents
        bigint fee_cents "1500"
        enum previous_transaction_status
    }
    dispute_evidences {
        bigint id PK
        bigint dispute_id FK
        enum submitted_by "BUYER MERCHANT"
        text content
    }
    card_statements {
        bigint id PK
        bigint account_id FK
        char cycle_ref "YYYY-MM"
        date cycle_end
        date due_date
        enum status "OPEN CLOSED"
        bigint total_cents "snapshot"
    }
    card_statement_items {
        bigint id PK
        bigint statement_id FK
        bigint transaction_id FK
        enum item_type "AUTHORIZATION PURCHASE ..."
        tinyint installment_number "0 = à vista"
        bigint amount_cents
    }
    fiscal_documents {
        bigint id PK
        bigint transaction_id FK
        enum purpose "SALE RETURN"
        bigint parent_document_id FK
        enum status "FiscalStatus"
        enum document_type "NFC_E NF_E"
        bigint amount_cents
        varchar access_key UK
        timestamp issued_at
        int retry_count
    }
    idempotency_records {
        bigint id PK
        varchar idempotency_key UK
        varchar endpoint
        char request_hash
        json response_body
        int response_status_code
    }
    transactional_outbox {
        bigint id PK
        varchar event_id UK
        varchar aggregate_type
        varchar aggregate_id
        varchar event_type
        json payload
        enum status "PENDING PUBLISHED FAILED"
        int retry_count
    }

    accounts ||--|| balance_records : "saldo"
    accounts ||--o{ transactions : "source_account_id"
    accounts ||--o{ transactions : "target_account_id"
    transactions |o--o{ transactions : "parent_transaction_id"
    transactions ||--o| pix_charges : "cobrança"
    pix_charges |o--o{ pix_receipts : "recebimentos"
    accounts ||--o{ ledger_entries : "pernas"
    transactions |o--o{ ledger_entries : "transaction_id"
    pix_receipts |o--o{ ledger_entries : "pix_receipt_id"
    transactions ||--o| card_network_settlements : "liquidação"
    transactions ||--o{ split_allocations : "split"
    accounts ||--o{ split_allocations : "recebedor"
    transactions ||--o{ settlement_schedules : "parcelas"
    accounts ||--o{ settlement_schedules : "merchant_account_id"
    transactions ||--o| disputes : "disputa"
    disputes ||--o{ dispute_evidences : "evidências"
    accounts ||--o{ card_statements : "faturas"
    card_statements ||--o{ card_statement_items : "itens"
    transactions ||--o{ card_statement_items : "itens"
    transactions ||--o{ fiscal_documents : "documentos"
    fiscal_documents |o--o{ fiscal_documents : "parent_document_id"

    accounts:::ledger
    balance_records:::ledger
    ledger_entries:::ledger
    card_network_settlements:::ledger
    card_statements:::ledger
    card_statement_items:::ledger
    transactions:::payment
    pix_charges:::pix
    pix_receipts:::pix
    split_allocations:::settlement
    settlement_schedules:::settlement
    disputes:::dispute
    dispute_evidences:::dispute
    fiscal_documents:::fiscal
    idempotency_records:::infra
    transactional_outbox:::infra

    classDef payment fill:#F9C98F,stroke:#1F1B16,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,color:#1F1B16
    classDef infra fill:#F4EEE3,stroke:#1F1B16,stroke-width:2px,color:#1F1B16
```

## 6. Ledger: plano de lançamentos

*Origem: spec §4.0 (ADR 012, 014, 022, 023, 025, 028). Reserva de autorização e retenção de disputa **não** são lançamentos.*

| Evento | Débito | Crédito |
|---|---|---|
| Captura crédito (V) | `CREDIT_CARD` comprador V | `ACQUIRER_CLEARING` V |
| Captura débito (V) | `CHECKING` comprador V | `ACQUIRER_CLEARING` V |
| Pix casado (V) | `PIX_CLEARING` V | `ACQUIRER_CLEARING` V |
| Pix a devolver (V) | `PIX_CLEARING` V | `PIX_SUSPENSE` V |
| Devolução Pix (V) | `PIX_SUSPENSE` V | `PIX_CLEARING` V |
| Repasse de parcela (G bruto, F taxa) | `ACQUIRER_CLEARING` G | `MERCHANT` G−F; `FEE_REVENUE` F |
| Estorno antes do repasse (R) | `ACQUIRER_CLEARING` R | conta de origem R |
| Estorno após repasse (R, MDR devolvido F_r) | `MERCHANT` R − F_r (F_r só no primário); `FEE_REVENUE` F_r | conta de origem R |
| Chargeback perdido, valor (D) | `ACQUIRER_CLEARING` (parte não repassada) e/ou `MERCHANT` (parte repassada) | conta de origem D |
| Chargeback perdido, taxa (1500) | `MERCHANT` primário 1500 | `FEE_REVENUE` 1500 |
| Liquidação da bandeira, Δ > 0 | `ACQUIRER_CLEARING` Δ | `SETTLEMENT_DIFFERENCES` Δ |
| Liquidação da bandeira, Δ < 0 | `SETTLEMENT_DIFFERENCES` \|Δ\| | `ACQUIRER_CLEARING` \|Δ\| |

Conta de origem = `CREDIT_CARD`, `CHECKING` ou `PIX_CLEARING`, conforme o meio. Em `CREDIT_CARD`, `DEBIT` aumenta `credit_used` e `CREDIT` reduz; nas demais, `DEBIT` reduz `available_balance` e `CREDIT` aumenta.

*Mesmo plano em forma de grafo (spec §4.0): seta = conta debitada → conta creditada, ou seja, o sentido em que o valor anda.*

```mermaid
%%{init: {'theme':'base','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','themeVariables':{'background':'#F4EEE3','mainBkg':'#F4EEE3','primaryColor':'#F4EEE3','primaryTextColor':'#1F1B16','primaryBorderColor':'#1F1B16','lineColor':'#1F1B16','secondaryColor':'#F4EEE3','tertiaryColor':'#F4EEE3','clusterBkg':'#F4EEE3','clusterBorder':'#1F1B16','titleColor':'#1F1B16','textColor':'#1F1B16','edgeLabelBackground':'#F4EEE3','fontFamily':'Inter, Segoe UI, Roboto, DejaVu Sans, Arial, sans-serif','fontSize':'14px'},'flowchart':{'curve':'basis','padding':12}}}%%
flowchart LR
    classDef payment fill:#F9C98F,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef ledger fill:#BFE3C0,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef pix fill:#BFDDF2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef dispute fill:#F2C2C8,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef settlement fill:#CFC6F2,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef fiscal fill:#F3E3A1,stroke:#1F1B16,stroke-width:1.5px,color:#1F1B16
    classDef infra fill:#F4EEE3,stroke:#1F1B16,stroke-width:2px,color:#1F1B16

    subgraph ORIG["Conta de origem (comprador / SPI)"]
        CC["CREDIT_CARD"]:::payment
        CHK["CHECKING"]:::payment
        PIXC["PIX_CLEARING"]:::pix
    end
    PIXS["PIX_SUSPENSE"]:::pix
    ACQ["ACQUIRER_CLEARING"]:::ledger
    MER["MERCHANT"]:::settlement
    FEE["FEE_REVENUE"]:::ledger
    SD["SETTLEMENT_DIFFERENCES"]:::ledger

    CC -->|"Captura crédito V"| ACQ
    CHK -->|"Captura débito V"| ACQ
    PIXC -->|"Pix casado V"| ACQ
    PIXC -->|"Pix a devolver V"| PIXS
    PIXS -->|"Devolução Pix V"| PIXC
    ACQ -->|"Repasse G − F"| MER
    ACQ -->|"Repasse F"| FEE
    ACQ -->|"Estorno antes do repasse R<br/>Chargeback, parte não repassada"| ORIG
    MER -->|"Estorno após repasse R − F_r<br/>Chargeback, parte repassada"| ORIG
    FEE -->|"MDR devolvido F_r"| ORIG
    MER -->|"Taxa de chargeback 1500"| FEE
    ACQ -->|"Liquidação Δ > 0"| SD
    SD -->|"Liquidação Δ < 0"| ACQ
```
