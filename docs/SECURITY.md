# Segurança

Laboratório sem dinheiro real e sem dados reais de cartão: todo instrumento de pagamento é simulado e não há PAN/CVV no escopo (spec §1.1). O que precisa de proteção é a **integridade** (ledger, saldos, idempotência) e o que for exposto em rede quando hospedado.

## Integridade (prioridade máxima)

Regras inegociáveis 1–8 do `AGENTS.md`. Ataque relevante aqui é replay e corrida: dupla autorização, evento duplicado, estorno acima do capturado (RF-07).

## Endpoints de simulação

`/simulators/v1/*` injeta falhas e força estados. **Nunca** expostos em ambiente hospedado sem proteção.

- Decidido (ADR 020): só registrados com o profile `chaos` (`@Profile("chaos")`). Deploy hospedado não ativa esse profile.

## Dados armazenados

| Dado | Regra |
|---|---|
| `fiscal_documents.payload_request_xml` / `payload_response_xml` | Não logar o XML completo; logar só id, status e código de retorno |
| `transactions.metadata_json` | Não colocar segredo nem dado pessoal real |
| `disputes.description`, `dispute_evidences.content` | Texto livre: tratar como dado do usuário, nunca interpolar em SQL (MyBatis com `#{}` sempre, nunca `${}`) |

## Segredos

- Credenciais de MySQL, Redis e Kafka só via variável de ambiente (`${VAR}` no properties); `.env` fora do git.
- Nunca em `application.properties` versionado nem no `docker-compose.yml` com valor real.

## SQL

- MyBatis: só `#{param}`. `${}` (substituição literal) é proibido, salvo identificador fixo validado por whitelist.

## Logs

Logar: id da transação, transição de estado, código de erro, eventos de outbox/DLQ.
Nunca logar: segredos, chave de idempotência (nem mensagem de `DuplicateKeyException`, que traz o valor da chave — FR-023), corpo completo da requisição, payload fiscal completo, `metadata_json` inteiro.

## Autenticação

Não especificada nos requisitos (atores são simulados). Na Onda 1 os endpoints de `accounting` (`/accounts`, `/accounts/{id}`, `/accounts/{id}/ledger`) e `payment` (`POST /payments`) não exigem credencial. OAuth2 `client_credentials` (Keycloak) para os clientes da API entra na Onda 2 (ADR 031), junto do filtro HTTP de idempotência; até lá a API não deve ser exposta publicamente sem proteção de rede.

Limites aceitos até a autenticação existir (ADR 035): a `Idempotency-Key` é global e não expira, então dois clientes com a mesma chave colidem (usar UUID); e todo débito trava `ACQUIRER_CLEARING`, então um cliente pode atrasar os demais.

## Checklist por PR

- [ ] Nenhum segredo no diff
- [ ] Nenhum `${}` novo em mapper MyBatis
- [ ] Valores em `long` centavos
- [ ] Nenhum endpoint de simulador acessível fora do profile previsto
