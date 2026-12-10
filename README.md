# QLYRO

[![CI](https://github.com/tejes49/qlyro/actions/workflows/ci.yml/badge.svg)](https://github.com/tejes49/qlyro/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

**Shopify-style query cost limits for any graphql-java / Spring GraphQL API, in one dependency.**

QLYRO prices every GraphQL operation **before any resolver runs** and rejects it if it is too
expensive. After execution it measures the **actual** cost from the response. Field weights and
list sizes come from the standard `@cost` / `@listSize` schema directives (IBM Cost Directive spec,
Apollo Federation 2.9 dialect).

> Per-client points budgets, refunds and `RateLimit` headers arrive in 0.2.0.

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
  <version>0.1.0</version>
</dependency>
```

Gradle:

```kotlin
implementation("io.github.tejes49:qlyro-spring-boot-starter:0.1.0")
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
| `qlyro.skip-introspection` | `true` | Introspection-only operations skip the budget (0.2.0) |
| `qlyro.schema.register-directives` | `true` | Adds the `@cost` / `@listSize` definitions to the schema |
| `qlyro.schema.directive-dialect` | `federation` | `federation` (`weight: Int!`) or `ibm` (`weight: String!`) |
| `qlyro.lint.fail-on-error` | `true` | Lint errors fail startup; `false` logs them instead |
| `qlyro.response.extensions` | `true` | Adds `extensions.cost` to responses |
| `qlyro.response.headers` | `true` | Adds the `X-Qlyro-Cost` header |
| `qlyro.metrics.enabled` | `true` | Records Micrometer metrics when a `MeterRegistry` exists |
| `qlyro.metrics.operation-name-tag` | `false` | Tags metrics with the operation name (watch the cardinality) |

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

## Metrics

With Micrometer and a `MeterRegistry` (e.g. Spring Boot Actuator):

| Meter | Type | Tags |
|---|---|---|
| `qlyro.cost.estimated`, `qlyro.cost.actual`, `qlyro.cost.delta` | distribution summary, points | `operation.type`, `outcome` (`allowed`, `would_reject`, `rejected`) |
| `qlyro.rejections` | counter | `reason`, `mode` |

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

## Sample

`qlyro-samples/bookstore` is a runnable Spring Boot application with the schema and data of the
worked example:

```bash
./mvnw -pl qlyro-samples/bookstore -am install -DskipTests
./mvnw -pl qlyro-samples/bookstore spring-boot:run
curl -i localhost:8080/graphql -H 'Content-Type: application/json' \
  -d '{"query":"{ products(first: 10) { edges { node { name stock } } } }"}'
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
