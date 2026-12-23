# QLYRO

[![CI](https://github.com/tejes49/qlyro/actions/workflows/ci.yml/badge.svg)](https://github.com/tejes49/qlyro/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

**Shopify-style query cost limits and points-based rate limiting for any graphql-java / Spring
GraphQL API, in one dependency.**

QLYRO prices every GraphQL operation **before any resolver runs**, rejects it if it is too
expensive, and (optionally) charges it to a **per-client points budget**. After execution it
measures the **actual** cost from the response and refunds the difference. Field weights and list
sizes come from the standard `@cost` / `@listSize` schema directives (IBM Cost Directive spec,
Apollo Federation 2.9 dialect).

## Requirements

- Java 17 or later
- Spring Boot 4.x (Spring for GraphQL 2.x) for the starter; tested with Spring Boot 4.0, 4.1 and
  4.2. Spring Boot 3.x is not supported.
- graphql-java 25 or 26

## Install

Maven:

```xml
<dependency>
  <groupId>io.github.tejes49</groupId>
  <artifactId>qlyro-spring-boot-starter</artifactId>
  <version>0.3.0</version>
</dependency>
```

Gradle:

```kotlin
implementation("io.github.tejes49:qlyro-spring-boot-starter:0.3.0")
```

Your application keeps its own `spring-boot-starter-graphql`; QLYRO uses whatever Spring for
GraphQL and graphql-java versions it brings.

## Quick start

1. Add the dependency. QLYRO starts in **measure** mode: it never rejects anything; it only reports.
2. Describe your lists in the schema (QLYRO adds the directive definitions for you):

   ```graphql
   type Query {
     products(first: Int = 20, after: String): ProductConnection!
       @listSize(slicingArguments: ["first"], sizedFields: ["edges"])
   }
   type Product {
     name: String!
     stock: Int! @cost(weight: 3)       # calls the inventory service
     reviews(first: Int!): [Review!]! @listSize(slicingArguments: ["first"])
   }
   ```

3. Send a query. Every response now says what it cost:

   ```http
   HTTP/1.1 200
   X-Qlyro-Cost: 162
   ```

   ```json
   {
     "data": { "...": "..." },
     "extensions": {
       "cost": { "model": "federation", "mode": "measure", "estimated": 162, "actual": 42, "max": 1000 }
     }
   }
   ```

4. When the numbers look right, turn on enforcement:

   ```yaml
   qlyro:
     mode: enforce
     max-operation-cost: 1000
   ```

At startup QLYRO lints the schema: it logs a summary and warnings, and fails startup on errors
such as a `slicingArguments` entry that names no argument.

## The directives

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

- **`@cost(weight:)`**: points for a field, a type, an argument or an input field. Objects cost 1
  by default; scalars and enums cost 0.
- **`@listSize`**: how many items a list returns.
  - `slicingArguments`: the arguments that set the size, e.g. `first`. Dot paths such as
    `"page.first"` reach into input objects.
  - `assumedSize`: a fixed guess, used when no slicing argument applies.
  - `sizedFields`: on a connection, the child lists the size applies to, e.g. `edges`.
  - `requireOneSlicingArgument`: when true, a query must give exactly one slicing argument.

The starter registers the Federation dialect above. `qlyro.schema.directive-dialect=ibm` registers
the IBM dialect instead, `@cost(weight: String!)`. Either way, QLYRO reads `Int`, `Float` and
numeric `String` weights. If your schema already declares the directives (for example through a
federation `@link` import), set `qlyro.schema.register-directives=false`.

## How cost is computed

QLYRO walks the operation after fragments are merged, `@skip`/`@include` are applied and
variables are coerced. Aliases count as separate fields.

- **Weight** of a field: a `qlyro.weights` override, else `@cost` on the field, else `@cost` on
  its type, else 1 for objects and 0 for scalars and enums. `__typename` and introspection fields
  are free.
- **Size** of a list: the value of its slicing argument (or the argument's default), else
  `assumedSize`, else `qlyro.default-list-size` (50).
- **Federation model** (default): `cost(field) = arguments + size × (weight + children)`, so every
  returned object is charged.
- **IBM model** (`qlyro.cost-model=ibm`): `cost(field) = weight + arguments + size × children`, so
  the list resolver is charged once and only what is under it scales.
- **Operation**: base cost (query 0, mutation 10, subscription 0) plus the cost of its root fields.

Worked example, the `Home` query of the sample bookstore:

```graphql
query Home {
  products(first: 10) {
    edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
    pageInfo { hasNextPage }
  }
}
```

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

With 4 products in the store and 2, 0, 5 and 1 reviews, the **actual** cost measured from the
response is `4 × 6 + 8 × 2 + 1 + 1 = 42`. With `products(first: 100)` the estimate is 1602, over
the default maximum of 1000.

### Compared with graphql-java's default complexity

graphql-java's `MaxQueryComplexityInstrumentation` counts each field once: it scores `Home` at
**13** whether the client asks for 10 products or 10 000. QLYRO scores it at **162**, and at
**1602** for `first: 100`, because the cost follows the amount of data the query can return.

## Rolling out: measure, then enforce

1. **Measure** (the default). Deploy with no configuration. Nothing is rejected. Watch the
   `qlyro.cost.estimated` and `qlyro.cost.actual` metrics and the `qlyro.rejections` counter tagged
   `mode=measure`, which counts operations that *would* have been rejected.
2. **Tune the schema.** Add `@listSize` where the startup lint warns about unsized lists, and
   `@cost` on fields that call slow services. Override weights without touching the schema with
   `qlyro.weights`.
3. **Pick the maximum.** Set `qlyro.max-operation-cost` above the costs of your legitimate
   operations, using the `qlyro.cost.estimated` maximum as a guide.
4. **Enforce.** Set `qlyro.mode=enforce`. Operations over the maximum now fail with
   `QLYRO_COST_LIMIT_EXCEEDED` before any resolver runs.

## Configuration

| Property | Default | Description |
|---|---|---|
| `qlyro.enabled` | `true` | Turns QLYRO off entirely when `false` |
| `qlyro.mode` | `measure` | `measure` only reports; `enforce` rejects |
| `qlyro.cost-model` | `federation` | `federation` or `ibm` |
| `qlyro.max-operation-cost` | `1000` | Highest estimated cost an operation may have |
| `qlyro.default-list-size` | `50` | List size when neither a slicing argument nor `assumedSize` gives one |
| `qlyro.base-cost.query` / `.mutation` / `.subscription` | `0` / `10` / `0` | Points added to every operation of that type |
| `qlyro.weights.[Type.field]`, `qlyro.weights.[Type]` | | Weight overrides; they win over `@cost` |
| `qlyro.analysis.max-fields` | `10000` | Most fields an operation may have |
| `qlyro.analysis.max-depth` | `30` | Deepest nesting an operation may have |
| `qlyro.analysis.max-list-size` | `100000` | Cap on every list size used in estimates |
| `qlyro.skip-introspection` | `true` | Introspection-only operations skip the budget |
| `qlyro.schema.register-directives` | `true` | Adds the `@cost` / `@listSize` definitions to the schema |
| `qlyro.schema.directive-dialect` | `federation` | `federation` (`weight: Int!`) or `ibm` (`weight: String!`) |
| `qlyro.lint.fail-on-error` | `true` | Lint errors fail startup; `false` logs them instead |
| `qlyro.response.extensions` | `true` | Adds `extensions.cost` to responses |
| `qlyro.response.headers` | `true` | Adds the `X-Qlyro-Cost` header (and the rate-limit headers, with budgets) |
| `qlyro.metrics.enabled` | `true` | Records Micrometer metrics when a `MeterRegistry` exists |
| `qlyro.metrics.operation-name-tag` | `false` | Tags metrics with the operation name (watch the cardinality) |
| `qlyro.budget.enabled` | `false` | Charges every operation to a per-client points budget (see [Rate limiting](#rate-limiting)) |
| `qlyro.budget.capacity` | `1000` | Most points a client's bucket holds; must be at least `max-operation-cost` |
| `qlyro.budget.restore-rate` | `50` | Points restored per second |
| `qlyro.budget.client-key` | `header:X-Api-Key` | `header:<name>`, `principal` or `remote-address` |
| `qlyro.budget.anonymous-key` | `anonymous` | Bucket shared by requests without a client key |
| `qlyro.budget.store` | `local` | `local` (this JVM) or `redis` (shared by all instances) |
| `qlyro.budget.local.max-clients` | `100000` | Most buckets kept in memory (least recently used evicted) |
| `qlyro.budget.local.idle-timeout` | `1h` | A bucket unused this long is dropped (it comes back full) |
| `qlyro.budget.redis.key-prefix` | `qlyro:bucket:` | Prefix of the Redis keys |
| `qlyro.budget.redis.timeout` | `1s` | Longest wait for Redis per step (connecting, one bucket operation) |
| `qlyro.budget.redis.retry-after-failure` | `30s` | After a Redis failure, how long Redis is left alone before one request tries it again |
| `qlyro.budget.redis.on-failure` | `open` | While Redis is unavailable: `open` serves operations uncharged, `closed` rejects them with `QLYRO_THROTTLED` |
| `qlyro.advisor.enabled` | `false` | Record observed list sizes and suggest `@listSize` values ([Calibrating your schema](#calibrating-your-schema)); turn on while calibrating |
| `qlyro.advisor.min-samples` | `200` | Observed lists per field before a size is suggested |
| `qlyro.advisor.headroom` | `1.25` | Factor applied to the 95th percentile before rounding up |
| `qlyro.advisor.log-interval` | unset | Log a one-line summary of the suggestions at INFO this often (e.g. `1h`); unset logs nothing |

Weight keys contain dots, so wrap them in brackets. In YAML, quote them:

```yaml
qlyro:
  weights:
    "[Query.search]": 25     # one field
    "[Product]": 2           # every field returning Product
```

## Errors

A rejected operation returns no `data` and one error with `extensions.code`. No resolver runs.

| Code | When | `extensions` |
|---|---|---|
| `QLYRO_COST_LIMIT_EXCEEDED` | The estimate is over `max-operation-cost` | `estimatedCost`, `maxCost` |
| `QLYRO_SLICING_ARGUMENT_REQUIRED` | A field with `requireOneSlicingArgument` did not get exactly one slicing argument | `coordinate`, `slicingArguments`, `provided` |
| `QLYRO_ANALYSIS_LIMIT` | The operation has too many fields or is too deep | `limit`, `value`, `analysisLimit` |
| `QLYRO_THROTTLED` | The client's budget cannot pay the estimate (budgets enabled) | `requestedCost`, `remaining`, `retryAfterSeconds` |

```json
{
  "errors": [{
    "message": "Operation cost 1602 exceeds the maximum of 1000.",
    "extensions": { "code": "QLYRO_COST_LIMIT_EXCEEDED", "estimatedCost": 1602, "maxCost": 1000,
                    "classification": "QLYRO_COST_LIMIT_EXCEEDED" }
  }],
  "extensions": { "cost": { "model": "federation", "mode": "enforce", "estimated": 1602, "max": 1000 } }
}
```

**HTTP status of a rejected operation.** QLYRO does not set it; Spring for GraphQL does, from the
`Accept` header (verified on Spring Boot 4.0, 4.1 and 4.2):

| `Accept` | Status |
|---|---|
| `application/json` | **200** |
| `application/graphql-response+json` | **400** (no `data` in the response) |

## Rate limiting

Since 0.2.0 each client can get a **points budget**, like Shopify's GraphQL API: a token bucket of
`capacity` points that refills at `restore-rate` points per second. Every operation is charged its
estimated cost before it runs, and the difference between estimate and actual cost is refunded
afterwards, so clients pay for what they really fetched.

```yaml
qlyro:
  mode: enforce
  max-operation-cost: 1000
  budget:
    enabled: true
    capacity: 1000          # must be >= max-operation-cost, or startup fails
    restore-rate: 50        # points per second
    client-key: header:X-Api-Key
```

With the bookstore `Home` query: the bucket starts at 1000, `Home` is charged 162 (838 left), its
actual cost is 42, so 120 is refunded: **958** left. A client with only 100 points left gets
`QLYRO_THROTTLED` and no resolver runs:

```json
{
  "errors": [{
    "message": "Cost budget exhausted: operation needs 162 points, 100 available. Retry in 2s.",
    "extensions": { "code": "QLYRO_THROTTLED", "requestedCost": 162, "remaining": 100,
                    "retryAfterSeconds": 2, "classification": "QLYRO_THROTTLED" }
  }],
  "extensions": { "cost": { "model": "federation", "mode": "enforce", "estimated": 162, "max": 1000,
                            "budget": { "capacity": 1000, "remaining": 100, "restoreRate": 50 } } }
}
```

Throttling is a GraphQL error, not HTTP 429: the status follows the same `Accept` rule as other
rejections (see [Errors](#errors)).

### Client keys

`qlyro.budget.client-key` chooses whose bucket a request is charged to:

| Value | Key |
|---|---|
| `header:<name>` (default `header:X-Api-Key`) | The header's value |
| `principal` | The authenticated user's name (Spring Security; Spring MVC and WebFlux) |
| `remote-address` | The client's IP address. `X-Forwarded-For` is **not** trusted; behind a proxy, let the server resolve the real address (`server.forward-headers-strategy`) |

Requests without a key share one bucket, `qlyro.budget.anonymous-key`. That is convenient but lets
anonymous clients starve each other; require a key at the edge if that matters. For anything else
(an API-key lookup, a tenant id), define a `ClientKeyResolver` bean. To give clients different
budgets (by plan, for example), define a `BudgetPolicyResolver` bean; a policy applies when a
client's bucket is created.

### Local or Redis

- **`local`** (default): buckets in this JVM, in a Caffeine cache bounded by
  `local.max-clients` and `local.idle-timeout`. With several instances behind a load balancer, each
  has its own buckets, so a client effectively gets `capacity × instances`.
- **`redis`**: one bucket per client shared by every instance (Bucket4j compare-and-swap on
  Lettuce). Add `com.bucket4j:bucket4j_jdk17-lettuce` and either `spring-boot-starter-data-redis`
  (QLYRO uses its Lettuce connection) or your own Lettuce `RedisClient` bean. Keys are
  `qlyro:bucket:<client key>` and expire once the bucket would be full again. Startup fails if the
  library or the connection is missing, rather than silently falling back to local buckets. The
  application does start while Redis is down: QLYRO connects in the background.

**When Redis goes down**, a circuit breaker keeps the outage from slowing every request:

- Every wait for Redis is bounded by `qlyro.budget.redis.timeout` (default 1 s), for connecting
  and for each bucket operation. A request that runs into the outage waits at most about that long
  (one connect wait plus the bucket operation), whatever Lettuce's own timeouts are.
- That failure opens the breaker for `qlyro.budget.redis.retry-after-failure` (default 30 s). Until
  then Redis is not touched at all and operations follow `qlyro.budget.redis.on-failure`:
  - `open` (default): served **uncharged**, without `RateLimit` headers or a `budget` block;
  - `closed`: rejected with `QLYRO_THROTTLED` and `Retry-After` set to the time left in the window.
- After the window, one request at a time tries Redis. If it works, charging resumes; if not, the
  breaker opens for another window. Other requests keep following the policy meanwhile.
- One WARN is logged when the breaker opens and one INFO when it closes. With Micrometer, the gauge
  `qlyro.budget.redis.available` is 1 while Redis is used and 0 while the breaker is open.

```xml
<dependency>
  <groupId>com.bucket4j</groupId>
  <artifactId>bucket4j_jdk17-lettuce</artifactId>
  <version>8.23.0</version>
</dependency>
```

### Headers

With budgets enabled, every priced response carries the IETF
[RateLimit header fields](https://datatracker.ietf.org/doc/draft-ietf-httpapi-ratelimit-headers/)
(draft 12), in points:

```http
X-Qlyro-Cost: 162
RateLimit-Policy: "qlyro";q=1000;w=20
RateLimit: "qlyro";a=958;w=1;c=42
```

- `RateLimit-Policy`: `q` is the capacity; `w` the seconds an empty bucket takes to refill.
- `RateLimit`: `a` is the points available now; `w` the seconds until the bucket is full again; `c`
  what this request finally cost (charged minus refunded), present only when it was charged.
- `Retry-After: <seconds>` when the operation was throttled.

The quota unit is QLYRO cost points. The draft has no registered unit for that, so no `qu`
parameter is sent.

### Measure mode

In measure mode budgets are tracked but never enforced. An operation the bucket can pay for is
charged and refunded as in enforce mode. One it cannot pay for still runs, is **not** charged, and is
counted as `qlyro.rejections{reason=throttled, mode=measure}`; it gets the `RateLimit` headers but
no `Retry-After`. Operations that enforce mode would reject for other reasons (too expensive,
slicing, analysis limits) are never charged. So you can switch budgets on in measure mode, watch how
often clients would be throttled, and then enforce.

## Calibrating your schema

An estimate is only as good as its sizes. Since 0.3.0 QLYRO watches real responses and tells you which
`@listSize(assumedSize: …)` values to use.

The advisor is **off by default**. Turn it on while you calibrate, then off again: while it is on,
each request does a little more work (a per-field cost breakdown and the list lengths, about **7 %
more allocation per request** for the worked example). Off, it does no work at all.

While it computes the actual cost of each executed operation, QLYRO records the length of every list
in the response, per field. Fields sized by `assumedSize` or by the default list size feed a
histogram; fields sized by a slicing argument (`first`, `limit`, …) only record how much of what was
requested came back. Rejected operations and subscriptions record nothing.

**1. Turn it on and expose the endpoint.** The endpoint needs Spring Boot Actuator and is not
exposed by default:

```yaml
qlyro:
  advisor:
    enabled: true
management:
  endpoints:
    web:
      exposure:
        include: health, qlyro
```

Secure `/actuator/qlyro` like your other management endpoints: it shows your configuration and
schema field names.

**2. Read the output.** Once a field has `qlyro.advisor.min-samples` (200) observed lists, the advisor
suggests `niceRound(p95 × headroom)`, where p95 is the 95th percentile of the observed lengths
(reported as the top of its power-of-two bucket: 0, 1, 2–3, 4–7, …) and nice values are 1, 2, 5, 10,
20, 25, 50, 100, 200, 250, 500, 1000, …

| Endpoint | Content |
|---|---|
| `GET /actuator/qlyro` | Configuration summary, schema lint findings, and the 20 fields whose estimated cost differs most from their actual cost |
| `GET /actuator/qlyro/advisor` | JSON: per field the size source, sample count, p50/p95/p99, max, current and suggested size, flags; for slicing fields the requested-versus-returned ratio |
| `GET /actuator/qlyro/sdl` | Plain text: the field definitions whose size should change, with the suggested `@listSize`, ready to paste |

Flags: `OVER_ESTIMATING` when the suggestion is less than half the current size (clients are
over-charged), `UNDER_ESTIMATING` when p95 is above the current size (expensive queries slip
through). With the sample application, after 200 `featured` queries:

```text
$ curl localhost:8080/actuator/qlyro/sdl
# QLYRO advisor: suggested @listSize values (p95 x 1.25, rounded up; at least 200 observed lists per field)

# Query.featured: assumedSize 50 -> 5 (p95 3, max 3, 200 samples, OVER_ESTIMATING)
featured: [Product!]! @listSize(assumedSize: 5)
```

**3. Apply the suggestions, then turn the advisor off.** Copy the lines into your schema (they keep
the field's other `@listSize` arguments), redeploy, and watch the next round; set
`qlyro.advisor.enabled=false` when the sizes are settled. Fields with slicing arguments never get an
`assumedSize` suggestion: their size comes from the request, so a low returned ratio is only a hint
that clients ask for more than they get. Review a suggestion before applying it, especially
`UNDER_ESTIMATING` ones, which raise prices.

**Good to know.**

- The data is **in memory, per instance**, and starts again after a restart. With several instances,
  look at each one (or at one that gets representative traffic); nothing is shared.
- Memory is bounded: one small histogram per list field of the schema.
- `qlyro.advisor.log-interval=1h` logs a one-line summary of the suggested changes every hour.

## Metrics

With Micrometer and a `MeterRegistry` (e.g. Spring Boot Actuator):

| Meter | Type | Tags |
|---|---|---|
| `qlyro.cost.estimated`, `qlyro.cost.actual`, `qlyro.cost.delta` | distribution summary, points | `operation.type`, `outcome` (`allowed`, `would_reject`, `rejected`) |
| `qlyro.rejections` | counter | `reason`, `mode` |
| `qlyro.budget.redis.available` | gauge | none; 1 while the Redis budget uses Redis, 0 while its circuit breaker is open |

Client keys are never used as tags.

## Without Spring

`qlyro-core` works with any graphql-java server:

```java
GraphQL graphQL = GraphQL.newGraphQL(schema)
        .instrumentation(new QlyroInstrumentation(
                QlyroConfig.builder().mode(Mode.ENFORCE).build(), NoopBudget.INSTANCE, List.of()))
        .build();
```

Declare the directives in your schema yourself; the SDL is in `QlyroDirectives.FEDERATION_SDL`.
For the calibration advisor, pass a `ListSizeRecorder` as the fourth constructor argument and ask
`new Advisor(200, 1.25).suggest(recorder, CostModelFactory.from(schema, WeightOverrides.of(Map.of())), 50)`.

## Sample

`qlyro-samples/bookstore` is a runnable Spring Boot application with the schema and data of the
worked example, in enforce mode with budgets on (1000 points, 50 per second, keyed by `X-Api-Key`):

```bash
./mvnw -pl qlyro-samples/bookstore -am install -DskipTests
./mvnw -pl qlyro-samples/bookstore spring-boot:run
curl -i localhost:8080/graphql -H 'Content-Type: application/json' -H 'X-Api-Key: demo' \
  -d '{"query":"{ products(first: 10) { edges { node { name stock } } } }"}'
curl localhost:8080/actuator/qlyro/sdl   # the sample exposes the advisor endpoint
```

## Building

```bash
./mvnw verify          # format check, unit tests, coverage
./mvnw spotless:apply  # format the code
./mvnw -Pit verify     # integration tests
```

### Known build warnings

Building against graphql-java 26 (`-Dqlyro.graphql-java.version=26.0`) prints a few javac warnings
such as `Cannot find annotation method 'value()' in type 'com.google.errorprone.annotations.DoNotCall'`.
They come from the Guava classes bundled inside graphql-java, are harmless, and do not affect the
build or the artifacts.

## License

[Apache License 2.0](LICENSE)
