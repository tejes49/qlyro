# QLYRO

[![CI](https://github.com/tejes49/qlyro/actions/workflows/ci.yml/badge.svg)](https://github.com/tejes49/qlyro/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

**Shopify-style query cost limits and points-based rate limiting for any graphql-java /
Spring GraphQL API, in one dependency.**

QLYRO prices every GraphQL operation **before any resolver runs**, rejects it if it is too
expensive, and charges it to a per-client points budget. After execution it measures the
**actual** cost from the response and refunds the difference. Field weights come from the
standard `@cost` / `@listSize` schema directives (IBM Cost Directive spec, Apollo Federation 2.9
dialect).

> **Status:** early development. Nothing has been released yet; the first release will be 0.1.0.

## Modules

| Artifact | Purpose |
|---|---|
| `qlyro-bom` | BOM aligning all QLYRO artifact versions |
| `qlyro-core` | Cost model, calculator and graphql-java `Instrumentation`. Works with any graphql-java server |
| `qlyro-spring-boot-starter` | Spring Boot 4 auto-configuration, headers, budgets, metrics, Actuator endpoint |
| `qlyro-maven-plugin` | Prices operations at build time and fails CI when one is over budget (from 0.4.0) |

## Requirements

- Java 17 or later
- graphql-java 25 or 26
- Spring Boot 4.x for the starter (Spring Boot 3.x is not supported)

## Building

```bash
./mvnw verify          # format check, unit tests, coverage
./mvnw spotless:apply  # format the code
./mvnw -Pit verify     # integration tests (needs Docker)
```

### Known build warnings

Building against graphql-java 26 (`-Dqlyro.graphql-java.version=26.0`) prints a few javac warnings
such as `Cannot find annotation method 'value()' in type 'com.google.errorprone.annotations.DoNotCall'`.
They come from the Guava classes bundled inside graphql-java, are harmless, and do not affect the
build or the artifacts.

## License

[Apache License 2.0](LICENSE)
