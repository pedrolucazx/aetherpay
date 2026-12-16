# Contrato: `.github/workflows/ci.yml`

- `on`: `pull_request` (branches: `main`; `paths-ignore: docs/**, specs/**, *.md`) + `workflow_dispatch`. Sem `push`.
- `concurrency`: `group: ci-${{ github.ref }}`, `cancel-in-progress: true`.
- Job `test` (`ubuntu-latest`, Java 21 temurin, `cache: maven`): `./mvnw -B test` (unitários + ArchUnit, sem Docker).
- Job `integration` (`needs: test`, mesmo setup): `./mvnw -B verify` (failsafe roda `*IT` com Testcontainers).
- `permissions: contents: read`. Sem artifacts, sem upload de relatório (limite 500 MB).
