# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.0] - 2026-12-10

First release: cost estimation, maximum-cost rejection and measure mode for graphql-java and
Spring Boot 4.

### Added

- `@cost` / `@listSize` directives in the Apollo Federation 2.9 (`weight: Int!`) and IBM
  (`weight: String!`) dialects; weights may be `Int`, `Float` or numeric `String` in either.
- Schema cost model with weight overrides (`qlyro.weights`), `@listSize` inherited from interfaces,
  and a schema linter (errors, warnings, a summary).
- Cost calculator with the federation (default) and IBM models: slicing arguments (including dot
  paths and list lengths), `assumedSize`, `sizedFields`, argument costs, abstract types, and
  actual cost measured from the response. 18-case conformance suite from the Apollo and IBM
  examples.
- `QlyroInstrumentation` for any graphql-java server: measure and enforce modes, analysis limits
  (`QLYRO_ANALYSIS_LIMIT`), slicing rules (`QLYRO_SLICING_ARGUMENT_REQUIRED`) and maximum cost
  (`QLYRO_COST_LIMIT_EXCEEDED`), all checked before any resolver runs; `extensions.cost` in every
  response; `QlyroReport` in the `GraphQLContext`; `QlyroListener` and `CostBudget` SPIs.
- Spring Boot starter: `qlyro.*` properties with IDE metadata, directive registration, schema lint
  at startup, `X-Qlyro-Cost` header, Micrometer metrics (`qlyro.cost.estimated`,
  `qlyro.cost.actual`, `qlyro.cost.delta`, `qlyro.rejections`).
- Runnable bookstore sample (`qlyro-samples/bookstore`, not published).
- Multi-module Maven build with a BOM; CI on JDK 17, 21 and 25 against graphql-java 25.0 and 26.0,
  plus Spring Boot 4.1 and 4.2 compatibility jobs; release profile for Maven Central.

[Unreleased]: https://github.com/tejes49/qlyro/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/tejes49/qlyro/releases/tag/v0.1.0
