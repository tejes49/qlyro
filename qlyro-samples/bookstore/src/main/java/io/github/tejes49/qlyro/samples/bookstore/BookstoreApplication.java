package io.github.tejes49.qlyro.samples.bookstore;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The QLYRO bookstore sample: the reference schema of CLAUDE.md §6.11 with in-memory data. */
@SpringBootApplication
public class BookstoreApplication {

    /**
     * Starts the sample.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        SpringApplication.run(BookstoreApplication.class, args);
    }
}
