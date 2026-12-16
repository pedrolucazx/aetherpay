# Quickstart — validação end-to-end

Pré-requisitos: Java 21, Docker + Compose (só para o passo 3).

1. **Arquitetura (sem Docker):** `./mvnw test` → `ArchitectureRulesTest` verde. Violação deliberada (ex.: `import org.springframework.stereotype.Service;` em `payment/domain/X.java`) → falha apontando classe e regra (SC-001).
2. **Rename:** (antes: `cp .env.example .env`, obrigatório — `MYSQL_PASSWORD` não tem default no código e o Boot lê `.env` via `spring.config.import`) `grep -rn "dev.pedrolucazx.payments" . --exclude-dir={.git,target,graphify-out,.specify,specs}` → vazio; `./mvnw spring-boot:run` (com `dev` de pé) e `curl localhost:8080/health` idêntico ao anterior.
3. **Infra:** `docker compose --profile dev up -d --wait` → 3 serviços `healthy`; `docker compose --profile dev down -v`; repetir `test`/`chaos`.
4. **Gate:** `./mvnw verify` verde.
5. **CI:** PR de código → 1 run; novo push → run anterior cancelado; PR só de `docs/` → nenhum run.
6. **Evidência:** RED (suíte vs. estrutura antiga) e GREEN no `review.md` (FR-012).
