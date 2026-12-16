package dev.khmercraft.cart.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import dev.khmercraft.cart.CartIntegrationTest;
import dev.khmercraft.cart.service.CartCache;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.migration.LegacyIds;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.MongoDBContainer;

/** P4-T11 rehearsal using only fabricated Mongo cart documents. */
class LegacyCartImporterIT extends CartIntegrationTest {

    private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");
    private static MongoClient mongo;

    private final ObjectId user = new ObjectId("65b0c0ffee1234567890abcd");
    private final ObjectId product = new ObjectId("65b0c0ffee1234567890abce");
    private final ObjectId cart = new ObjectId("65b0c0ffee1234567890abcf");

    @Autowired
    private IdGenerator ids;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CartCache cache;

    @BeforeAll
    static void startMongo() {
        MONGO.start();
        mongo = MongoClients.create(MONGO.getConnectionString());
    }

    @AfterAll
    static void stopMongo() {
        mongo.close();
        MONGO.stop();
    }

    @BeforeEach
    void clearBothSides() {
        clearCarts();
        mongo.getDatabase("cart-rehearsal").drop();
        cache.invalidate(LegacyIds.toUuid(user.toHexString(), LegacyIds.USER));
    }

    @Test
    void fabricatedLegacyCartMapsAndRepeatedImportMakesNoChanges() {
        Date created = Date.from(Instant.parse("2026-12-03T08:30:00Z"));
        Document legacy = new Document("_id", cart)
                .append("userId", user)
                .append("items", List.of(new Document("productId", product).append("quantity", 3)))
                .append("createdAt", created)
                .append("updatedAt", created);
        mongo.getDatabase("cart-rehearsal").getCollection("carts").insertOne(legacy);
        LegacyCartImporter importer = importer();

        assertThat(importer.importCart(sourceCart())).isEqualTo(2);
        UUID mappedUser = LegacyIds.toUuid(user.toHexString(), LegacyIds.USER);
        UUID mappedProduct = LegacyIds.toUuid(product.toHexString(), LegacyIds.PRODUCT);
        UUID importedCartId = jdbc.queryForObject("SELECT id FROM carts WHERE user_id = ?", UUID.class, mappedUser);
        assertThat(jdbc.queryForObject(
                "SELECT quantity FROM cart_items WHERE cart_id = ? AND product_id = ?",
                Integer.class, importedCartId, mappedProduct)).isEqualTo(3);
        assertThat(importer.importCart(sourceCart())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM carts", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart_items", Integer.class)).isEqualTo(1);

        PRODUCTS.put(mappedProduct, product(mappedProduct, "Rehearsal Scarf", "rehearsal-scarf", "12.50", 8, "ACTIVE"));
        var served = getAs(mappedUser, "/api/cart").getBody();
        assertThat(served.path("userId").asText()).isEqualTo(mappedUser.toString());
        assertThat(served.at("/items/0/productId").asText()).isEqualTo(mappedProduct.toString());
        assertThat(served.at("/items/0/quantity").asInt()).isEqualTo(3);
    }

    @Test
    void importingAnEditedCartUpdatesItsLineAndRemovesDeletedProducts() {
        Date created = Date.from(Instant.parse("2026-12-03T08:30:00Z"));
        Document legacy = new Document("_id", cart)
                .append("userId", user)
                .append("items", List.of(new Document("productId", product).append("quantity", 3)))
                .append("createdAt", created)
                .append("updatedAt", created);
        LegacyCartImporter importer = importer();
        mongo.getDatabase("cart-rehearsal").getCollection("carts").insertOne(legacy);
        importer.importCart(sourceCart());
        mongo.getDatabase("cart-rehearsal").getCollection("carts").updateOne(
                new Document("_id", cart),
                new Document("$set", new Document("items",
                                List.of(new Document("productId", product).append("quantity", 5)))
                        .append("updatedAt", Date.from(Instant.parse("2026-12-04T08:30:00Z")))));

        assertThat(importer.importCart(sourceCart())).isEqualTo(2);
        UUID mappedUser = LegacyIds.toUuid(user.toHexString(), LegacyIds.USER);
        UUID importedCartId = jdbc.queryForObject("SELECT id FROM carts WHERE user_id = ?", UUID.class, mappedUser);
        assertThat(jdbc.queryForObject(
                "SELECT quantity FROM cart_items WHERE cart_id = ?", Integer.class, importedCartId)).isEqualTo(5);
    }

    @Test
    void malformedLegacyQuantitiesAreRejectedWithoutWritingACart() {
        Date created = Date.from(Instant.parse("2026-12-03T08:30:00Z"));
        Document legacy = new Document("_id", cart)
                .append("userId", user)
                .append("items", List.of(new Document("productId", product).append("quantity", 0)))
                .append("createdAt", created)
                .append("updatedAt", created);

        assertThatThrownBy(() -> importer().importCart(legacy))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM carts", Integer.class)).isZero();
    }

    private LegacyCartImporter importer() {
        return new LegacyCartImporter(jdbc, ids, transactionManager);
    }

    private Document sourceCart() {
        return Objects.requireNonNull(mongo.getDatabase("cart-rehearsal")
                .getCollection("carts")
                .find(new Document("_id", cart))
                .first(), "fabricated cart was not found");
    }
}
