# **Brainstorm: AetherPay — Core Financeiro & Fiscal Backend**

**Data:** 2026-12-15  
**Projeto:** AetherPay (Motor Financeiro, Contas/Faturas, Disputas, Split e Ciclo Fiscal)  
Stack Alvo: Java 21+ / Spring Boot, MySQL (InnoDB), MyBatis, Redis, Kafka, Docker/Containers (sem frontend)  
Meta de Conclusão: 28/02/2027 (ritmo de 2h a 4h/dia, com pausas nos dias 24/12, 25/12, 31/12 e 01/01)

# **Contexto e Motivação**

Construção de um motor financeiro e fiscal completo, maduro e próximo do comportamento real de mercado (sem fins comerciais e sem frontend), desenvolvido por 1 engenheiro de software. O objetivo é dominar a fundo as regras de negócio, concorrência transacional, idempotência, consistência contábil e integração fiscal desacoplada, alinhado à stack de engenharia backend de instituições financeiras, gateways de pagamento, corretoras e TI bancária (Java/Spring \+ MySQL InnoDB \+ MyBatis \+ Redis \+ Kafka).

O design e as especificações técnicas a seguir servem como documentação estruturada de engenharia e como fonte ontológica para extração de grafos de conhecimento (Graphify), documentando decisões de concorrência, consistência contábil e integridade transacional.

# **Entidades e Ontologia do Domínio Financeiro (Base para Grafos de Conhecimento)**

A arquitetura do AetherPay estrutura-se sobre nós conceituais com restrições e relacionamentos semânticos bem definidos:

* **Account (Conta Digital/Transacional):** Titularidade financeira, controle de saldo atual e retenções temporárias.  
* **LedgerEntry (Entrada de Razão):** Partida contábil atômica e imutável (débito/crédito), sempre balanceada conforme partidas dobradas.  
* **PaymentIntent / Transaction (Transação):** Estado mutável do ciclo de vida da cobrança (iniciado, pré-autorizado, capturado, liquidado, cancelado).  
* **IdempotencyKey (Chave de Idempotência):** Registro de unicidade transacional persistido em storage atômico para blindagem contra repetições de payload.  
* **SplitAllocation (Divisão de Recebíveis):** Repartição determinística entre recebedores (merchant primário, parceiros e taxa de plataforma).  
* **Dispute / Chargeback (Contestação):** Evento adverso que bloqueia recebíveis e reverte o fluxo de liquidação via compensação contábil.  
* **OutboxEvent (Evento Transacional):** Entidade de ponte armazenada no mesmo limite transacional do banco relacional, garantindo entrega garantida ao message broker.  
* **TaxInvoice (Documento Fiscal):** Representação do ciclo fiscal desvinculado do caminho crítico síncrono da autorização.

# **Alternativas Arquiteturais e de Produto Exploradas**

## **Alternativa A: Core Financeiro & Fiscal Estrito (Monólito Modular MyBatis/MySQL)**

* **Descrição:** Backend modular único em Java/Spring Boot (sem UI), cobrindo autorização imediata vs. liquidação, ledger imutável de partidas dobradas, split com regras determinísticas de arredondamento, estornos e chargebacks, emissão fiscal assíncrona e conciliação de eventos — usando SQL explícito no MyBatis e isolamento transacional no MySQL InnoDB.  
* **Vantagens:** Controle cirúrgico de queries, locks (`SELECT ... FOR UPDATE`), gap locks e chaves de idempotência sem abstrações opacas de ORM; obriga a resolver casos de borda financeiros e fiscais reais; evita overhead de rede e microserviços prematuros para 1 desenvolvedor.  
* **Desvantagens:** Exige rigor manual no desenho das queries MyBatis, índices e testes de concorrência; não exercita comunicação via rede entre múltiplos processos logo de saída.  
* **Esforço:** Alto \| **Impacto:** Alto

## **Alternativa B: Motor Financeiro Orientado a Eventos (Kafka \+ Transactional Outbox \+ Simulador de Rede)**

* **Descrição:** Mesma profundidade financeira e fiscal, porém estruturando os domínios (Autorização/Fatura, Ledger, Split/Repasse, Disputas, Fiscal) com forte desacoplamento assíncrono via Kafka e Transactional Outbox, simulando latência, reenvios duplicados, eventos fora de ordem e falhas parciais de terceiros.  
* **Vantagens:** Exercita consistência eventual, idempotência de consumidores, dead-letter queues (DLQ) e recuperação de falhas sem perda de eventos financeiros ou fiscais.  
* **Desvantagens:** Maior carga operacional local para 1 desenvolvedor depurar ponta a ponta.  
* **Esforço:** Alto \| **Impacto:** Alto

## **Alternativa C: Laboratório de Cenários Críticos "Fatiado por Onda Vertical"**

* **Descrição:** Evolução incremental em fatias verticais de cenários financeiros e fiscais exigentes (Onda 1: Autorização imediata, limites e meios de pagamento; Onda 2: Estornos, contestações/chargebacks e eventos; Onda 3: Split, repasses ao lojista e ciclo fiscal desacoplado; Onda 4: Caos, concorrência e consolidação).  
* **Vantagens:** Gera validação real cedo nos cenários mais difíceis, mantém ritmo sustentável de 2h–4h/dia até 28/02/2027 e evita paralisia por escopo excessivo.  
* **Desvantagens:** Requer um modelo central de domínio e ledger coeso desde a primeira fatia para não gerar retrabalho na integração entre ondas.  
* **Esforço:** Médio \| **Impacto:** Alto

# **Comparativo de Trade-offs**

| Critério de Avaliação | Alternativa A (Monólito Estrito) | Alternativa B (EDA \+ Outbox) | Alternativa C (Ondas Verticais) |
| :---- | :---- | :---- | :---- |
| Alinhamento Estratégico | 5/5 | 4/5 | 5/5 |
| Viabilidade Técnica (1 Dev) | 4/5 | 3/5 | 5/5 |
| Profundidade Financeira e Fiscal | 5/5 | 4/5 | 4/5 |
| ROI de Aprendizado Prático | 5/5 | 4/5 | 5/5 |
| Velocidade de Validação | 4/5 | 2/5 | 5/5 |

# **Riscos Mapeados e Mitigações**

1. **Concorrência e Deadlocks no MySQL InnoDB:** Padronizar rigorosamente a ordem de aquisição de locks por identificador de conta/recurso (ordenação lexicográfica ou numérica de IDs antes do lock exclusivo), usar ledger contábil imutável (*append-only*, sem atualização em linha de registros antigos) e garantir chaves de unicidade para controle de idempotência.  
2. **Desgaste por Hiperfoco (Dev Solo):** Respeitar rigorosamente o teto diário de 2h a 4h e manter as pausas planejadas (24/12, 25/12, 31/12 e 01/01), distribuindo a complexidade através do modelo de fatias operacionais.  
3. **Scope Creep Fiscal ou Arquitetural:** Manter o escopo dentro de um monólito modular encapsulado em Docker Compose (eliminando abstrações desnecessárias, interfaces visuais de frontend, microsserviços distribuídos sem propósito e integrações com dispositivos físicos/POS), concentrando o ciclo fiscal em uma emissão assíncrona orientada a eventos.

# **Decisão Consolidada (A \+ B \+ C)**

A estratégia adotada integra a solidez das três abordagens em uma arquitetura equilibrada e incremental:

1. **Base Modular Estrita (Alt A):** Monólito modular em Java 21 / Spring Boot, MySQL (InnoDB) e MyBatis. Uso explícito de SQL, isolamento transacional configurado a nível cirúrgico, ausência deliberada de ORMs opacos e ledger contábil estritamente imutável com partidas dobradas.  
2. **Core Orientado a Eventos e Resiliência (Alt B):** Integração desacoplada de domínios periféricos (Split, Disputas e Ciclo Fiscal) via Apache Kafka associado ao padrão Transactional Outbox. Inclusão de testes de estresse que simulam requisições em duplicidade, latência artificial, falhas transientes e ordenação indeterminada.  
3. **Execução em Fatias Verticais (Alt C):** Roadmap faseado em quatro ondas sequenciais com data-limite em 28/02/2027:  
   * **Onda 1 (até 10/01):** Core do Ledger, Autorização síncrona, Idempotência com Redis/MySQL e Partidas Dobradas.  
   * **Onda 2 (até 25/01):** Mecanismos de Reversão, Estornos Parciais/Totais, Gestão de Disputas e Chargebacks.  
   * **Onda 3 (até 10/02):** Split de Pagamento com regra determinística de centavos residuais, liquidação de repasse ao merchant e ciclo fiscal assíncrono.  
   * **Onda 4 (até 28/02):** Testes de Concorrência Extrema (JMeter/Gatling), simulação de falhas de rede no Outbox, documentação técnica de portfólio e formalização das ontologias.

