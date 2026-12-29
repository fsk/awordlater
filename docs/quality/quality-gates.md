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
| JaCoCo execution data | `jacoco-unit.exec`, `jacoco-integration.exec`, and `jacoco-merged.exec` must exist and be non-empty |
| Merged JaCoCo XML | `target/site/jacoco-merged/jacoco.xml` must exist and contain LINE and BRANCH counters |
| Mandatory tests | Surefire and Failsafe fail if no tests run; skipped tests fail the standard verify gate |

PIT mutation testing and performance benchmarks are not part of the standard lifecycle.

## Objectives versus result

| Objective | Target | Result |
|---|---|---|
| Failed tests | 0 | 0 |
| Checkstyle | 0 | 0 |
| SpotBugs | 0 | 0 |
| Merged line coverage | 90% | 95.8% |
| Merged branch coverage | 75% | 84.8% |
| Mutation coverage | aim 80% in focused scope | 185/193 (96%); not a standard-lifecycle gate |

Coverage is not a production-readiness claim. Remaining gaps are listed in `docs/quality/coverage-report.md`.
