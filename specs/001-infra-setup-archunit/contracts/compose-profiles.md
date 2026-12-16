# Contrato: compose.yaml

| Serviço | Imagem | Porta host (env, default; bind `127.0.0.1`) | Healthcheck | dev | test* | chaos* |
|---|---|---|---|---|---|---|
| mysql | `mysql:8.0` | `MYSQL_PORT` 3306 | `mysqladmin ping` | ✔ | ✔ | ✔ |
| redis | `redis:7.2` | `REDIS_PORT` 6379 | `redis-cli ping` | ✔ | ✔ | ✔ |
| kafka | `apache/kafka:3.7.2` (KRaft; `KAFKA_LISTENERS`/`KAFKA_ADVERTISED_LISTENERS` com `PLAINTEXT_HOST://127.0.0.1:${KAFKA_PORT}`) | `KAFKA_PORT` 9092 | broker-api-versions | ✔ | ✔ | ✔ |

\* Decidido: os perfis só selecionam os mesmos serviços (`profiles: [dev, test, chaos]` em cada serviço), sem serviços duplicados nem portas por perfil. Toxiproxy/simuladores entram no `chaos` em feature própria, com ADR.

- Portas publicadas só em loopback: `"127.0.0.1:${MYSQL_PORT:-3306}:3306"` (idem redis e kafka); o advertised listener do Kafka usa o mesmo `127.0.0.1` para ficar consistente com o bind.
- Comando: `docker compose --profile dev up -d --wait`; derrubar: `docker compose --profile dev down -v`.
- Segredos: `MYSQL_ROOT_PASSWORD`, `MYSQL_PASSWORD` etc. via `${VAR:-valor-local-nao-secreto}`; `.env` ignorado no git, `.env.example` versionado.
- MySQL: `--innodb-lock-wait-timeout=3`, `--character-set-server=utf8mb4`.
