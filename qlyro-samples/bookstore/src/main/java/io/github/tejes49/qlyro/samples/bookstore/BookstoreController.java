package io.github.tejes49.qlyro.samples.bookstore;

import io.github.tejes49.qlyro.samples.bookstore.Catalog.Product;
import io.github.tejes49.qlyro.samples.bookstore.Catalog.Review;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.stereotype.Controller;

/** Resolvers for the bookstore schema. */
@Controller
public class BookstoreController {

    private final Catalog catalog;

    /**
     * Creates the controller.
     *
     * @param catalog the data
     */
    public BookstoreController(Catalog catalog) {
        this.catalog = catalog;
    }

    /**
     * {@code Query.products}: a page of products after the {@code after} cursor (a product id).
     *
     * @param first page size
     * @param after cursor of the last product of the previous page, or {@code null}
     * @return the page
     */
    @QueryMapping
    public ProductConnection products(@Argument int first, @Argument @Nullable String after) {
        List<Product> all = catalog.products();
        int start = 0;
        if (after != null) {
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id().equals(after)) {
                    start = i + 1;
                }
            }
        }
        int end = Math.min(all.size(), start + Math.max(0, first));
        List<ProductEdge> edges = all.subList(start, end).stream()
                .map(product -> new ProductEdge(product.id(), product))
                .toList();
        String endCursor = edges.isEmpty() ? null : edges.get(edges.size() - 1).cursor();
        return new ProductConnection(edges, new PageInfo(end < all.size(), endCursor));
    }

    /**
     * {@code Query.featured}: three products (the advisor demo, Phase 6).
     *
     * @return the featured products
     */
    @QueryMapping
    public List<Product> featured() {
        return catalog.products().subList(0, 3);
    }

    /**
     * {@code Product.reviews(first)}: the product's first reviews.
     *
     * @param product the product
     * @param first how many
     * @return at most {@code first} reviews
     */
    @SchemaMapping(typeName = "Product")
    public List<Review> reviews(Product product, @Argument int first) {
        return product.reviews()
                .subList(0, Math.min(Math.max(0, first), product.reviews().size()));
    }

    /** A page of products. @param edges the products @param pageInfo paging state */
    public record ProductConnection(List<ProductEdge> edges, PageInfo pageInfo) {}

    /** One product of a page. @param cursor the product's cursor @param node the product */
    public record ProductEdge(String cursor, Product node) {}

    /** Paging state. @param hasNextPage whether more products follow @param endCursor cursor of the last edge */
    public record PageInfo(boolean hasNextPage, @Nullable String endCursor) {}
}
