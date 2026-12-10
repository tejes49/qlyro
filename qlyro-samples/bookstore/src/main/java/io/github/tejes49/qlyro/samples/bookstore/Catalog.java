package io.github.tejes49.qlyro.samples.bookstore;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * In-memory data, exactly as CLAUDE.md §6.11 expects: 4 products with 2, 0, 5 and 1 reviews, so the
 * {@code Home} query is estimated at 162 points and measured at 42.
 */
@Component
public class Catalog {

    private static final int[] REVIEW_COUNTS = {2, 0, 5, 1};
    private static final double[] PRICES = {9.99, 14.99, 19.99, 24.99};

    private final List<Product> products;

    /** Creates the seed data. */
    public Catalog() {
        List<Product> seed = new ArrayList<>();
        for (int i = 0; i < REVIEW_COUNTS.length; i++) {
            List<Review> reviews = new ArrayList<>();
            for (int r = 0; r < REVIEW_COUNTS[i]; r++) {
                reviews.add(new Review(5 - r % 3, new User("Reader " + (r + 1))));
            }
            seed.add(new Product(
                    String.valueOf(i + 1),
                    "Book " + (i + 1),
                    new Money(PRICES[i], "EUR"),
                    10 * (i + 1),
                    List.copyOf(reviews)));
        }
        this.products = List.copyOf(seed);
    }

    /**
     * Returns every product, in id order.
     *
     * @return the products
     */
    public List<Product> products() {
        return products;
    }

    /** A product. @param id id @param name name @param price price @param stock units in stock @param reviews all reviews */
    public record Product(String id, String name, Money price, int stock, List<Review> reviews) {}

    /** A price. @param amount amount @param currency ISO currency code */
    public record Money(double amount, String currency) {}

    /** A review. @param rating 1 to 5 @param author who wrote it */
    public record Review(int rating, User author) {}

    /** A reader. @param name display name */
    public record User(String name) {}
}
