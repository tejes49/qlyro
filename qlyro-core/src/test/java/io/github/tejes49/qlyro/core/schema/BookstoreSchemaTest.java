package io.github.tejes49.qlyro.core.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import graphql.schema.GraphQLSchema;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The reference bookstore schema of CLAUDE.md §6.11. */
class BookstoreSchemaTest {

    private static final GraphQLSchema SCHEMA = TestSchemas.resource("schemas/bookstore.graphqls");
    private static final CostModel MODEL = CostModelFactory.from(SCHEMA);

    @Test
    void lintsWithoutErrorsOrWarnings() {
        List<LintFinding> findings = SchemaCostLinter.lint(SCHEMA);

        assertThat(findings).noneMatch(f -> f.severity() == LintSeverity.ERROR);
        assertThat(findings).noneMatch(f -> f.severity() == LintSeverity.WARN);
        assertThat(findings)
                .singleElement()
                .satisfies(f -> assertThat(f.message()).startsWith("4 schema coordinates priced"));
    }

    @Test
    void edgesOfTheConnectionAreNotReportedAsUnsized() {
        assertThat(SchemaCostLinter.lint(SCHEMA)).noneMatch(f -> "ProductConnection.edges".equals(f.coordinate()));
    }

    @Test
    void stockCostsThree() {
        assertThat(MODEL.fieldWeight("Product", "stock", "Int")).isEqualTo(3.0);
    }

    @Test
    void objectFieldsCostOne() {
        assertThat(MODEL.fieldWeights("Query", "products")).containsOnly(entry("ProductConnection", 1.0));
        assertThat(MODEL.fieldWeights("Query", "featured")).containsOnly(entry("Product", 1.0));
        assertThat(MODEL.fieldWeights("ProductConnection", "edges")).containsOnly(entry("ProductEdge", 1.0));
        assertThat(MODEL.fieldWeights("ProductConnection", "pageInfo")).containsOnly(entry("PageInfo", 1.0));
        assertThat(MODEL.fieldWeights("ProductEdge", "node")).containsOnly(entry("Product", 1.0));
        assertThat(MODEL.fieldWeights("Product", "price")).containsOnly(entry("Money", 1.0));
        assertThat(MODEL.fieldWeights("Product", "reviews")).containsOnly(entry("Review", 1.0));
        assertThat(MODEL.fieldWeights("Review", "author")).containsOnly(entry("User", 1.0));
    }

    @Test
    void scalarFieldsCostZero() {
        assertThat(MODEL.fieldWeight("Product", "id", "ID")).isZero();
        assertThat(MODEL.fieldWeight("Product", "name", "String")).isZero();
        assertThat(MODEL.fieldWeight("ProductEdge", "cursor", "String")).isZero();
        assertThat(MODEL.fieldWeight("PageInfo", "hasNextPage", "Boolean")).isZero();
        assertThat(MODEL.fieldWeight("PageInfo", "endCursor", "String")).isZero();
        assertThat(MODEL.fieldWeight("Money", "amount", "Float")).isZero();
        assertThat(MODEL.fieldWeight("Money", "currency", "String")).isZero();
        assertThat(MODEL.fieldWeight("Review", "rating", "Int")).isZero();
        assertThat(MODEL.fieldWeight("User", "name", "String")).isZero();
    }

    @Test
    void listSizesMatchTheSchema() {
        assertThat(MODEL.listSizes())
                .containsOnly(
                        entry("Query.products", new ListSizeSpec(null, List.of("first"), List.of("edges"), true)),
                        entry("Product.reviews", new ListSizeSpec(null, List.of("first"), List.of(), true)),
                        entry("Query.featured", new ListSizeSpec(50, List.of(), List.of(), true)));
    }

    @Test
    void argumentsAreFree() {
        assertThat(MODEL.argumentWeight("Query", "products", "first")).isZero();
        assertThat(MODEL.argumentWeight("Query", "products", "after")).isZero();
        assertThat(MODEL.argumentWeight("Product", "reviews", "first")).isZero();
    }
}
