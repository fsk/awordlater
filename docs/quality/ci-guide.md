# Continuous integration

## Workflows

`.github/workflows/backend-ci.yml` runs on:

- pull requests targeting `master`
- pushes to `master`
- manual `workflow_dispatch`

`.github/workflows/backend-mutation.yml` runs only on manual `workflow_dispatch`.

Neither workflow deploys the application, runs full performance benchmarks, generates million-row datasets, or talks to an external database.

## Requirements

- Linux GitHub-hosted runner
- Java 21 Temurin
- Maven Wrapper
- Docker for PostgreSQL 17 Testcontainers

GitHub token permissions are `contents: read`. Workflows do not use `pull_request_target` and do not require production secrets.

## Commands

CI:

```sh
./mvnw -B -ntp clean verify
```

Local equivalent:

```sh
./mvnw clean verify
```

Mutation testing:

```sh
./mvnw -Pmutation clean test org.pitest:pitest-maven:mutationCoverage
```

## Artifacts

| Artifact | Contents |
|---|---|
| `test-reports` | `target/surefire-reports/`, `target/failsafe-reports/` |
| `coverage-reports` | JaCoCo unit, integration, and merged reports plus `.exec` files |
| `static-analysis-reports` | Checkstyle and SpotBugs XML |
| `mutation-reports` | `target/pit-reports/` |

Successful builds upload `test-reports`, `coverage-reports`, and `static-analysis-reports` with `if-no-files-found: error`. Failed builds upload `diagnostic-reports` with `if-no-files-found: warn`. Artifacts are retained for 14 days.

## Hosted verification

Commit `319fba0c3b0a76ee1d63935dc3bdf0d5d14c4d48` completed GitHub Actions run `52523380408` successfully on `master`. Later unpushed Phase 7 workflow changes remain pending external verification. A local YAML parse is not a hosted run.
