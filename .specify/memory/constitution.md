# AetherPay Constitution

Os princípios deste projeto vivem em arquivos versionados no repositório. Esta constitution só os referencia, para não existirem duas cópias divergentes.

## Core Principles

### I. Regras inegociáveis

Fonte: `AGENTS.md`, seção **Regras inegociáveis**. Toda spec, plano e tarefa MUST respeitá-las; o "Constitution Check" do plano verifica cada uma delas.

### II. Developer decisions (binding)

`speckit-plan`, `speckit-tasks` e `speckit-implement` MUST seguir `docs/ARCHITECTURE.md` e, quando existir, `docs/DESIGN_SYSTEM.md`. Essas decisões são vinculantes, não sugestões.

- Qualquer conflito (entre o plano/tarefa/código e esses documentos, ou entre os documentos e a spec/ADR) MUST ser reportado explicitamente como conflito, com os trechos em disputa.
- Conflito MUST NOT ser resolvido em silêncio: nem adaptando o documento, nem desviando dele. Parar e perguntar; a resolução vira ADR em `docs/DECISIONS.md`.
- Se `docs/DESIGN_SYSTEM.md` não existe, não há restrição de design a aplicar; não inventar uma.

## Documentation

Fonte de verdade por assunto: tabela **Fonte de verdade** em `AGENTS.md` (`docs/*.md`). Requisito ausente em `docs/PRD.md` = perguntar, não inventar.

## Gate

Comandos do próprio projeto (`pom.xml` / `docs/TESTING.md`); nada de assumir outros:

```bash
./mvnw test      # unitários + ArchUnit; obrigatório antes de qualquer review
./mvnw verify    # build completo; obrigatório antes de abrir/atualizar PR
```

- Não há lint/formatter configurado (`docs/CODE_STYLE.md`); até ser adotado por ADR, não declarar "lint verde".
- Falhou no gate = não pedir review nem fazer `git push`.
- Toda feature de pagamento/ledger é risco Crítico: revisão humana obrigatória.

## Governance

Mudança de princípio = editar `AGENTS.md` no repo (com PR); esta constitution é atualizada via `/speckit-constitution` e versionada semanticamente (MAJOR remove/redefine, MINOR adiciona, PATCH esclarece). Todo PR verifica conformidade com os princípios acima.

**Version**: 1.1.0 | **Ratified**: 2026-12-15 | **Last Amended**: 2026-12-16
