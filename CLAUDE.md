# CLAUDE.md — QLYRO

> **QLYRO** — Shopify-style query cost limits and points-based rate limiting for any
> graphql-java / Spring GraphQL API, in one dependency.

Every GraphQL operation is **priced before any resolver runs**, **rejected** if it is too
expensive, and **charged to a per-client points budget**. After execution the **actual** cost is
measured from the response and the difference is **refunded**. Weights come from the standard
`@cost` / `@listSize` schema directives (IBM Cost Directive spec, Apollo Federation 2.9 dialect).

This file is the single source of truth for building QLYRO with Claude Code, phase by phase.
Sections 6–8 are the **specification**. Section 9 is the **plan**.

---

## 0. Rules for Claude Code (read every session)

1. **One phase at a time, in order.** When a phase is done: run `./mvnw verify`, tick the phase in
   §2, summarise what changed, then **stop and wait for review**. Do not start the next phase
   until asked.
2. **§6 is normative.** If code and spec disagree, the spec wins. If the spec looks wrong, stop and
   raise it — never silently change behaviour. Never edit an expected value in the conformance
   suite (§6.10) to make a test pass.
3. **Don't guess APIs.** Anything listed in §11 must be checked against the real jar / javadoc of
   the pinned version first; record the answer as a new entry in §10 (Decisions).
4. **`qlyro-core` stays framework-free**: no Spring, no Micrometer, no Bucket4j. graphql-java is its
   only framework dependency (`provided` scope).
5. **No new dependency** without adding a line to §10 explaining why.
6. **Commits:** Conventional Commits (`feat(core): …`, `fix(starter): …`, `test: …`, `docs: …`).
   **Never add `Co-Authored-By`, "Generated with Claude", or any Claude/AI trailer to commit
   messages.** Commit only when asked. Never push, tag, or publish unless explicitly asked.
7. Every public type has Javadoc. Every package has a `package-info.java` annotated `@NullMarked`
   (JSpecify).
8. Keep the per-field execution hot path untouched: QLYRO does its work once before execution and
   once after (see D-5).

---

## 1. Project snapshot

| Item | Value |
|---|---|
| Project name | QLYRO (artifacts lowercase `qlyro-*`) |
| groupId | `io.github.tejes49` |
| Base package | `io.github.tejes49.qlyro` |
| Repository | `github.com/tejes49/qlyro` |
| License | Apache-2.0 |
| Java | `release 17`; CI on 17, 21, 25 |
| Spring Boot | 4.0.x compile baseline (Spring for GraphQL 2.0, graphql-java 25); also tested on Boot 4.2 (Spring for GraphQL 2.1, graphql-java 26). **Boot 3.x not supported.** |
| graphql-java | compile against 25.0; CI also runs 26.0 |
| Config prefix | `qlyro.` |
| Error codes | `QLYRO_*` |

### Modules

| Module | Published | Purpose |
|---|---|---|
| `qlyro-bom` | yes | BOM aligning all QLYRO artifact versions |
| `qlyro-core` | yes | Cost model, calculator, graphql-java `Instrumentation`, SPIs. Works with any graphql-java server (Spring GraphQL, DGS, SmallRye, Helidon, plain graphql-java). |
| `qlyro-spring-boot-starter` | yes | Auto-configuration, properties, web interceptor + headers, Bucket4j budgets, Micrometer metrics, Actuator endpoint |
| `qlyro-maven-plugin` | yes (from 0.4.0) | Prices operation files / persisted-query manifests at build time; fails CI over budget |
| `qlyro-samples/bookstore` | **no** | Runnable Spring Boot sample; source of integration tests |
| `qlyro-benchmarks` | **no** | JMH benchmarks (Phase 8) |

### Release map

| Version | Phases | Headline |
|---|---|---|
| 0.1.0 | 0–4 | Cost estimation (both models), max-cost rejection, measure mode, `extensions.cost`, Spring Boot starter, metrics |
| 0.2.0 | 5 | Per-client points budgets (local + Redis), refunds, throttling, RateLimit headers |
| 0.3.0 | 6 | Calibration advisor (`/actuator/qlyro`) |
| 0.4.0 | 7 | Maven plugin (`qlyro:check`, `qlyro:report`) |
| 1.0.0 | 8 | Hardening, benchmarks, docs, API freeze |

---

## 2. Progress tracker

- [x] **Phase 0** — Build skeleton & CI
- [x] **Phase 1** — Schema cost model (directives, weights, linter)
- [x] **Phase 2** — Cost calculator + conformance suite
- [x] **Phase 3** — graphql-java instrumentation (measure/enforce, actual cost)
- [x] **Phase 4** — Spring Boot starter → **release 0.1.0**
- [x] **Phase 5** — Budgets & rate limiting → **release 0.2.0**
- [x] **Phase 6** — Calibration advisor → **release 0.3.0**
- [ ] **Phase 7** — Maven plugin → **release 0.4.0**
- [ ] **Phase 8** — Hardening → **release 1.0.0**

---

## 3. Commands

```bash
./mvnw verify                                   # full build: format check, unit tests, coverage
./mvnw -pl qlyro-core test                      # core only
./mvnw -pl qlyro-core test -Dtest=ConformanceTest
./mvnw -Pit verify                              # integration tests (Testcontainers; Docker needed)
./mvnw -Dqlyro.graphql-java.version=26.0 verify # compatibility matrix run
./mvnw -Dspring-boot.version=4.2.0 -Dqlyro.graphql-java.version=26.0 verify   # Boot 4.2 run
./mvnw spotless:apply                           # format
./mvnw -pl qlyro-samples/bookstore spring-boot:run
./mvnw -Drevision=X.Y.Z -Prelease clean deploy  # publish to Maven Central — ONLY when asked
```

---

## 4. Conventions

- **Formatting:** Spotless + palantir-java-format; `spotless:check` runs in `verify`.
- **Value types:** Java records; configuration via immutable record + builder (`QlyroConfig`).
- **Nullness:** JSpecify (`@NullMarked` packages, `@Nullable` where needed). No `Optional` fields;
  `Optional` only as a return type.
- **Logging:** SLF4J API only. Nothing above DEBUG on the request path except once-per-startup
  messages (lint findings, config summary).
- **Internal vs API:** anything under `…qlyro.core.internal` is not public API.
- **Tests:** JUnit 5 + AssertJ. Names read as behaviour (`estimatesConnectionUsingSizedFields`).
  Unit tests `*Test`, integration tests `*IT` (failsafe, `-Pit`).
- **Coverage:** JaCoCo, ≥ 85 % line coverage on `qlyro-core`, enforced from Phase 2.
- **Doubles inside, longs outside:** cost maths in `double`; points charged/refunded are `long`
  (§6.9).

---

## 5. Architecture

### 5.1 Request flow

```
HTTP request
   │
   ▼
QlyroWebGraphQlInterceptor (starter)      resolve client key → GraphQLContext["qlyro.clientKey"]
   │
   ▼
graphql-java: parse → validate
   │
   ▼
QlyroInstrumentation.beginExecuteOperation (core)
   ├─ CostModel            (built once per GraphQLSchema, cached)
   ├─ ExecutableNormalizedOperation  (fragments merged, @skip/@include applied, variables coerced)
   ├─ CostCalculator.estimate → estimated
   ├─ checks, in order (§7.2): analysis limits → slicing rules → max cost → budget
   └─ enforce: throw AbortExecutionException (no resolver runs) | measure: record only
   │
   ▼
resolvers run                              (QLYRO adds nothing per field)
   │
   ▼
QlyroInstrumentation.instrumentExecutionResult
   ├─ CostCalculator.actual(ENO, response data) → actual
   ├─ CostBudget.refund(key, requested − actual)
   ├─ QlyroListener events → Micrometer metrics; ListSizeRecorder ← observed list sizes (advisor, D-54)
   ├─ result.extensions.cost = { … }
   └─ GraphQLContext["qlyro.report"] = QlyroReport
   │
   ▼
QlyroWebGraphQlInterceptor → headers: X-Qlyro-Cost, RateLimit-Policy, RateLimit, Retry-After
```

### 5.2 `qlyro-core` packages

```
io.github.tejes49.qlyro.core
├── QlyroConfig, Mode (MEASURE|ENFORCE), CostModelKind (FEDERATION|IBM)
├── schema/      QlyroDirectives, CostModel, CostModelFactory, CostModelCache,
│                FieldCostSpec, ListSizeSpec, WeightOverrides, WeightParser,
│                SchemaCostLinter, LintFinding, LintSeverity
├── calc/        CostCalculator, SizeSource (EstimatedSizes | ActualSizes), ArgumentCost,
│                CostResult, CostBreakdown, SlicingViolation
├── budget/      CostBudget (SPI), BudgetDecision, BudgetSnapshot, BudgetPolicy, NoopBudget
├── engine/      QlyroInstrumentation, QlyroState, QlyroReport, QlyroContextKeys,
│                QlyroErrors, QlyroErrorType
├── event/       QlyroListener (SPI, default no-op methods), OperationInfo, EstimatedEvent,
│                RejectedEvent, ThrottledEvent
├── advisor/     (Phase 6) ListSizeRecorder, Log2Histogram, Advisor, Suggestion
└── report/      (Phase 7) OperationSource, ManifestReader, CostReportGenerator, CostReport
resources: META-INF/qlyro/directives-federation.graphqls, directives-ibm.graphqls
```

### 5.3 `qlyro-spring-boot-starter` packages

```
io.github.tejes49.qlyro.spring
├── QlyroAutoConfiguration, QlyroProperties
├── web/       QlyroWebGraphQlInterceptor, ClientKeyResolver (SPI) + Header/Principal/RemoteAddress
│              resolvers, RateLimitHeaders
├── budget/    QlyroBudgetAutoConfiguration, Bucket4jLocalBudget, Bucket4jRedisBudget,
│              BudgetPolicyResolver (SPI)
├── metrics/   MicrometerQlyroListener
├── advisor/   QlyroAdvisor, QlyroAdvisorLogSummary
└── actuator/  QlyroEndpoint, QlyroEndpointAutoConfiguration
resources: META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
```

### 5.4 SPIs (stable from 1.0)

| SPI | Module | Default |
|---|---|---|
| `CostBudget` — `tryConsume(key, points)`, `refund(key, points)`, `snapshot(key)` | core | `NoopBudget` |
| `QlyroListener` — `onEstimated`, `onRejected`, `onThrottled`, `onCompleted` | core | none |
| `ClientKeyResolver` — `Mono<String> resolve(WebGraphQlRequest)` | starter | from `qlyro.budget.client-key` |
| `BudgetPolicyResolver` — `BudgetPolicy resolve(String clientKey)` | starter | global policy |

---

## 6. Cost specification (NORMATIVE)

### 6.1 Terms

| Term | Meaning |
|---|---|
| weight `w(f, C)` | Points for field `f` producing a value of concrete type `C` |
| size `n(f)` | List multiplier for field `f` |
| argument cost `a(f)` | Points for the arguments supplied to `f` |
| estimated cost | Cost computed **before** execution from argument values and assumed sizes |
| actual cost | Same formula, sizes taken from the **response** |
| requested cost | `ceil(estimated)` — what is charged to the budget |
| coordinate | `Type.field` (e.g. `Query.products`) |

### 6.2 Directives

Federation dialect (default, registered by the starter):

```graphql
directive @cost(weight: Int!) on
    ARGUMENT_DEFINITION | ENUM | FIELD_DEFINITION | INPUT_FIELD_DEFINITION | OBJECT | SCALAR

directive @listSize(
  assumedSize: Int
  slicingArguments: [String!]
  sizedFields: [String!]
  requireOneSlicingArgument: Boolean = true
) on FIELD_DEFINITION
```

IBM dialect: identical except `directive @cost(weight: String!)`.
**The reader accepts `Int`, `Float`, or a numeric `String` weight in either dialect** and parses it
to `double`. A non-numeric weight is a lint ERROR naming the coordinate.

### 6.3 Weights

For a field `f` whose unwrapped return type resolves to concrete type `C` (for interfaces/unions,
each possible object type is a `C`), `w(f, C)` is the **first** of:

1. property override `qlyro.weights.[Type.field]`
2. `@cost` on the field definition
3. property override `qlyro.weights.[C]`, then `@cost` on type `C` (object, scalar, or enum type)
4. default: **1** if `C` is an object type; **0** if scalar or enum

Operation base cost: **query 0, mutation 10, subscription 0** (configurable).
Fields whose name starts with `__` (`__typename`, introspection) cost **0** and are not traversed.
`@cost` on an **interface field definition** is ignored (lint WARN); cost comes from implementing
types.

### 6.4 Size `n(f)` — estimation

- Field type is not a list and `f` is not a sized field → `n(f) = 1`.
- `f` has `@listSize(sizedFields: [...])` → `n(f) = 1`, and the resolved size `S(f)` is applied to
  each **direct child** of `f` named in `sizedFields` (each must be a list field). v0.x supports
  plain child names only.
- Otherwise, for a list field, `n(f) = S(f)`.

The `@listSize` of a field of an object type is its own; if it has none, the `@listSize` declared on
the same field by an interface the object type implements, taking the **first** such interface in
`implements` order. The object field's own `@listSize` wins when both exist. (Lint WARN when
implemented interfaces disagree, §9 Phase 1.)

`S(f)` resolution — first match wins:

1. **`slicingArguments`** — for each listed path (dot paths reach nested input fields, e.g.
   `"page.first"`), read the **coerced** argument value: a literal, a variable, or the schema
   default when the argument is omitted. An integer counts as its value; a list counts as its
   length; null/absent is ignored. Let `P` be the values found.
   - If `requireOneSlicingArgument` is true and `|P| ≠ 1` → **slicing violation** (§7.3). For
     costing, continue with `max(P)` if `|P| ≥ 1`, else fall through.
   - If `|P| ≥ 1` → `S(f) = max(P)`.
2. **`assumedSize`**
3. **`qlyro.default-list-size`** (default **50**)

Negative values become 0. Values are capped at `qlyro.analysis.max-list-size` (default 100 000).
Nested list wrappers (`[[T]]`): the outer level uses `S(f)`; each inner level uses
`assumedSize ?? default-list-size`.

### 6.5 Formulas

Let `children(f, C) = Σ cost(g)` over the selections of `f` that apply to concrete type `C`.

**Federation model (default):**

```
item(f) = max over C of [ w(f, C) + children(f, C) ]
cost(f) = max(0, a(f) + n(f) × item(f))
```

**IBM model:**

```
wf(f)   = max over C of w(f, C)                    -- the resolver's own weight, charged once
cost(f) = max(0, wf(f) + a(f)) + n(f) × max over C of children(f, C)
```

**Operation:** `cost(O) = base(O) + Σ cost(root field)`

The two models share weights, sizes, and argument costs. They differ only in **where `n(f)`
multiplies**: federation charges every returned object; IBM charges the list resolver once and
scales only what is under it. Example `users(max: 5) { age }` with `age @cost(2)`:
federation `5 × (1 + 2) = 15`, IBM `1 + 5 × 2 = 11`.

### 6.6 Argument cost `a(f)`

Sum over arguments **explicitly supplied** (literal or variable, non-null) of `v(value)`:

- **Weight of an argument / input field:** `@cost` on the argument or input-field definition, else
  property override `qlyro.weights.[T]` for its named scalar/enum type `T`, else `@cost` on `T`,
  else default (**0** for scalar/enum, **1** for input object). Input object types cannot be
  overridden.
- **Scalar/enum value:** its weight.
- **Input object value:** its weight + Σ `v(field value)` over the supplied input fields.
- **List value:**
  - federation: list weight **once** + each item charged the **same weight** (unweighted:
    scalar/enum items 0, input-object items 1, plus their fields).
  - IBM: list weight **once** + each item at its own default weight.
- Omitted arguments cost 0 (but their default still counts for slicing, §6.4).
- Negative weights are allowed; clamping happens at field level (§6.5).

### 6.7 Selections

- Analyse the graphql-java **`ExecutableNormalizedOperation`** built with coerced variables:
  fragments are merged, `@skip`/`@include` applied, abstract types split per object type.
- **Aliases are separate fields:** `a: products(first: 10) b: products(first: 10)` costs twice.
- `@defer` / `@stream`: costed as if not deferred (v0.x).

### 6.8 Actual cost

Same formula and same argument/base costs, with sizes from the response data:

- list field → its length in the data (null → 0)
- non-list object field → 1 if non-null, else 0
- sized fields → actual length of the sized child list
- concrete type of each object → `__typename` from the data when selected; otherwise max over
  possible types (upper bound)
- subtrees missing from the data (nulled by errors) → 0
- IBM model: a null field still pays `max(0, wf + a)` (its resolver ran); federation: pays `a(f)`
- subscriptions: no actual cost, no refund
- mutations: computed normally; the base cost is never refunded

### 6.9 Rounding, limits, failure

- Compute in `double`. `requested = ceil(estimated)`, `actualPoints = ceil(actual)`,
  `refund = max(0, requested − actualPoints)`.
- NaN/∞ (overflow) → treated as `Long.MAX_VALUE` → always over the max cost.
- Analysis guards on the normalized operation: `maxFieldsCount = qlyro.analysis.max-fields`
  (default 10 000), `maxChildrenDepth = qlyro.analysis.max-depth` (default 30). Exceeding them →
  `QLYRO_ANALYSIS_LIMIT` (enforce) or recorded only (measure).
- If execution produced **no data** after budget was consumed → refund everything except the base
  cost.

### 6.10 Conformance suite (all values pre-verified)

Each case lives in `qlyro-core/src/test/resources/conformance/<NN-name>/` with `schema.graphqls`,
`operation.graphql`, optional `variables.json`, optional `response.json`, and `expected.json`
(`{"model": "...", "estimated": N}` and optionally `"actual": N`). A parameterised
`ConformanceTest` discovers every directory. Cases 1–8 are reconstructed from Apollo's
demand-control docs; 9–14 from the IBM Cost Directive spec (links in §14).

| # | Source | Model | Case | Expected |
|---|---|---|---|---|
| 1 | Apollo | federation | `book { title author { name } publisher { name address { zipCode } } }` | est **4** |
| 2 | Apollo | federation | case 1 with `Address @cost(weight: 5)` | est **8** |
| 3 | Apollo | federation | `bestsellers @listSize(assumedSize: 5)`, same selection, Address 5 | est **40** |
| 4 | Apollo | federation | `newestAdditions(limit: 3) @listSize(slicingArguments: ["limit"])`, same selection | est **24** |
| 5 | Apollo | federation | case 4 with `limit: 7` | est **56** |
| 6 | Apollo | federation | `booksByIds(ids: [3 ids]) { title author { name } }`, slicing on `ids` | est **6** |
| 7 | Apollo | federation | case 6 with 5 ids passed via variables | est **10** |
| 8 | Apollo | federation | `ids @cost(weight: 2)`, 3 ids, `{ title }` | est **11** |
| 9 | IBM | ibm | `users(max: 5) { age }`, `age @cost(weight: "2.0")`, slicing `max` | est **11** |
| 10 | IBM | ibm | case 9, response with 3 users | actual **7** |
| 11 | IBM | federation | case 9 schema/query under federation model | est **15** |
| 12 | IBM | ibm | `topProducts(filter: Filter @cost("15.0")): [String] @cost("5.0")` | est **20** |
| 13 | IBM | ibm | case 12 with `Filter.approx @cost("-12.0")` supplied | est **8** |
| 14 | IBM | ibm | `mostPopularProduct(approx: Approximate @cost("-3.0")): Product @cost("5.0")`, arg supplied | est **2** |
| 15 | QLYRO | federation | bookstore `Home` (§6.11) | est **162** |
| 16 | QLYRO | federation | `Home` with `products(first: 100)` | est **1602** |
| 17 | QLYRO | federation | `Home` with `reviews(first: 50)` | est **1062** |
| 18 | QLYRO | federation | `Home`, response: 4 products, review counts [2, 0, 5, 1] | actual **42** |

README contrast (not a test): graphql-java's default `MaxQueryComplexityInstrumentation` scores
`Home` **13** regardless of `first`.

### 6.11 Reference schema — bookstore (used by cases 15–18 and the sample app)

```graphql
type Query {
  products(first: Int = 20, after: String): ProductConnection!
    @listSize(slicingArguments: ["first"], sizedFields: ["edges"])
  featured: [Product!]! @listSize(assumedSize: 50)      # advisor demo (Phase 6)
}
type ProductConnection { edges: [ProductEdge!]!  pageInfo: PageInfo! }
type ProductEdge { cursor: String!  node: Product! }
type PageInfo { hasNextPage: Boolean!  endCursor: String }
type Product {
  id: ID!
  name: String!
  price: Money!
  stock: Int! @cost(weight: 3)                          # calls the inventory service
  reviews(first: Int!): [Review!]! @listSize(slicingArguments: ["first"])
}
type Money { amount: Float!  currency: String! }
type Review { rating: Int!  author: User! }
type User { name: String! }
```

```graphql
query Home {
  products(first: 10) {
    edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
    pageInfo { hasNextPage }
  }
}
```

Worked estimate (federation):

```
products(first: 10)  ProductConnection            1
├─ pageInfo                                        1
└─ edges ×10                           10 × 16 = 160
   └─ ProductEdge                                  1
      └─ node: Product                             1
         ├─ name                                   0
         ├─ price: Money                           1
         ├─ stock  @cost(3)                        3
         └─ reviews(first: 5) ×5       5 × 2   =  10   (Review 1 + author: User 1)
                                        ESTIMATE = 162
```

Actual with 4 products and reviews [2, 0, 5, 1]: `4 × 6 + 8 × 2 + 1 + 1 = 42`; refund `120`.
Sample seed data must match this exactly.

---

## 7. Runtime behaviour

### 7.1 Modes

- **measure** (default) — never rejects and never changes `data`/`errors`. Adds `extensions.cost`
  and headers (if enabled), emits metrics and "would-reject"/"would-throttle" events. With budgets
  on, budget accounting mirrors enforce: an operation that enforce would reject at steps 1–3 of
  §7.2 runs but is **not** charged (no consume, no refund). Any other operation consumes when the
  bucket can pay; if it cannot, it records `would-throttle` and does **not** consume.
- **enforce** — rejects per §7.2–7.3.

### 7.2 Check order in `beginExecuteOperation`

1. analysis limits (§6.9) → 2. slicing violations (§6.4) → 3. `estimated > max-operation-cost` →
4. budget `tryConsume(clientKey, requested)`.
Rejections in steps 1–3 consume **no** budget. Pure-introspection operations skip the budget when
`qlyro.skip-introspection=true`.

### 7.3 Errors

All rejections throw `AbortExecutionException(List<GraphQLError>)` so **no resolver runs**. Errors
use classification `QlyroErrorType`.

| Code | When | `extensions` |
|---|---|---|
| `QLYRO_COST_LIMIT_EXCEEDED` | estimated > max | `estimatedCost`, `maxCost` |
| `QLYRO_THROTTLED` | budget cannot cover requested | `requestedCost`, `remaining`, `retryAfterSeconds` |
| `QLYRO_SLICING_ARGUMENT_REQUIRED` | `requireOneSlicingArgument` violated | `coordinate`, `slicingArguments`, `provided` |
| `QLYRO_ANALYSIS_LIMIT` | normalized-operation limits exceeded | `limit`, `value` |

Messages: `Operation cost 1602 exceeds the maximum of 1000.` /
`Cost budget exhausted: operation needs 162 points, 100 available. Retry in 2s.`

HTTP status is whatever Spring for GraphQL returns for an aborted operation: **200** under
`Accept: application/json`, **400** under `application/graphql-response+json` (D-43, D-6).

### 7.4 `extensions.cost`

```json
"extensions": {
  "cost": {
    "model": "federation", "mode": "enforce",
    "estimated": 162, "actual": 42, "max": 1000,
    "budget": { "capacity": 1000, "remaining": 958, "restoreRate": 50 }
  }
}
```

`budget` only when budgets are enabled; `actual` absent for subscriptions and rejected operations.
`qlyro.response.extensions=false` hides the block (some teams don't expose cost publicly).

### 7.5 Headers (starter)

- `X-Qlyro-Cost: <requested>`
- With budgets: `RateLimit-Policy` and `RateLimit` per IETF draft-ietf-httpapi-ratelimit-headers-12
  (exact syntax verified in Phase 5, §11; see D-48), `Retry-After: <seconds>` when throttled.

### 7.6 Budget algorithm (token bucket, Bucket4j greedy refill)

- One bucket per client key: capacity `C` points, refill `R` points/second.
- Before execution: `probe = bucket.tryConsumeAndReturnRemaining(requested)`. Not consumed →
  `retryAfterSeconds = ceil(probe.nanosToWaitForRefill / 1e9)` → `QLYRO_THROTTLED`.
- After execution: `bucket.addTokens(refund)` (capped at capacity).
- Worked example (C = 1000, R = 50/s): 1000 → charge 162 → 838 → refund 120 → **958**.
  With 100 left: 162 > 100 → throttled, `Retry-After: ceil(62 / 50) = 2`.
- **Startup check:** `max-operation-cost ≤ capacity`, otherwise fail fast (such a query could never
  be served).
- No key resolved → key `qlyro.budget.anonymous-key` (shared bucket; documented risk).
- Local store: Caffeine-bounded map (`max-clients`, `idle-timeout`) so memory stays bounded.
- Redis outage (D-49e): every Redis wait is bounded by `qlyro.budget.redis.timeout`. A failure opens a
  circuit breaker for `qlyro.budget.redis.retry-after-failure`; while it is open Redis is not called and
  operations follow `qlyro.budget.redis.on-failure` (`open`: served uncharged; `closed`:
  `QLYRO_THROTTLED`, `Retry-After` = time left in the window). Afterwards one request at a time probes
  Redis; success closes the breaker, failure reopens it.
- Redis store: Bucket4j Lettuce proxy manager, key prefix `qlyro:bucket:`, expiry based on the time
  to refill to max.

---

## 8. Configuration reference (`qlyro.*`)

| Property | Default | Notes |
|---|---|---|
| `qlyro.enabled` | `true` | |
| `qlyro.mode` | `measure` | `measure` \| `enforce` |
| `qlyro.cost-model` | `federation` | `federation` \| `ibm` |
| `qlyro.max-operation-cost` | `1000` | |
| `qlyro.default-list-size` | `50` | |
| `qlyro.base-cost.query` / `.mutation` / `.subscription` | `0` / `10` / `0` | |
| `qlyro.weights.[Type.field]` / `qlyro.weights.[Type]` | — | Bracket notation (keys contain dots); YAML `"[Query.search]": 25` |
| `qlyro.analysis.max-fields` | `10000` | |
| `qlyro.analysis.max-depth` | `30` | |
| `qlyro.analysis.max-list-size` | `100000` | |
| `qlyro.skip-introspection` | `true` | |
| `qlyro.schema.register-directives` | `true` | Set `false` if your schema already declares `@cost`/`@listSize` (e.g. federation `@link` import) |
| `qlyro.schema.directive-dialect` | `federation` | `federation` \| `ibm` |
| `qlyro.lint.fail-on-error` | `true` | Lint ERRORs fail startup |
| `qlyro.response.extensions` | `true` | |
| `qlyro.response.headers` | `true` | |
| `qlyro.metrics.enabled` | `true` | |
| `qlyro.metrics.operation-name-tag` | `false` | Opt-in (cardinality) |
| `qlyro.budget.enabled` | `false` | 0.2.0 |
| `qlyro.budget.capacity` | `1000` | points |
| `qlyro.budget.restore-rate` | `50` | points per second |
| `qlyro.budget.client-key` | `header:X-Api-Key` | `header:<name>` \| `principal` \| `remote-address` |
| `qlyro.budget.anonymous-key` | `anonymous` | |
| `qlyro.budget.store` | `local` | `local` \| `redis` |
| `qlyro.budget.local.max-clients` | `100000` | |
| `qlyro.budget.local.idle-timeout` | `1h` | |
| `qlyro.budget.redis.key-prefix` | `qlyro:bucket:` | |
| `qlyro.budget.redis.timeout` | `1s` | Longest wait for Redis per step (connect, one bucket operation); bounds one probe |
| `qlyro.budget.redis.retry-after-failure` | `30s` | Circuit-breaker window after a Redis failure |
| `qlyro.budget.redis.on-failure` | `open` | `open` (serve uncharged) \| `closed` (reject with `QLYRO_THROTTLED`) |
| `qlyro.advisor.enabled` | `false` | 0.3.0; opt-in (D-56) |
| `qlyro.advisor.min-samples` | `200` | |
| `qlyro.advisor.headroom` | `1.25` | |
| `qlyro.advisor.log-interval` | unset | Periodic INFO summary of the suggestions; unset = off |

---

## 9. Phases

### Phase 0 — Build skeleton & CI

**Goal:** an empty multi-module build that is green locally and in CI and can produce
Central-ready artifacts.

Tasks
- [x] Maven wrapper (3.9.x). Parent POM `qlyro-parent` (packaging `pom`) with
      `<revision>0.1.0-SNAPSHOT</revision>` + `flatten-maven-plugin` (CI-friendly versions).
- [x] `dependencyManagement`: **declare `com.graphql-java:graphql-java` explicitly with
      `${qlyro.graphql-java.version}` (default 25.0) before** importing `spring-boot-dependencies`
      (`${spring-boot.version}`, 4.0.x) so the compatibility matrix override wins. Do **not** use
      `spring-boot-starter-parent` as parent (it's a library).
- [x] Pin: JSpecify 1.0.0, Bucket4j `bucket4j_jdk17-*` (latest 8.x — verify), jqwik (test),
      Jackson (test, for conformance files).
- [x] Create modules with `package-info.java`: `qlyro-bom`, `qlyro-core`,
      `qlyro-spring-boot-starter`, `qlyro-maven-plugin`, `qlyro-samples/bookstore`
      (deploy + Central publishing skipped).
- [x] Plugins: compiler (`-parameters`, `-Xlint:all`), surefire, failsafe (`*IT`), jacoco,
      spotless (palantir), enforcer (Java ≥ 17, Maven ≥ 3.9, dependency convergence on core),
      source + javadoc jars.
- [x] `release` profile: maven-gpg-plugin + `central-publishing-maven-plugin`.
- [x] POM metadata required by Central: name, description, url, licenses, developers (tejes49), scm.
- [x] GitHub Actions `ci.yml`: matrix JDK {17, 21, 25} × graphql-java {25.0, 26.0}; extra job
      Boot 4.2 + graphql-java 26.0; job `-Pit` with Docker; Maven cache.
- [x] Files: `LICENSE` (Apache-2.0), `README.md` (skeleton), `CHANGELOG.md` (Keep a Changelog),
      `.gitignore`, `.editorconfig`.

Acceptance
- `./mvnw verify` green locally and in CI.
- `./mvnw -Prelease -DskipTests -Dgpg.skip verify` produces jar + sources + javadoc for published
  modules only.

### Phase 1 — Schema cost model (`qlyro-core`)

**Goal:** turn a `GraphQLSchema` into an immutable `CostModel`, and lint it.

Tasks
- [x] `QlyroDirectives`: SDL text for both dialects (§6.2) + resources
      `META-INF/qlyro/directives-federation.graphqls`, `directives-ibm.graphqls`.
- [x] `WeightParser`: `IntValue` / `FloatValue` / numeric `StringValue` → `double`; errors name the
      coordinate.
- [x] `CostModelFactory.from(GraphQLSchema, WeightOverrides)`: read applied directives
      (`getAppliedDirective("cost")`, `("listSize")`) on field definitions, object/scalar/enum
      types, arguments, input fields. Implement precedence §6.3.
- [x] `CostModel` (immutable): field weights per concrete type, `ListSizeSpec` per coordinate,
      argument / input-field / scalar / enum weights.
- [x] `CostModelCache`: single-entry identity cache (`schema → model`), thread-safe.
- [x] `WeightOverrides` from `Map<String, Double>`; unknown coordinates are an error.
- [x] `SchemaCostLinter` →
  - ERROR: `slicingArguments` names an unknown or non-integer/non-list argument; `sizedFields`
    names an unknown or non-list child; `@listSize` on a non-list field without `sizedFields`;
    `assumedSize` + `slicingArguments` where a slicing argument has a default or
    `requireOneSlicingArgument` is true (IBM rule); non-numeric weight; weight override naming an
    unknown or non-overridable coordinate (`unknown-weight-override`).
  - WARN: list field with no size information, own or inherited from an interface (falls back to
    default list size) — **only** when an item can cost something (object/interface/union items,
    or scalar/enum items with a non-zero weight), and **except** children covered by a parent's
    `sizedFields`; `@cost` on an interface field (ignored); negative weight; `*Connection`-shaped
    return type without `sizedFields`; implemented interfaces declaring different `@listSize` for
    the same field (`conflicting-interface-list-size`).
  - INFO: number of priced coordinates.

Tests
- One test per lint finding; weight parsing (`2`, `2.5`, `"2.0"`, `"abc"`); precedence order;
  interface/union handling; cache identity; bookstore schema lints with zero ERRORs.

Acceptance
- `CostModel` for the bookstore schema exposes exactly the weights/sizes in §6.11.

### Phase 2 — Cost calculator + conformance suite (`qlyro-core`)

**Goal:** a single tree walk that produces estimated and actual cost exactly per §6.

Tasks
- [x] `NormalizedOperations` helper: build `ExecutableNormalizedOperation` via
      `ExecutableNormalizedOperationFactory.createExecutableNormalizedOperation(schema,
      operationDefinition, fragments, coercedVariables, options)` with
      `Options.defaultOptions().maxFieldsCount(..).maxChildrenDepth(..)`.
- [x] `CostCalculator.estimate(eno, model, config)` and `CostCalculator.actual(eno, model, config,
      data)` — one recursive walk parameterised by `SizeSource` (`EstimatedSizes` / `ActualSizes`).
- [x] Both models (§6.5) as a strategy on `CostModelKind`.
- [x] `ArgumentCost` per §6.6 (supplied vs omitted arguments — verify ENF API, §11).
- [x] Slicing resolution incl. dot paths, list-length arguments, defaults, violations (§6.4).
- [x] Abstract types: group child ENFs by object type name, take max (§6.5); actual cost uses
      `__typename` when present (§6.8).
- [x] `CostResult`: total, slicing violations, optional `CostBreakdown` (per-coordinate count and
      cost) for debugging and the advisor.
- [x] Conformance harness + all 18 cases of §6.10.
- [x] jqwik property test: for random responses whose list lengths ≤ the estimated sizes and
      non-negative weights, `actual ≤ estimated` in both models.

Acceptance
- 18/18 conformance cases green on graphql-java 25.0 **and** 26.0.
- Core coverage ≥ 85 %.

### Phase 3 — graphql-java instrumentation (`qlyro-core`)

**Goal:** a drop-in `Instrumentation` that works with plain graphql-java — no Spring.

Tasks
- [x] `QlyroInstrumentation implements Instrumentation` — constructor
      `(QlyroConfig, CostBudget, List<QlyroListener>)`.
- [x] `createStateAsync` → `QlyroState`.
- [x] `beginExecuteOperation`: from `ExecutionContext` get schema, operation definition,
      fragments, coerced variables, `GraphQLContext`; build ENO; estimate; run the §7.2 checks;
      enforce → throw `AbortExecutionException(List.of(error))`; measure → emit events only.
- [x] `instrumentExecutionResult`: actual cost (query/mutation with data), refund, listener
      `onCompleted`, add `extensions.cost` via `ExecutionResult.transform`, store `QlyroReport` in
      the `GraphQLContext` under `QlyroContextKeys.REPORT`.
- [x] `QlyroErrors` + `QlyroErrorType` (§7.3).
- [x] Listener isolation: exceptions from listeners are caught and logged at WARN once per
      listener class; a request never fails because of a listener.
- [x] Client key read from `GraphQLContext` key `qlyro.clientKey`, default `anonymous`.

Tests (plain `GraphQL.newGraphQL(schema).instrumentation(...)`, bookstore with in-memory wiring)
- `Home` → `extensions.cost.estimated = 162`, `actual = 42`.
- Enforce + `first: 100` (1602 > 1000) → `QLYRO_COST_LIMIT_EXCEEDED` and **zero resolver calls**
  (assert with a counter).
- Measure + `first: 100` → data returned, listener got a would-reject event.
- Fake `CostBudget`: throttle path; refund of exactly 120 for `Home`.
- Mutation base 10; subscription has no actual cost; introspection is free.
- A throwing listener does not break the request.

Acceptance
- All above green; no per-field instrumentation methods overridden (D-5).

### Phase 4 — Spring Boot starter → release 0.1.0

**Goal:** add one dependency, get cost limits.

Tasks
- [x] `QlyroProperties` (`@ConfigurationProperties("qlyro")`) +
      `spring-boot-configuration-processor` (IDE metadata).
- [x] `QlyroAutoConfiguration`: `@AutoConfiguration(before = GraphQlAutoConfiguration.class)`
      (Boot 4 package — verify), `@ConditionalOnClass({GraphQL.class, GraphQlSource.class})`,
      `@ConditionalOnProperty(prefix = "qlyro", name = "enabled", matchIfMissing = true)`.
- [x] Beans: `QlyroConfig`, `CostBudget` (`NoopBudget` until Phase 5), `QlyroInstrumentation`
      (verify Boot registers `Instrumentation` beans into `GraphQlSource`), a
      `GraphQlSourceBuilderCustomizer` adding the directive SDL resource when
      `register-directives=true`, a lint runner over the final schema
      (`SmartInitializingSingleton` + `GraphQlSource.schema()`), `QlyroWebGraphQlInterceptor`.
- [x] Interceptor (0.1.0 scope): `X-Qlyro-Cost` header from the `QlyroReport`.
- [x] `MicrometerQlyroListener` (only when a `MeterRegistry` bean exists):
      `qlyro.cost.estimated`, `qlyro.cost.actual`, `qlyro.cost.delta` (DistributionSummary; tags
      `operation.type`, `outcome`), `qlyro.rejections` (Counter; tags `reason`, `mode`). No
      client-key tags; operation-name tag opt-in.
- [x] Sample `qlyro-samples/bookstore`: schema §6.11, in-memory data exactly as §6.11 (4 products,
      reviews [2, 0, 5, 1]), `qlyro.mode=enforce`, `max-operation-cost=1000`.
- [x] Integration tests (`@SpringBootTest(webEnvironment = RANDOM_PORT)` + `HttpGraphQlTester`):
  - `Home` → estimated 162, actual 42, header `X-Qlyro-Cost: 162`.
  - `first: 100` → `QLYRO_COST_LIMIT_EXCEEDED`.
  - **Record the HTTP status** for the aborted operation under `application/json` and
    `application/graphql-response+json`; document both in README and as a new decision in §10.
  - `ApplicationContextRunner`: disabled via property; absent when spring-graphql missing;
    `register-directives=false` respected; lint ERROR fails startup.
- [x] README v0.1: install, 60-second quick start, directives, config table, how cost is computed
      (summary of §6 + worked example), **measure → enforce rollout guide**, comparison with
      graphql-java's default complexity (13 vs 162).
- [x] CHANGELOG 0.1.0.

Acceptance
- Sample runs; ITs green on the Boot 4.0 and Boot 4.2 CI jobs.
- Released per §13 and verified by consuming
  `io.github.tejes49:qlyro-spring-boot-starter:0.1.0` in a fresh Boot 4 project.

### Phase 5 — Budgets & rate limiting → release 0.2.0

**Goal:** per-client points budgets with refunds, local or Redis.

Tasks
- [x] `ClientKeyResolver` SPI (`Mono<String> resolve(WebGraphQlRequest)`) + built-ins:
      `header:<name>`; `principal` (Spring Security — MVC `SecurityContextHolder`, WebFlux
      `ReactiveSecurityContextHolder`; `@ConditionalOnClass`); `remote-address` (verify API; no
      `X-Forwarded-For` trust by default).
- [x] Interceptor puts the key into the execution input's `GraphQLContext` (verify
      `configureExecutionInput`).
- [x] `Bucket4jLocalBudget`: Caffeine `Cache<String, Bucket>` (max-clients, idle-timeout);
      `Bandwidth.builder().capacity(C).refillGreedy(R, Duration.ofSeconds(1))`.
- [x] `Bucket4jRedisBudget`: `bucket4j_jdk17-lettuce` (optional dependency,
      `@ConditionalOnClass`), CAS-based proxy manager, key prefix, expiry strategy.
- [x] `BudgetPolicyResolver` SPI (default: global capacity/restore-rate).
- [x] Throttle error, `Retry-After`, `RateLimit-Policy`/`RateLimit` headers, `budget` block in
      `extensions.cost`.
- [x] Refund + measure-mode semantics (§7.1, §7.6, §6.9 "no data").
- [x] Startup validation `max-operation-cost ≤ capacity`.

Tests
- Unit: consume/refund/retry-after using a controllable Bucket4j time source (verify API).
- Worked example: `Home` → remaining 958 after refund; with 100 left → `QLYRO_THROTTLED`,
  `Retry-After: 2`.
- Concurrency: 50 threads × 100 requests on one key never exceed capacity + refill.
- `*IT` with Testcontainers Redis: two application contexts share one bucket.
- Header syntax tests against the verified draft-12 format.

Acceptance
- All green; README "Rate limiting" section; CHANGELOG 0.2.0; released per §13.

### Phase 6 — Calibration advisor → release 0.3.0

**Goal:** tell users which `assumedSize` values to use, from real traffic.

Tasks
- [x] During the actual-cost walk, record observed list lengths per coordinate for fields sized by
      `assumedSize` / default list size and for sized fields → `ListSizeRecorder`
      (`ConcurrentHashMap<String, Log2Histogram>`, bounded by schema size).
- [x] `Log2Histogram`: buckets `0, 1, 2–3, 4–7, … , ≥ 65536` with `LongAdder`s; p50/p95/p99 =
      bucket upper bound; track max.
- [x] `Advisor`: for coordinates with ≥ `min-samples`, `suggested = niceRound(p95 × headroom)`
      (nice steps 1, 2, 5, 10, 20, 25, 50, 100, …). Flags: `OVER_ESTIMATING` (suggested <
      current / 2), `UNDER_ESTIMATING` (p95 > current). Slicing fields: informational
      requested-vs-returned ratio only.
- [x] Actuator `@Endpoint(id = "qlyro")`: `GET /actuator/qlyro` (config summary, lint findings,
      top 20 coordinates by estimate-vs-actual delta), `GET /actuator/qlyro/advisor` (JSON),
      `GET /actuator/qlyro/sdl` (text: suggested `@listSize` lines). Not exposed by default —
      document `management.endpoints.web.exposure.include=qlyro`.
- [x] Optional periodic log summary (`qlyro.advisor.log-interval`).

Tests
- Histogram maths; nice rounding; endpoint JSON snapshot.
- Sample: `featured` returns 3 products; after 200 requests `/actuator/qlyro/sdl` prints
  `featured: [Product!]! @listSize(assumedSize: 5)` (3 × 1.25 = 3.75 → 5).

Acceptance
- All green; README "Calibrating your schema"; CHANGELOG 0.3.0; released per §13.

### Phase 7 — Maven plugin → release 0.4.0

**Goal:** price every client operation at build time and fail CI when one is over budget.

Tasks
- [ ] `qlyro-core` `report` package: `OperationSource` (files / manifests), `ManifestReader`
      (Apollo persisted-query manifest; Relay `id → text` map — verify formats),
      `CostReportGenerator` (schema via `UnExecutableSchemaGenerator.makeUnExecutableSchema`,
      adding QLYRO directive SDL when not declared) → per operation: name, estimated cost,
      `unbounded` flag (slicing value comes from a variable with no default and no example
      variables), top 5 cost contributors.
- [ ] Module `qlyro-maven-plugin` (packaging `maven-plugin`, `maven-plugin-plugin`,
      `maven-plugin-api` + annotations `provided`). Goals `qlyro:report` (no default phase) and
      `qlyro:check` (default phase `verify`).
- [ ] Parameters: `schemaDirectory` (default `src/main/resources/graphql`), `schemaIncludes`,
      `operationsDirectory`, `operationIncludes`, `manifest`, `maxCost` (required for `check`),
      `costModel`, `defaultListSize`, `variablesDirectory` (`<OperationName>.json`),
      `failOnUnbounded` (false), `skip`.
- [ ] Outputs: console table sorted by cost, `target/qlyro/cost-report.json`,
      `target/qlyro/cost-report.md` (ready to paste as a PR comment).
- [ ] maven-invoker-plugin ITs in `src/it/`: `passing`, `failing-over-budget`, `apollo-manifest`,
      `unbounded-variable`, each with `verify.groovy`.

Acceptance
- `check` fails with a message listing offending operations and their costs; report output is
  stable (snapshot); CHANGELOG 0.4.0; released per §13.

### Phase 8 — Hardening → release 1.0.0

Tasks
- [ ] `qlyro-benchmarks` (JMH, unpublished): estimate cost for 50 / 200 / 1000-field operations;
      measure against graphql-java validation time for the same operation and publish both
      numbers in the README.
- [ ] Fuzz test: random operations generated from the bookstore schema → no exceptions, cost ≥ 0,
      deterministic.
- [ ] Docs folder: `cost-model.md` (from §6), `rollout-guide.md`, `federation.md`
      (`register-directives=false`), `dgs.md` (verify the starter works with DGS on Spring GraphQL),
      `plain-graphql-java.md` (manual wiring of `QlyroInstrumentation`).
- [ ] README compatibility matrix (only combos CI actually tests).
- [ ] API review: confirm `internal` packages; freeze SPI names (§5.4); add japicmp/revapi from
      1.0.
- [ ] `SECURITY.md`, `CONTRIBUTING.md`, issue templates.

Acceptance
- 1.0.0 released; benchmarks and matrix documented.

---

## 10. Decisions log

| ID | Decision | Why |
|---|---|---|
| D-1 | Name QLYRO; artifacts `qlyro-*`; package `io.github.tejes49.qlyro`; prefix `qlyro.`; codes `QLYRO_*` | Consistent branding |
| D-2 | Default cost model = **federation**; `ibm` available | One easy-to-explain number, matches Federation 2.9 SDL, Apollo's published examples become free conformance tests |
| D-3 | Registered directive dialect defaults to federation (`weight: Int!`); reader accepts Int/Float/numeric String in both | Works with either style of schema |
| D-4 | Analyse the `ExecutableNormalizedOperation` in `beginExecuteOperation` | Variables coerced, fragments/`@skip`/`@include`/abstract types resolved. graphql-java 26 merged its validation rules into one `OperationValidator`, so custom validation rules are a fragile hook |
| D-5 | Actual cost computed **from the response shape** in `instrumentExecutionResult`; no per-field hooks | Zero hot-path overhead; abstract types without `__typename` fall back to max (upper bound) |
| D-6 | Throttling is a GraphQL error `QLYRO_THROTTLED` + `Retry-After`/`RateLimit` headers, not HTTP 429 | Spring's `WebGraphQlInterceptor` can add response headers but status isn't exposed; same approach as Shopify. Revisit after 1.0 |
| D-7 | `measure` is the default mode and never rejects | Safe adoption: observe in prod, then enforce |
| D-8 | Default list size 50 | Conservative (over-estimates), same default as Hot Chocolate; the advisor tunes it |
| D-9 | Core has no Spring/Micrometer/Bucket4j; graphql-java `provided` | Reusable by DGS, SmallRye, Helidon, plain graphql-java; users' graphql-java version wins |
| D-10 | Spring Boot 4.x only; import `spring-boot-dependencies` BOM | Libraries shouldn't inherit `spring-boot-starter-parent` |
| D-11 | Budgets via Bucket4j (`bucket4j_jdk17-*`); local store bounded by Caffeine | Battle-tested token bucket; Redis support for free |
| D-12 | No client-key or operation-name metric tags by default | Metric cardinality |
| D-13 | Phase 0 files written from this document: the repository contained only `CLAUDE.md` (owner chose this over supplying the files) | Files described in the Phase 0 task were not present |
| D-14 | Versions verified on Maven Central (2026-12-09): Spring Boot **4.0.10** (latest 4.0.x; 4.1.3 and 4.2.0 also exist); graphql-java **25.0** / matrix **26.0** (25.2 and 26.2 exist; kept per §1); **JSpecify 1.0.1** (was 1.0.0 in §9: newer patch); **Bucket4j 8.23.0** (`bucket4j_jdk17-core`/`-lettuce`); **jqwik 1.10.2**; Maven wrapper **3.9.11** as requested (3.9.16 is the latest 3.9.x). Plugins: compiler 3.16.0, surefire/failsafe 3.6.1, jar 3.5.1, resources 3.5.0, install/deploy 3.2.0, clean 3.5.0, site 3.22.0, source 3.4.0, javadoc 3.12.0, enforcer 3.7.0, dependency 3.11.0, gpg 3.2.8, plugin-plugin 3.16.0, invoker 3.10.1, wrapper 3.3.4, flatten 1.10.1, jacoco 0.8.16, spotless 3.12.0 + palantir-java-format 2.103.0, central-publishing 0.12.0 | §11 Phase 0; rule 3 |
| D-15 | Verified: the explicit `graphql-java` entry in `dependencyManagement` overrides the Boot BOM, including downwards. Boot 4.0.10 manages 25.1 and Boot 4.2.0 manages 26.1, yet `dependency:tree` resolves 25.0 by default and 26.0 with `-Dqlyro.graphql-java.version=26.0`, in `qlyro-core` and transitively in the sample (via spring-graphql 2.0.7 / 2.1.0) | §11 Phase 0 |
| D-16 | Test stack comes from the Boot BOM: JUnit **6.0.3**, AssertJ 3.27.7, Jackson **3** (`tools.jackson.core:jackson-databind` 3.1.8) for conformance files. jqwik 1.10.2 is built against JUnit Platform 1.14 but was verified to run on JUnit Platform 6.0.3 (throwaway `@Property` test), and `dependencyConvergence` on `qlyro-core` passes | No extra pins needed; jqwik/JUnit 6 compatibility was the main risk |
| D-17 | Dependencies added: `org.jspecify:jspecify` (compile, all modules: `@NullMarked`, rule 7); `spring-boot-autoconfigure` (starter); `maven-plugin-api` 3.9.11 + `maven-plugin-annotations` (provided, plugin; API version = minimum supported Maven); `spring-boot-starter-graphql` + `spring-boot-starter-webmvc` (sample, Boot 4 starter names); test deps per D-16 | Rule 5 |
| D-18 | Flattened POMs (`target/.flattened-pom.xml`): published jars use flatten mode `ossrh`, giving standalone POMs with no `<parent>`, resolved versions, test deps dropped and Central metadata. So `qlyro-parent` is **not published**. `qlyro-bom` uses mode `bom` with only its own `dependencyManagement` interpolated; its entries keep `${project.version}`, which consumers resolve against the BOM's literal `<version>` (verified with a separate consumer project). Rejected: `resolve` (copies ~1 800 Boot BOM entries into the QLYRO BOM) and `resolveCiFriendliesOnly` (does not rewrite `${revision}` inside `dependencyManagement`; flatten 1.10.1 has no `licenses` handler) | Clean consumer POMs; the BOM must not leak Spring Boot's dependency management |
| D-19 | Central exclusions: `central-publishing-maven-plugin` `excludeArtifacts` = `qlyro-parent`, `qlyro-maven-plugin` (until 0.4.0, then remove it from the list), `qlyro-sample-bookstore`; those modules also set `maven.deploy.skip`/`maven.source.skip`/`maven.javadoc.skip`/`gpg.skip`. Verified with `-Prelease -DskipUpload=true deploy`: the local bundle contains only `qlyro-bom` (pom), `qlyro-core` and `qlyro-spring-boot-starter` (jar, sources, javadoc, pom). Answers the §11 Phase 7 item early | Publish only the artifacts listed in §1 |
| D-20 | javadoc fails on a module with only `package-info.java` ("No public or protected classes"), so each published module needs one public type. Added `Mode` and `CostModelKind` (core root package, §5.2) and `QlyroAutoConfiguration` (starter, inert: no beans, no `AutoConfiguration.imports` entry until Phase 4) | Phase 0 acceptance requires javadoc jars |
| D-21 | Sources, javadoc and GPG run only under `-Prelease`; failsafe only under `-Pit`; JaCoCo `prepare-agent` + `report` only (85 % `check` added in Phase 2) | Fast default `verify`. Consequence: javadoc errors surface only under `-Prelease` |
| D-22 | `qlyro-maven-plugin` uses packaging `maven-plugin` now, with `goalPrefix=qlyro` and `skipErrorNoDescriptorsFound=true` until mojos exist (Phase 7) | Packaging fixed from the start |
| D-23 | CI: an extra Spring Boot **4.1.3** compatibility job (graphql-java 25.0) alongside Boot 4.2.0 + graphql-java 26.0; `actions/checkout@v7`, `actions/setup-java@v6` (latest majors). Added `.gitattributes` (LF for `mvnw`, CRLF for `*.cmd`) so the wrapper runs on Linux runners when committed from Windows | Requested Boot 4.1 check; cross-platform wrapper |
| D-24 | graphql-java APIs verified on **25.0 and 26.0** (`javap`: the 80 public members used have identical signatures; a runtime probe gives identical output): `getAppliedDirective(String)` on `GraphQLFieldDefinition`, `GraphQLObjectType`, `GraphQLScalarType`, `GraphQLEnumType`, `GraphQLArgument`, `GraphQLInputObjectField`; `GraphQLAppliedDirective.getArgument(String)`; `GraphQLAppliedDirectiveArgument.getArgumentValue()` / `getValue()`; `hasSetDefaultValue()`; `GraphQLSchema.getAllTypesAsList()` / `getImplementations(..)`; `GraphQLTypeUtil.unwrapAll/unwrapNonNull/isList/simplePrint`; `UnExecutableSchemaGenerator.makeUnExecutableSchema` and `SchemaGenerator` + `RuntimeWiring.MOCKED_WIRING`. Not used: `graphql.schema.idl.DirectiveInfo` (exists in 25.0, removed in 26.0). Tests build schemas with `UnExecutableSchemaGenerator` | §11; rule 3 |
| D-25 | Applied-directive values on SDL-built schemas: `getArgumentValue()` holds the **literal AST** (`IntValue` for `@cost(weight: 5)`, `StringValue` for `"5.0"`, `ArrayValue`, `BooleanValue`). An omitted argument with a default is present with its default (`requireOneSlicingArgument` → `BooleanValue(true)`); an omitted one without a default is `isNotSet()`. `getValue()` coerces to Java (`Integer`, `String`, `List<String>`, `Boolean`). QLYRO reads the `@cost` weight from the raw value (literal or, in programmatic schemas, Java) through `WeightParser`, and `@listSize` through `getValue()`. Under the Int dialect `@cost(weight: "abc")` already fails schema building (`SchemaProblem`); under the IBM dialect it builds, and the linter reports `invalid-weight`. `@cost` on an interface field is not copied to the implementing fields | Dialect-independent reading (§6.2) |
| D-26 | A numeric weight string is a decimal number with optional sign and exponent, surrounding whitespace allowed (`"2"`, `"2.0"`, `"-3.0"`, `"1e3"`). Rejected: `NaN`, `Infinity`, hex, Java suffixes (`2d`), and any value that is not finite as a `double` | §6.2 says "numeric String" without a grammar; `Double.parseDouble` alone accepts too much |
| D-27 | Overridable coordinates: `Type.field` only for fields of **object** types; `Type` only for object, scalar and enum types. Interface/union/input coordinates, malformed keys and introspection names count as unknown: the linter reports ERROR `unknown-weight-override`, and `CostModelFactory` throws listing every bad key. Stripping Spring's `[...]` brackets is the starter's job (Phase 4) | An override on an interface field would be silently ignored, like `@cost` there (§6.3), so make it loud |
| D-28 | Argument / input-field weights (§6.6): `@cost` on the argument or input field → override `qlyro.weights.[T]` for its named scalar/enum type `T` → `@cost` on `T` → default (0 scalar/enum, 1 input object). `CostModel.inputTypeWeight` for a scalar/enum type therefore equals its `typeWeight`. Input object types stay non-overridable (D-27). *(Revised after Phase 1 review: originally `@cost` only.)* | Owner decision: one override should price a scalar wherever it appears |
| D-29 | Coordinates follow the GraphQL schema-coordinate syntax: `Type`, `Type.field`, `Type.field(arg:)`, input fields `Input.field`. `CostModel` stores fields of object **and** interface types. Interface-field weights are per implementation type and ignore `@cost` on the interface field. **`@listSize` fallback (§6.4):** an object-type field without its own `@listSize` uses the one on the same field of the first implemented interface declaring one, in `implements` order (graphql-java 25.0 and 26.0 both return `getInterfaces()` in declaration order, verified). Interface coordinates keep their declared spec. Lint WARN `conflicting-interface-list-size` when implemented interfaces declare different specs. *(Revised after Phase 1 review: originally no inheritance.)* | Owner decision: interface-level sizing should not have to be repeated on every implementation |
| D-30 | Lint interpretations of §9 Phase 1: an "integer" slicing argument is built-in `Int` (custom integer scalars are an ERROR); dot paths go through non-list input objects; "a slicing argument has a default" means any element on the path has one. `unsized-list` is checked on object-type fields only (interfaces through their implementations), uses the effective `@listSize` (own or inherited, D-29), and fires only when an item can cost something: object/interface/union items, or scalar/enum items whose weight is non-zero (field override → field `@cost` → type override → type `@cost`; invalid weights count as 0). `sizedFields` coverage includes the implementations of an interface return type and inherited specs. "`*Connection`-shaped" means the unwrapped return type's name ends in `Connection`. INFO counts distinct coordinates carrying `@cost`, `@listSize` or an override. Findings are sorted ERROR → WARN → INFO, and each has a stable string `code` (constants on `SchemaCostLinter`). *(Revised after Phase 1 review: `unsized-list` narrowed; `unknown-weight-override` and `conflicting-interface-list-size` added to §9.)* | Spec leaves these details open; each rule has a test |
| D-31 | Accepted build warnings: compiling `qlyro-core` against graphql-java **26.0** prints javac warnings such as `Cannot find annotation method 'value()' in type 'com.google.errorprone.annotations.DoNotCall'` (also `GwtCompatible`, `InlineMe`). They come from the Guava classes bundled in graphql-java under `graphql.com.google.common`, which still reference Guava's annotation classes that the jar does not include. They are harmless, do not fail the build, and do not appear on 25.0. No dependency is added to silence them (rule 4). Revisit only if `-Werror` is ever enabled | Not caused by QLYRO code; the alternative is an extra `provided` dependency in core |
| D-32 | ENO/ENF APIs verified on **25.0 and 26.0** (`javap` plus a runtime probe, identical output): `ExecutableNormalizedOperationFactory.createExecutableNormalizedOperation(schema, OperationDefinition, Map<String, FragmentDefinition>, CoercedVariables, Options)`; `Options.defaultOptions().maxFieldsCount(int).maxChildrenDepth(int)`; `ExecutableNormalizedField.getResultKey/getAlias/getName/getObjectTypeNames/getChildren/getFieldDefinitions(schema)/getNormalizedArguments/getResolvedArguments`; `NormalizedInputValue.getTypeName/getValue/isListLike/isNonNullable`; `ENO.getTopLevelFields/getOperation`. Only differences: the ENO constructor and 26.0's extra `getOperationDirectives()`, neither used. Exceeding the limits throws `AbortExecutionException` with the messages `Maximum field count exceeded. N > M` / `Maximum query depth exceeded. N > M` (no structured fields), which `NormalizedOperations` parses into `AnalysisLimitExceededException(limit, max, value)`. **Fallback:** reading the message must never break analysis. Any `AbortExecutionException` from the factory is still reported as an analysis limit (`QLYRO_ANALYSIS_LIMIT`) with the **configured** maximum and `value = null` when the text is not recognised; no exception escapes and no guessed number is reported. The limit kind is taken from the wording (`depth` / `field`); if the message names neither, the factory is run once more with the depth limit lifted and the field limit kept (work stays bounded by `maxFields`): aborting again means the field limit, otherwise the depth limit. Unit-tested with invented messages | §11 Phase 2; rule 3 |
| D-33 | **Supplied vs defaulted arguments:** `getNormalizedArguments()` holds only arguments written in the operation (literal, or a variable that was provided); an explicit `null` is present with value `null`; input-object values are `Map<String, NormalizedInputValue>` of the supplied fields only, without defaults; list values are lists of AST values / maps / lists. `getResolvedArguments()` holds coerced Java values **including** schema and input-field defaults. QLYRO prices arguments (§6.6) from the normalized arguments and resolves slicing sizes (§6.4, including dot paths and defaults) from the resolved arguments | §11 Phase 2 ("how to tell an explicitly supplied argument from a defaulted one") |
| D-34 | `QlyroConfig` record introduced in Phase 2 (mode, cost model, max operation cost, default list size, base costs, weight overrides, analysis limits, skip-introspection) with builder and validating constructor; `CostModel.schema()` added so the calculator can resolve field definitions. `SizeSource`, `EstimatedSizes`, `ActualSizes` and `ArgumentCost` are **package-private** for now (§5.2 lists them; they become public only if a later phase needs them). `NormalizedOperations` also has a `(schema, Document, operationName, Map rawVariables, config)` overload that coerces raw variables (used by tests; intended for the Phase 7 report generator) | Smallest public API until Phase 3/8 need more |
| D-35 | Actual-cost interpretations of §6.8: a non-list field of any type counts `n = 1` when non-null and 0 when null (scalars included, so a null `stock @cost(3)` costs 0); a **null element** of a non-null-shaped list is still charged its weight `w` (the resolver produced a slot) but no children; a null inner list counts 0; a key missing from the data counts 0; for IBM, `wf` is the max over possible types even for actual cost. `actual(…)` with non-map data returns the base cost only | §6.8 does not cover these; every choice keeps `actual ≤ estimated` (property test) |
| D-36 | `CostBreakdown` entries are per coordinate: `count` = summed multiplicity, `cost` = inclusive cost of the field (its subtree), counted on the **winning** concrete-type branch only. Federation list arguments: the list weight is charged once **per nesting level** and each item at that same weight (§6.6); a single value supplied for a list-typed argument counts as a one-item list. Input objects supplied in an argument cost their weight (default 1) even when they only carry a slicing value, e.g. `paged(window: {page: {first: 6}})` = 6 + 2 | Spec gaps made explicit; each has a unit test |
| D-37 | The calculator does not special-case subscriptions (base cost 0 by default); "no actual cost / no refund for subscriptions" (§6.8) is applied by the instrumentation in Phase 3. Conformance cases 10 and 18 also carry their estimates (11 and 162, from cases 9 and 15) so each actual-cost case checks both values. JaCoCo `check` on `qlyro-core`: BUNDLE line ratio ≥ 0.85 (97.7 % at the end of Phase 2) | §4 coverage rule |
| D-38 | Phase 3 APIs verified on **25.0 and 26.0** (`javap` plus a runtime probe, identical output): `ExecutionContext.getGraphQLSchema/getOperationDefinition/getFragmentsByName/getCoercedVariables/getGraphQLContext`; `InstrumentationExecuteOperationParameters.getExecutionContext()`; `InstrumentationExecutionParameters.getGraphQLContext()` returns the **same** `GraphQLContext` object as the execution context; `createStateAsync` is called and its state is passed to both hooks. **`getNormalizedQueryTree()` is not reused:** graphql-java builds it with `Options.defaultOptions()` (max fields 100 000, depth unlimited), so QLYRO's limits would not apply; QLYRO builds its own ENO through `NormalizedOperations`. **Abort path:** when `beginExecuteOperation` throws `AbortExecutionException(Collection<GraphQLError>)`, no resolver runs and `instrumentExecutionResult` **is still called**, with `data` null and exactly those errors (type and extensions kept), and extensions can still be added (probe, plus the test `rejectedOperationStillProducesAReport`). `ExecutionResult.transform`, `SimpleInstrumentationContext.noOp()` and `GraphqlErrorBuilder` are unchanged | §11 Phase 3; rule 3 |
| D-39 | Dependency added: `org.slf4j:slf4j-api` (compile, version from the Boot BOM: 2.0.20) in `qlyro-core`, for the listener-failure WARN (§4 "SLF4J API only"). graphql-java 25/26 no longer depend on SLF4J, so it does not come transitively. Without a logging backend SLF4J 2 falls back to a no-op logger after a one-time notice; nothing fails | Rule 5 |
| D-40 | SPI shapes: `CostBudget.snapshot(key)` returns `Optional<BudgetSnapshot>` (empty for `NoopBudget`, which is what "snapshot empty" means); `BudgetDecision(consumed, remaining, retryAfterSeconds)`, with the seconds computed by the budget; `BudgetSnapshot(capacity, remaining, restoreRate)` and `BudgetPolicy(capacity, restoreRate)` hold whole points. Listener methods take **event records** so fields can be added later without breaking listeners: `EstimatedEvent(operation, estimate)`, `RejectedEvent(operation, reason, wouldReject, details)` (`details` = the error's extensions), `ThrottledEvent(operation, requested, decision, wouldThrottle)`, `onCompleted(QlyroReport)`, all sharing `OperationInfo(type, name, clientKey)`. `onRejected` covers checks 1–3; budget failures go to `onThrottled` only. `QlyroConfig` gains `responseExtensions` (§8 `qlyro.response.extensions`) | Evolvable SPI (§5.4) |
| D-41 | Runtime interpretations of §7: **(a)** in measure mode every check runs and every failure is reported, and **budget accounting mirrors enforce**: an operation that enforce would reject at steps 1–3 (analysis limit, slicing violation, over the maximum) still runs and still gets `extensions.cost` and the would-reject event, but `tryConsume` is skipped and nothing is refunded. Only operations enforce would let through reach the budget step. When an analysis limit is hit there is also no estimate and no actual cost. *(Revised after Phase 3 review: originally such operations were charged.)* **(b)** With `NoopBudget` the budget step is skipped (charged 0); the `budget` block appears whenever the budget returns a snapshot. **(c)** Slicing: one error per violating field in a single `AbortExecutionException`, and one `onRejected` with the first error's details. **(d)** "Pure introspection" means every root field of the normalized operation starts with `__`. **(e)** A client key that is missing, blank or not a `String` becomes `anonymous`. **(f)** No data after consuming: the actual cost of null data is the base cost (D-35), so the usual `requested − ceil(actual)` already refunds everything except the base; the mutation base is kept the same way, with no special case. **(g)** Operations that fail parsing or validation never reach `beginExecuteOperation`: no report, no extensions, no events. **(h)** In `extensions.cost`, `estimated` is the requested points and `actual` is `ceil(actual)`. **(i)** Every QLYRO error carries `extensions.code`, and `classification` is the code. `QLYRO_ANALYSIS_LIMIT` adds `analysisLimit` (`max-fields` / `max-depth`) next to `limit` (the configured maximum) and `value` (nullable, D-32). The slicing message is `Field Query.search needs exactly one of the slicing arguments [first, last], got [first, last].` (§7.3 gives none). **(j)** A listener is isolated by catching `Exception` (not `Error`): WARN once per listener class, DEBUG afterwards | Spec gaps made explicit; each has a test in `QlyroInstrumentationTest` |
| D-42 | Spring Boot 4 verified on **4.0.10 and 4.2.0** (`javap`, jar listings): the GraphQL auto-configuration lives in artifact **`org.springframework.boot:spring-boot-graphql`**, package `org.springframework.boot.graphql.autoconfigure` (`GraphQlAutoConfiguration`, `GraphQlSourceBuilderCustomizer`), unchanged in 4.2.0. `GraphQlAutoConfiguration.graphQlSource(...)` takes `ObjectProvider<Instrumentation>` and passes `orderedStream()` to `SchemaResourceBuilder.instrumentation(List)`, so **every `Instrumentation` bean is registered** in `@Order`/`Ordered` order; QLYRO's bean has no order and does not depend on its position. **`schemaResources(...)` appends** (`Set.addAll` in `DefaultSchemaResourceGraphQlSourceBuilder`, spring-graphql 2.0.7 and 2.1.0), and Boot calls it with the application's files before the customizers run. `WebGraphQlResponse.getExecutionInput().getGraphQLContext()` gives the executed request's context (where `QlyroReport` is), and `getResponseHeaders()` is mutable. Boot 4 meter registries come from `org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration` / `export.simple.SimpleMetricsExportAutoConfiguration` (artifact `spring-boot-micrometer-metrics`) | §11 Phase 4; rule 3 |
| D-43 | **HTTP status of a rejected operation** (enforce, `QLYRO_COST_LIMIT_EXCEEDED`, no `data`), measured in `BookstoreIT` and with curl against the sample: **`Accept: application/json` → 200**; **`Accept: application/graphql-response+json` → 400**. Allowed operations are 200 under both. QLYRO sets no status (D-6); Spring for GraphQL chooses it. Documented in the README. The same `BookstoreIT` passes on Boot **4.0.10** (spring-graphql 2.0.7, graphql-java 25.0), **4.1.3** (spring-graphql 2.0.7, graphql-java 25.0) and **4.2.0** (spring-graphql 2.1.0, graphql-java 26.0); the CI `integration-tests` job runs all three | Closes the D-6 / §7.3 question |
| D-44 | Starter dependencies: `spring-boot-graphql` and `spring-graphql` **optional** (the application brings them; the auto-configuration backs off without `GraphQlSource`); `spring-web` **optional** (needed to compile against `HttpHeaders` in `WebGraphQlResponse`, which spring-graphql only has optionally; every web application has it); `micrometer-core` **optional**; `spring-boot-configuration-processor` optional **and** in `annotationProcessorPaths` (JDK 23+ no longer runs processors found on the class path); test: `spring-boot-starter-test`. Sample: `spring-boot-starter-actuator` (a `MeterRegistry` for the metrics IT; Phase 6 needs the actuator anyway) and `spring-boot-starter-test`. All versions come from the Boot BOM | Rule 5 |
| D-45 | Starter interpretations: **(a)** the metrics listener lives in a second auto-configuration, `QlyroMetricsAutoConfiguration`, ordered `afterName` the Boot meter-registry auto-configurations so `@ConditionalOnBean(MeterRegistry)` sees the registry; listener beans reach `QlyroInstrumentation` through `ObjectProvider<QlyroListener>`. **(b)** Metric tags: `outcome` = `allowed` / `would_reject` / `rejected`; `reason` = `analysis_limit` / `slicing_argument_required` / `cost_limit_exceeded` / `throttled`; `mode` = `measure` / `enforce`; `operation.name` (opt-in) is `anonymous` for unnamed operations. `qlyro.cost.delta` = max(0, requested − ceil(actual)); operations without an estimate record nothing. **(c)** `X-Qlyro-Cost` is set whenever the operation was estimated, **including rejected ones** (e.g. 1602 for the over-max query), and is absent when it was never priced. **(d)** Lint runs once in `afterSingletonsInstantiated` on `GraphQlSource.schema()`: INFO and WARN findings are logged; ERRORs throw `IllegalStateException` listing every error (or are logged at ERROR with `fail-on-error=false`). An unknown `qlyro.weights` key is a lint ERROR, so it fails startup. **(e)** Weight keys keep their exact case only in bracket form (`qlyro.weights.[Query.search]`, or `qlyro.weights[Query.search]`). **(f)** The sample's executable jar has the classifier `exec`, so failsafe tests the plain jar. Its ITs use the JDK `HttpClient` (no extra test client) to control `Accept` and read the raw status | Spec gaps made explicit; each has a test |
| D-46 | Spring for GraphQL verified on **2.0.7 and 2.1.0** (`javap`, identical signatures): `ExecutionGraphQlRequest.configureExecutionInput(BiFunction<ExecutionInput, ExecutionInput.Builder, ExecutionInput>)`, applied when `toExecutionInput()` runs; the interceptor puts the key into `input.getGraphQLContext()` (the same context the instrumentation reads, test `putsTheResolvedClientKeyIntoTheGraphQlContext`). Remote address: `WebGraphQlRequest.getRemoteAddress()` returns a nullable `InetSocketAddress`; it is populated over HTTP on both MVC and WebFlux. Spring Security 7.0.9: `ReactiveSecurityContextHolder.getContext()` (WebFlux) and `SecurityContextHolder.getContext()` (MVC). On MVC the interceptor runs on the request thread, so the thread-bound context is read eagerly in `resolve()`. Both paths verified on real servers (`PrincipalClientKeyWebTest`, HTTP Basic). Spring Data Redis 4.0.9: `LettuceConnectionFactory.getRequiredNativeClient()` returns the `AbstractRedisClient` once the factory has started. Boot 4 module `spring-boot-data-redis`, auto-configuration `org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration` (4.0.10 and 4.2.0). `@ConditionalOnProperty` is repeatable in Boot 4 | §11 Phase 5; rule 3 |
| D-47 | Bucket4j **8.23.0** verified (`javap` plus runtime probe): `Bandwidth.builder().capacity(C).refillGreedy(R, Duration.ofSeconds(1))`; `tryConsumeAndReturnRemaining(n)` → `ConsumptionProbe.isConsumed/getRemainingTokens/getNanosToWaitForRefill` (1000/50: charge 162 → 838; with 100 left, 162 needs 1.24 s → `Retry-After: 2`); **`addTokens` is capped at capacity** (958 + 5000 → 1000); `tryConsume(0)` and `addTokens` with a non-positive count throw (`IllegalArgumentException`), so QLYRO passes 0 points without consuming and refunds only ≥ 1; a request larger than the capacity reports `Long.MAX_VALUE` ns. Test clock: `LocalBucketBuilder.withCustomTimePrecision(TimeMeter)`. Redis: `Bucket4jLettuce.casBasedBuilder(StatefulRedisConnection<K, byte[]>)` (also `RedisClient`, `RedisClusterClient`, cluster connection) → `.expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration))` → `build()`, then `ProxyManager.withMapper(...)` for String keys. `casBasedBuilder(RedisClient)` **connects eagerly and never closes the connection**, so QLYRO opens its own `ByteArrayCodec` connection on first use and closes it on shutdown. bucket4j-lettuce is compiled against Lettuce 6.1.8; the methods it calls (`eval(String, ScriptOutputType, K[], V...)`, `get`, `del`, `connect(RedisCodec)`, `async()`) have identical signatures in Lettuce **6.8.2 (Boot 4.0) and 7.8.0 (Boot 4.2)** | §11 Phase 5; rule 3 |
| D-48 | **RateLimit headers**, per draft-ietf-httpapi-ratelimit-headers-12 (20 Nov 2026): both fields are structured-field Lists whose member is a policy identifier (Token or String) with parameters. `RateLimit-Policy` takes `q` (quota, required), `w` (window in seconds, non-zero), `qu` (quota unit, default `"requests"`, registry values only) and `pk`. `RateLimit` takes `a` (available, required), `w`, `c` (cost of this request) and `pk`. QLYRO sends one policy named `"qlyro"`: `RateLimit-Policy: "qlyro";q=<capacity>;w=<ceil(capacity / restoreRate)>` and `RateLimit: "qlyro";a=<remaining>;w=<ceil((capacity − remaining) / restoreRate)>[;c=<charged − refunded>]`. `w` is omitted when the restore rate is 0; `c` only when something was charged. Worked example: `"qlyro";q=1000;w=20` and `"qlyro";a=958;w=1;c=42`. **No `qu`**: the registry has only requests / content-bytes / concurrent-requests, and an unregistered `"points"` is not sanctioned; the README states the unit is cost points. No `pk` (it would expose the client key). `Retry-After: <seconds>` is sent only when enforce mode **rejected** the operation with `QLYRO_THROTTLED`, not for a measure-mode would-throttle that was served. The RateLimit headers appear whenever the budget returns a snapshot (also on rejected operations) | §7.5, §11 Phase 5 |
| D-49 | Budget interpretations: **(a)** The snapshot (budget block, headers) of a client without a local bucket reports it full and **creates no bucket**. A refund for a bucket evicted meanwhile is dropped (a new one starts full). The Redis snapshot reads the bucket (creating it full if absent; the key expires). **(b)** A policy applies when a bucket is created; existing buckets keep theirs until dropped (local idle timeout or eviction, Redis expiry). The Redis snapshot reports the current policy's capacity and rate. **(c)** Idle buckets are dropped with Caffeine `expireAfterAccess(idle-timeout)`, so an idle timeout shorter than `capacity / restore-rate` can hand a client a full bucket early (documented). **(d)** Redis expiry is `basedOnTimeForRefillingBucketUpToMax(Duration.ZERO)`: the key expires exactly when the bucket would be full again, which is equivalent to a full bucket. **(e)** **Redis outages: circuit breaker plus failure policy** *(revised before 0.2.0: originally fail open with a connect attempt on every request)*. Every Redis wait is bounded by `qlyro.budget.redis.timeout` (default 1 s): the connect runs on a background thread and the caller waits at most `timeout` (a pending attempt is reused, never duplicated), and each bucket operation uses Bucket4j `requestTimeout` (`RedisFuture.get(timeout)`; without it Bucket4j waits with no limit). The connection is started in the background when the budget is created, so the slow first Lettuce connect is usually finished before traffic, and the application starts while Redis is down. Any exception opens the breaker for `qlyro.budget.redis.retry-after-failure` (default 30 s). While it is open, Redis is **not called**: `tryConsume` follows `qlyro.budget.redis.on-failure`. `open` (default) returns `BudgetDecision.uncharged(0)`, so the operation is served uncharged and is never refunded. `closed` returns `rejected(0, ceil(time left in the window), at least 1)`, so `QLYRO_THROTTLED` with that `Retry-After` (a would-throttle in measure mode). Refunds are dropped and the snapshot is empty (no budget block, no RateLimit headers). After the window, the first call (any of consume, refund or snapshot) takes the single probe slot (`AtomicBoolean`); concurrent calls follow the policy. Probe success closes the breaker; probe failure reopens it for a full window. Only a probe closes the breaker; a call that started before it opened does not. Logging: one WARN when the breaker goes closed → open, DEBUG for further failures, one INFO when it closes. Gauge `qlyro.budget.redis.available` (1 closed, 0 open) is registered when Micrometer and a `MeterRegistry` are present. Worst case for one probe: about `timeout` for the connect wait plus `timeout` per bucket operation (Bucket4j bounds the whole compare-and-swap call). **Refunds only follow a real charge** (applies to every `CostBudget`): `BudgetDecision` carries `charged` (whether points were actually taken; `consumed(..)` and the 3-argument constructor set it, `uncharged(..)` does not), and the instrumentation records it in `QlyroState.pointsTaken`. `refund()` is called only when points were taken, so an operation served uncharged is not refunded even when Redis is back before it finishes (test `anOperationServedUnchargedIsNotRefundedWhenRedisComesBackBeforeItFinishes`). Operations skipped in measure mode, would-throttled, zero-point or under `NoopBudget` (which now answers `uncharged`) are never refunded either, and report `charged = 0` *(revised before 0.2.0: removes the earlier refund-after-close edge case)* **(f)** `store=redis` without `bucket4j_jdk17-lettuce` and Lettuce, or without a connection (a unique Lettuce `RedisClient`/`RedisClusterClient` bean, else Spring Data Redis's `LettuceConnectionFactory`), **fails startup** instead of falling back to local buckets. The class check uses the context class loader. **(g)** The §7.6 capacity check runs only for QLYRO's own budgets (an application `CostBudget` bean is not checked) and uses the `QlyroConfig` bean's maximum. **(h)** Client keys: `header:<name>` takes the trimmed first value; `remote-address` takes `InetAddress.getHostAddress()`, or the host string when unresolved, with no `X-Forwarded-For`; `principal` requires `isAuthenticated()` and excludes `AnonymousAuthenticationToken`. A blank key counts as none and becomes `qlyro.budget.anonymous-key`. Without a resolver bean (budgets off) no key is set and core uses `anonymous`. `principal` without Spring Security, or an unknown value, fails startup with a message. **(i)** A request larger than a client's capacity (only possible with a per-client policy smaller than the maximum cost) reports `retryAfterSeconds` ≈ 9.2 × 10⁹ (Bucket4j's `Long.MAX_VALUE` ns), meaning "never". **(j)** `QlyroReport` gains `retryAfterSeconds` (0 unless throttled, also set for would-throttle) and `throttled()`. **(k)** Bucket4j core and Caffeine are compile dependencies of the starter, so `qlyro.budget.enabled=true` works without extra dependencies; Redis needs the user to add `bucket4j_jdk17-lettuce` | Spec gaps made explicit; each has a test |
| D-50 | Dependencies added to the starter (versions from the Boot BOM unless noted): `com.bucket4j:bucket4j_jdk17-core` 8.23.0 and `com.github.ben-manes.caffeine:caffeine` (compile, D-49k). **Optional:** `bucket4j_jdk17-lettuce` 8.23.0, `io.lettuce:lettuce-core`, `spring-data-redis` (the `LettuceConnectionFactory` path), `spring-security-core` (`principal`). **Test:** `spring-boot-starter-webmvc`, `spring-boot-starter-webflux`, `spring-boot-starter-security` (real-server principal tests), `spring-boot-starter-data-redis` and `org.testcontainers:testcontainers` 2.0.5 (`RedisBudgetIT`, `RedisOutageIT`, image `redis:7.4-alpine`, `-Pit` only; `RedisOutageIT` also uses Testcontainers' docker-java API to stop and start the container on a fixed host port). Side effect: with spring-data-commons on the test class path Boot adds a `cursorStrategyCustomizer`, so the "backs off when disabled" test checks QLYRO's own customizer bean instead of the customizer type. The revision was bumped to `0.2.0-SNAPSHOT` at the start of Phase 5 (§13 step 6 had not been applied after 0.1.0) | Rule 5 |
| D-51 | The revision was bumped to **`0.3.0-SNAPSHOT`** at the start of Phase 6: `v0.2.0` was tagged with the tree still on `0.2.0-SNAPSHOT` (§13 step 6 not yet applied), as after 0.1.0 (D-50) | §13 step 6 |
| D-52 | Spring Boot Actuator verified on **4.0.10 and 4.2.0** (`javap`, jar listings, identical): `org.springframework.boot.actuate.endpoint.annotation.Endpoint` / `ReadOperation` (`produces()`, `producesFrom()`) / `Selector` and `org.springframework.boot.actuate.endpoint.web.WebEndpointResponse` (constructors `(T, MimeType)`, `(int)`, `getContentType()`) in artifact `spring-boot-actuator`; `org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint` in `spring-boot-actuator-autoconfigure`. One selector operation `@ReadOperation(produces = {"application/json", "text/plain"})` returning `WebEndpointResponse(body, MimeType)` serves `/actuator/qlyro/advisor` as `application/json` and `/actuator/qlyro/sdl` as `text/plain`, under `Accept: */*` and under the specific type (`QlyroEndpointWebTest`, real MVC server); an unknown selector gives 404. Not in `management.endpoints.web.exposure.include` → `@ConditionalOnAvailableEndpoint` does not create the bean and `/actuator/qlyro` is 404 | §9 Phase 6; rule 3 |
| D-53 | Dependencies added to the starter: `spring-boot-actuator` and `spring-boot-actuator-autoconfigure` **optional** (the endpoint; the application brings Actuator), `spring-boot-starter-actuator` (test). Versions from the Boot BOM. The endpoint auto-configuration is guarded by `@ConditionalOnClass(name = …)` on the class and `@ConditionalOnAvailableEndpoint` on the bean method, so an application without Actuator starts normally (`FilteredClassLoader` test) | Rule 5 |
| D-54 | Advisor interpretations of §9 Phase 6: **(a)** Observations are made by the instrumentation's actual-cost walk through `calc.ListSizeObserver` (implemented by `advisor.ListSizeRecorder`; the interface avoids a calc ↔ advisor package cycle), not through `QlyroListener`. With no recorder (advisor disabled) the walk creates no probe and no breakdown is computed. **(b)** What is observed mirrors §6.4: a list field reports its own length per parent instance (nested lists: outer length only); a field with `sizedFields` reports each sized child's length under **its own** coordinate (where the directive is) and those children are skipped; an alias is its own list. The observation is *sliced* when the coerced arguments (literal, variable or schema default) give a slicing value, resolved exactly like the estimate (`requested = ceil(clamped max(P))`), otherwise *assumed*. Null or missing lists are not observed. An inherited interface `@listSize` is observed under the concrete object coordinate (an object field's own `@listSize` wins, §6.4). **(c)** Recorded: executed, non-subscription operations whose `data` is a map, including measure-mode would-rejects and would-throttles (they ran and returned real data); enforce rejections never execute, so record nothing; partial data records what is present. **(d)** `Log2Histogram`: 18 buckets (0, 1, 2–3, …, 32768–65535, ≥ 65536); a percentile is the upper bound of the first bucket whose cumulative count reaches `ceil(q × n)`; the open last bucket reports `max(65536, max)`; negatives count as 0. **(e)** `suggested = niceRound(p95 × headroom)` once `samples ≥ min-samples`; `niceRound` rounds **up** to 1, 2, 5, then 10, 20, 25, 50 × 10^k, never below 1 (a suggestion of 0 would make items free). `current` = `assumedSize`, else `default-list-size`. `OVER_ESTIMATING` iff `suggested < current / 2` (strict), `UNDER_ESTIMATING` iff `p95 > current`. Slicing fields get source `SLICING_ARGUMENTS` and only the ratio; with `requireOneSlicingArgument: true` they **never** get an `assumedSize` suggestion (that combination is a lint ERROR, §9 Phase 1); with it false, fall-back observations may. Coordinates no longer in the live schema are skipped. `min-samples ≥ 1` and a finite `headroom ≥ 1` are validated at startup. **(f)** `/sdl` lists only suggestions that change the size: a comment with the evidence, then `name(args with literal defaults): Type @listSize(assumedSize: N, …)` keeping `slicingArguments`, `sizedFields` and `requireOneSlicingArgument: false`. **(g)** "Estimate-vs-actual delta": per coordinate, the inclusive `CostBreakdown` cost of the estimate and of the actual cost, summed over recorded operations; the summary lists the top 20 by `|estimated − actual|` (ties by coordinate), rounded to 3 decimals. **(h)** The summary's lint findings are those of the startup lint (`QlyroSchemaLintRunner.findings()`). With the advisor disabled the endpoint still serves the configuration and lint, and reports `"enabled": false`. **(i)** `qlyro.advisor.log-interval`: a `SmartLifecycle` with one daemon thread logs one INFO line per interval (first after one interval); needs the advisor enabled and a positive interval. **(j)** `ListSizeRecorder` keys are schema coordinates (bounded by the schema), with a safety cap of 10 000 per map; new keys beyond it are ignored. **(k)** The `qlyroInstrumentation` bean method now takes `ObjectProvider<ListSizeRecorder>` (bean-method signature change, as in 0.2.0) | Spec gaps made explicit; each has a test |
| D-55 | **Overhead, measured** (one-off harness outside the build, `ThreadMXBean.getCurrentThreadAllocatedBytes`, `Home` through plain graphql-java 25.0 with in-memory data, min of 5 × 20 000 requests after 30 000 warm-up, JDK 24): published **0.2.0** core 220 384 / 221 119 / 222 831 bytes per request; **0.3.0 advisor disabled** 220 647 / 221 359 / 221 343 / 217 823 — no measurable difference (within 0.2.0's own run-to-run spread). **Advisor enabled**: 248 751 at first (+13 %, a `Tally` map per response element for the breakdown), then **232 911 (≈ +7 %)** after the breakdown adds straight into the parent tally for single-type, multiplicity-1 instances (identical breakdowns, all calculator tests unchanged). Disabled-path structure is also tested: no recorder → `estimate().breakdown()` and `actual().breakdown()` are `null` | §9 Phase 6 overhead check |
| D-56 | **The advisor is opt-in**: `qlyro.advisor.enabled` defaults to **`false`** *(revised before 0.3.0: §8 and §9 Phase 6 originally had `true`)*. Recording costs about **+7 % allocation per request** (D-55) and only pays off during calibration, so it should not be on in every production service by default; with the default, 0.3.0's request path is the same as 0.2.0's (no recorder, no breakdowns). Teams turn it on while calibrating, read `/actuator/qlyro/sdl`, apply the suggestions, and turn it off again. The `ListSizeRecorder`, `QlyroAdvisor` and `QlyroAdvisorLogSummary` beans need `qlyro.advisor.enabled=true` (`havingValue = "true"`); the `qlyro` endpoint itself still works without them (configuration, lint, `"enabled": false`). The bookstore sample enables the advisor in its `application.yml` for the demo and `AdvisorIT` | Owner decision |
| D-NN | *(Claude Code appends verified facts and new decisions here)* | |

---

## 11. Verify before coding

| Phase | Check |
|---|---|
| 0 | Latest patch versions: Spring Boot 4.0.x, Bucket4j 8.x (`bucket4j_jdk17-core`/`-lettuce`), central-publishing-maven-plugin, spotless, jqwik |
| 0 | The explicit graphql-java `dependencyManagement` entry overrides the Boot BOM in the matrix build |
| 2 | `ExecutableNormalizedField` API in 25.0 **and** 26.0: result key (alias), object type names, children, field definitions, resolved/normalized arguments, and how to tell an explicitly supplied argument from a defaulted one |
| 3 | `ExecutionContext` accessors in 25/26: schema, operation definition, fragments by name, coerced variables, `GraphQLContext`. Whether `ExecutionContext.getNormalizedQueryTree()` (memoized ENO) can be reused — if so, our max-fields/max-depth limits must still apply |
| 3 | `instrumentExecutionResult` is still invoked after `beginExecuteOperation` throws `AbortExecutionException` |
| 3 | `InstrumentationExecutionParameters` exposes the `GraphQLContext` |
| 4 | Boot 4 (modularised) packages of `GraphQlAutoConfiguration` and `GraphQlSourceBuilderCustomizer`; that `Instrumentation` beans are auto-registered into `GraphQlSource`; that `schemaResources(...)` appends rather than replaces |
| 4 | HTTP status for an aborted operation under `application/json` vs `application/graphql-response+json` (record as a decision) |
| 5 | `WebGraphQlRequest.configureExecutionInput(...)` and a remote-address accessor |
| 5 | Bucket4j: Lettuce proxy-manager builder + expiry strategy, `addTokens` refund semantics, `tryConsumeAndReturnRemaining` / `getNanosToWaitForRefill`, a controllable time source for tests |
| 5 | Exact `RateLimit` / `RateLimit-Policy` field syntax in draft-ietf-httpapi-ratelimit-headers-12 |
| 7 | Apollo persisted-query manifest format and Relay persisted-queries format |
| 7 | How to exclude `qlyro-samples`/`qlyro-benchmarks` from Central publishing |

---

## 12. Out of scope / known limitations (v0.x)

- Spring Boot 3.x / Spring for GraphQL 1.x
- Per-event subscription cost (subscriptions are charged once, on subscribe)
- `@defer` / `@stream`-aware costing
- Federation query planning and per-subgraph budgets (that's a router's job)
- Code-first annotations (`@Cost` on Java methods)
- Trusted/persisted-document enforcement (post-1.0 idea: pre-computed cost per document id)
- Advisor data persistence / cluster-wide aggregation (in-memory, per instance)
- HTTP 429 status (D-6)

---

## 13. Release checklist (Maven Central)

1. All acceptance criteria for the release's phases met; §2 ticked.
2. `CHANGELOG.md` entry; README version references updated.
3. `./mvnw -Drevision=X.Y.Z -Prelease clean deploy` (GPG signing, Central Portal). Confirm
   unpublished modules were not uploaded.
4. Confirm on central.sonatype.com, then consume
   `io.github.tejes49:qlyro-spring-boot-starter:X.Y.Z` from a fresh Spring Boot 4 project and run
   the `Home` query (expect estimated 162 / actual 42 against the sample data).
5. Tag `vX.Y.Z` and write GitHub release notes — **only when asked**.
6. Bump `revision` to the next `-SNAPSHOT`.

---

## 14. References

- IBM GraphQL Cost Directive spec — https://ibm.github.io/graphql-specs/cost-spec.html
- Apollo Router demand control — https://www.apollographql.com/docs/graphos/routing/security/demand-control
- Hot Chocolate cost analysis — https://chillicream.com/docs/hotchocolate/v15/security/cost-analysis
- Shopify GraphQL Admin API rate limits — https://shopify.dev/docs/apps/build/apis/graphql-admin/rate-limits
- graphql-java 26.0 javadoc — https://javadoc.io/doc/com.graphql-java/graphql-java/26.0
- Spring for GraphQL reference — https://docs.spring.io/spring-graphql/reference/
- Bucket4j — https://github.com/bucket4j/bucket4j
- IETF RateLimit header fields draft — https://datatracker.ietf.org/doc/draft-ietf-httpapi-ratelimit-headers/
- GraphQL Golden Path: query complexity limits — https://goldenpath.graphql.org/solutions/query-complexity-limits/
