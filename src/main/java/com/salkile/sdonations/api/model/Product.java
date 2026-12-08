package com.salkile.sdonations.api.model;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * A normalized purchased product ("package" in store terminology).
 *
 * @param id       provider product id, as configured in the store
 * @param name     display name
 * @param quantity purchased quantity, at least 1
 * @param price    line price, may be {@code null} when the provider does not report it
 */
public record Product(String id, String name, int quantity, BigDecimal price) {

    public Product {
        Objects.requireNonNull(id, "id");
        name = name == null ? id : name;
        quantity = Math.max(1, quantity);
    }

    public static Product of(String id, String name) {
        return new Product(id, name, 1, null);
    }
}
