# Quality gates

Standard command:

```sh
./mvnw clean verify
```

This runs compilation, annotation processing, Spotless, unit tests, ArchUnit, integration tests, merged JaCoCo generation, merged coverage checks, Checkstyle, and SpotBugs.

## Active gates

| Gate | Requirement |
|---|---|
| Functional tests | 0 failures |
| Skipped tests | 0 unexpected skips |
| Spotless | google-java-format 1.27.0 |
| Checkstyle | 0 violations |
| SpotBugs | 0 findings at Max effort / High threshold |
| ArchUnit | all architecture rules pass |
| Merged JaCoCo line | minimum 90% |
| Merged JaCoCo branch | minimum 75% |
| JaCoCo execution data | `jacoco-unit.exec` and `jacoco-integration.exec` must both exist |

PIT mutation testing and performance benchmarks are not part of the standard lifecycle.

## Objectives versus result

| Objective | Target | Result |
|---|---|---|
| Failed tests | 0 | 0 |
| Checkstyle | 0 | 0 |
| SpotBugs | 0 | 0 |
| Merged line coverage | 90% | 92.9% |
| Merged branch coverage | 75% | 82.6% |
| Mutation coverage | aim 80% in focused scope | 179/189 (95%); not a standard-lifecycle gate |

Coverage is not a production-readiness claim. Remaining gaps are listed in `docs/quality/coverage-report.md`.
