# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.3.0] - 2026-12-23

Calibration advisor: QLYRO watches real responses and suggests `@listSize(assumedSize: …)` values.

### Added

- `ListSizeRecorder` (core): while the actual cost is computed, records the length of every list in
  the response per field — a `Log2Histogram` for fields sized by `assumedSize` or the default list
  size, requested-versus-returned totals for fields sized by slicing arguments — plus the estimated
  and actual cost per field. Nothing is recorded for rejected operations, subscriptions or operations
  without data. Lock-free, bounded by the schema size.
- `Advisor` (core): `niceRound(p95 × headroom)` suggestions once a field has `min-samples`
  observations, flagged `OVER_ESTIMATING` or `UNDER_ESTIMATING`, and rendered as SDL.
- `qlyro` actuator endpoint (needs Spring Boot Actuator; not exposed by default):
  `/actuator/qlyro` (configuration, lint findings, top 20 fields by estimate-versus-actual cost),
  `/actuator/qlyro/advisor` (JSON) and `/actuator/qlyro/sdl` (plain text).
- Properties `qlyro.advisor.enabled` (**false**: opt-in), `qlyro.advisor.min-samples` (200),
  `qlyro.advisor.headroom` (1.25) and `qlyro.advisor.log-interval` (periodic INFO summary, off).
- `QlyroInstrumentation(config, budget, listeners, recorder)`; `CostCalculator.actual(…, observer)`
  with the `ListSizeObserver` interface; `QlyroSchemaLintRunner.findings()`.
- The sample enables the advisor and exposes the `qlyro` endpoint.

### Changed

- The advisor is off by default, so with the default configuration the request path is unchanged
  from 0.2.0. While it is on, the estimate and actual cost also compute a per-field breakdown
  (about 7 % more allocation per request).
- Breakdowns allocate less: an instance with one concrete type adds straight into its parent.

### Breaking changes

- `QlyroAutoConfiguration.qlyroInstrumentation(...)` gained an
  `ObjectProvider<ListSizeRecorder>` parameter. This only affects code that calls the
  auto-configuration bean method directly.

## [0.2.0] - 2026-12-23

Per-client points budgets: every operation is charged its estimated cost to the client's token
bucket and refunded the difference to its actual cost.

### Added

- Budgets (`qlyro.budget.*`, off by default): Bucket4j token buckets with capacity and greedy
  refill; charge before execution, refund `requested − actual` after it; `QLYRO_THROTTLED` with
  `retryAfterSeconds` when the bucket cannot pay, before any resolver runs.
- Local store bounded by Caffeine (`local.max-clients`, `local.idle-timeout`) and Redis store
  (`qlyro.budget.store=redis`) shared by every instance, through Bucket4j's compare-and-swap Lettuce
  proxy manager with a Lettuce `RedisClient` bean or Spring Data Redis; keys expire once the bucket
  would be full again.
- Redis outage handling: every Redis wait bounded by `qlyro.budget.redis.timeout`; a circuit
  breaker (`qlyro.budget.redis.retry-after-failure`) stops calling Redis after a failure and probes
  it with one request at a time; `qlyro.budget.redis.on-failure=open|closed` serves uncharged or
  rejects with `QLYRO_THROTTLED`; gauge `qlyro.budget.redis.available`.
- `BudgetDecision.charged()` and `BudgetDecision.uncharged(remaining)`: a refund is made only for an
  operation whose points were actually taken, never for one served uncharged (for example during a
  Redis outage), skipped in measure mode or costing 0 points.
- `ClientKeyResolver` SPI with `header:<name>` (default `header:X-Api-Key`), `principal` (Spring
  Security, MVC and WebFlux) and `remote-address`; requests without a key share
  `qlyro.budget.anonymous-key`.
- `BudgetPolicyResolver` SPI for per-client capacity and restore rate.
- `RateLimit-Policy` and `RateLimit` headers (IETF draft-ietf-httpapi-ratelimit-headers-12),
  `Retry-After` on throttled operations, and the `budget` block in `extensions.cost`.
- Startup fails when `qlyro.max-operation-cost` is greater than `qlyro.budget.capacity`, and when
  the Redis store lacks its libraries or a connection.
- `QlyroReport.retryAfterSeconds()` and `QlyroReport.throttled()`.
- The bookstore sample runs with budgets on.

### Changed

- `QlyroReport` has a new last component, `retryAfterSeconds`; code that calls its constructor
  must pass it.
- `QlyroWebGraphQlInterceptor` takes the client-key resolver and the anonymous key.
- The starter now depends on `bucket4j_jdk17-core` and Caffeine.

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

[Unreleased]: https://github.com/tejes49/qlyro/compare/v0.3.0...HEAD
[0.3.0]: https://github.com/tejes49/qlyro/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/tejes49/qlyro/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/tejes49/qlyro/releases/tag/v0.1.0
