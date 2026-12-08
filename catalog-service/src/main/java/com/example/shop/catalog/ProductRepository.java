package com.example.shop.catalog;

import com.example.shop.proto.catalog.v1.Category;
import com.example.shop.proto.catalog.v1.Product;
import com.example.shop.proto.common.v1.Money;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
public class ProductRepository {

    private final List<Product> products = List.of(
            product("BOOK-001", "Clean Architecture", "Principes de conception et d'architecture logicielle.",
                    Category.CATEGORY_BOOK, 3290),
            product("BOOK-002", "Designing Data-Intensive Applications", "Conception d'applications distribuées et de systèmes de données.",
                    Category.CATEGORY_BOOK, 4590),
            product("ELEC-001", "Clavier mécanique", "Clavier à touches mécaniques.",
                    Category.CATEGORY_ELECTRONICS, 8990),
            product("ELEC-002", "Souris sans fil", "Souris sans fil pour ordinateur.",
                    Category.CATEGORY_ELECTRONICS, 2990),
            product("CLOT-001", "Sweat gRPC", "Sweat à capuche.",
                    Category.CATEGORY_CLOTHING, 3900)
    );

    private final Map<String, Product> productsBySku = products.stream()
            .collect(Collectors.toUnmodifiableMap(Product::getSku, Function.identity()));

    public Optional<Product> findBySku(String sku) {
        return Optional.ofNullable(productsBySku.get(sku));
    }

    public List<Product> findAll() {
        return products;
    }

    private static Product product(String sku, String name, String description, Category category, long priceCents) {
        return Product.newBuilder()
                .setSku(sku)
                .setName(name)
                .setDescription(description)
                .setCategory(category)
                .setPrice(Money.newBuilder().setAmountCents(priceCents).setCurrency("EUR"))
                .build();
    }
}
