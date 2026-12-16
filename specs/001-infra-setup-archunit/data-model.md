# Data Model — 001-infra-setup-archunit

Sem entidades de domínio, tabelas ou migrations (FR-015). Modelo estrutural:

| Conceito | Definição |
|---|---|
| Módulo | `accounting`, `payment`, `settlement`, `fiscal` (domínio); `infrastructure` (transversal); `simulator` (nunca dependência de domínio) |
| Camada | `domain` → `repository` → `service` → `web`/`kafka` (dependência só para dentro) |
| Regra de arquitetura | predicado ArchUnit sobre classes compiladas (ver contracts/archunit-rules.md) |
| Perfil de ambiente | `dev`, `test`, `chaos` (ver contracts/compose-profiles.md) |

Flyway fica configurado com `classpath:db/migration` vazio (sem `V*`); `baseline`/`validate` só ao ligar o banco real.
