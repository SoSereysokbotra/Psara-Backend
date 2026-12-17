package dev.khmercraft.store.shadow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.common.migration.LegacyIds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.StreamSupport;

/**
 * Compares the two answers to one read. The legacy answer is first rewritten into what the
 * specification asks of the new one: ids become UUIDs, inline photos become URLs, and the
 * {@link AcceptedDifference}s are applied and recorded. Whatever still differs is a mismatch.
 */
final class ShadowComparator {

    record Answer(int status, JsonNode body) {
    }

    /** {@code differences} is empty unless the answers do not agree. */
    record Result(Set<AcceptedDifference> accepted, List<String> differences) {

        boolean matches() {
            return differences.isEmpty();
        }
    }

    private static final String ANY_PHOTO_URL = "<photo URL>";
    private static final Comparator<JsonNode> BEST_SELLING =
            Comparator.comparingLong((JsonNode seller) -> -seller.path("soldCount").asLong())
                    .thenComparing(seller -> seller.path("id").asText());

    private final Set<UUID> publishedProducts;

    ShadowComparator(Set<UUID> publishedProducts) {
        this.publishedProducts = publishedProducts;
    }

    Result compare(ShadowCase request, Answer legacy, Answer actual) {
        Set<AcceptedDifference> accepted = EnumSet.noneOf(AcceptedDifference.class);
        List<String> differences = new ArrayList<>();
        boolean asksForCollections = request.kind() == ShadowCase.Kind.COLLECTIONS
                || request.kind() == ShadowCase.Kind.COLLECTION;
        if (asksForCollections && !request.openStore()) {
            accepted.add(AcceptedDifference.UNKNOWN_STORE);
            expect("status", 404, actual.status(), differences);
            expect("error.code", "STORE_NOT_FOUND", actual.body().at("/error/code").asText(), differences);
            return new Result(accepted, differences);
        }
        expect("status", legacy.status(), actual.status(), differences);
        if (!differences.isEmpty()) {
            return new Result(accepted, differences);
        }
        if (legacy.status() >= 400) {
            for (String field : List.of("/error/code", "/error/message")) {
                expect(field, legacy.body().at(field), actual.body().at(field), differences);
            }
            return new Result(accepted, differences);
        }
        JsonNode expected = legacy.body().deepCopy();
        switch (request.kind()) {
            case SELLERS -> {
                compareSellers((ObjectNode) expected, actual.body(), accepted, differences);
                return new Result(accepted, differences);
            }
            case DIRECTORY -> expected.path("stores").forEach(store -> convertStore(store, accepted));
            case STORE -> convertStore(expected, accepted);
            case CATEGORIES -> expected.path("categories").forEach(ShadowComparator::convertCategory);
            case COLLECTIONS -> {
                for (int i = 0; i < expected.path("collections").size(); i++) {
                    convertCollection(expected.path("collections").path(i),
                            actual.body().path("collections").path(i), accepted);
                }
            }
            case COLLECTION -> convertCollection(expected, actual.body(), accepted);
        }
        diff("", expected, actual.body(), differences);
        return new Result(accepted, differences);
    }

    private static void compareSellers(
            ObjectNode legacy, JsonNode actual, Set<AcceptedDifference> accepted, List<String> differences) {
        Set<String> known = new HashSet<>();
        legacy.path("sellers").forEach(seller -> {
            convertId(seller, "id", LegacyIds.USER);
            known.add(seller.path("id").asText());
        });
        List<JsonNode> listed = rows(actual.path("sellers"));
        List<JsonNode> expected = rows(legacy.path("sellers"));
        List<JsonNode> shared = listed.stream().filter(seller -> known.contains(seller.path("id").asText())).toList();
        if (shared.size() < listed.size()) {
            accepted.add(AcceptedDifference.ACCOUNT_STATUS);
        }
        if (!listed.stream().map(seller -> seller.path("soldCount").asLong()).toList().equals(
                listed.stream().sorted(BEST_SELLING).map(seller -> seller.path("soldCount").asLong()).toList())) {
            differences.add("sellers: not in the order of soldCount");
        }
        if (!ids(shared).equals(ids(expected))) {
            accepted.add(AcceptedDifference.ORDER_OF_EQUAL_ROWS);
        }
        expect("total", listed.size(), actual.path("total").asInt(), differences);
        diff("/sellers", array(legacy, expected), array(legacy, shared), differences);
    }

    private static ArrayNode array(ObjectNode factory, List<JsonNode> sellers) {
        return factory.arrayNode().addAll(sellers.stream().sorted(BEST_SELLING).toList());
    }

    private static void convertStore(JsonNode store, Set<AcceptedDifference> accepted) {
        convertId(store, "id", LegacyIds.STORE);
        convertIds(store, "featuredProductIds");
        convertPhoto(store, "logoUrl");
        convertPhoto(store, "bannerUrl");
        String explanation = store.path("verificationExplanation").asText();
        if (explanation.contains("KhmerCraft")) {
            ((ObjectNode) store).put("verificationExplanation", explanation.replace("KhmerCraft", "Psara"));
            accepted.add(AcceptedDifference.PUBLIC_NAME);
        }
    }

    private static void convertCategory(JsonNode category) {
        convertId(category, "id", LegacyIds.STORE_CATEGORY);
        convertPhoto(category, "imageUrl");
        category.path("subcategories").forEach(child -> convertId(child, "id", LegacyIds.STORE_SUBCATEGORY));
    }

    private void convertCollection(JsonNode collection, JsonNode actual, Set<AcceptedDifference> accepted) {
        convertId(collection, "id", LegacyIds.STORE_COLLECTION);
        convertId(collection, "storeId", LegacyIds.STORE);
        convertPhoto(collection, "coverImage");
        convertIds(collection, "productIds");

        ArrayNode ids = ((ObjectNode) collection).arrayNode();
        collection.path("productIds").forEach(id -> {
            if (publishedProducts.contains(UUID.fromString(id.asText()))) {
                ids.add(id);
            }
        });
        if (ids.size() < collection.path("productIds").size()) {
            accepted.add(AcceptedDifference.UNPUBLISHED_HIDDEN);
        }
        ArrayNode products = ((ObjectNode) collection).arrayNode();
        collection.path("products").forEach(product -> {
            convertId(product, "id", LegacyIds.PRODUCT);
            if (StreamSupport.stream(ids.spliterator(), false).anyMatch(product.path("id")::equals)
                    && rows(products).stream().noneMatch(row -> row.path("id").equals(product.path("id")))) {
                convertPhoto(product, "imageUrl");
                if (product.path("imageUrl").asText().isEmpty()
                        && !actual.path("products").path(products.size()).path("imageUrl").asText().isEmpty()) {
                    accepted.add(AcceptedDifference.COLLECTION_PHOTO);
                    ((ObjectNode) product).put("imageUrl", ANY_PHOTO_URL);
                }
                products.add(product);
            }
        });
        ((ObjectNode) collection).put("productCount", ids.size()).set("productIds", ids);
        ((ObjectNode) collection).set("products", products);
    }

    private static void convertId(JsonNode row, String field, int kind) {
        ((ObjectNode) row).put(field, LegacyIds.toUuid(row.path(field).asText(), kind).toString());
    }

    /** A product that is listed twice is shown once. */
    private static void convertIds(JsonNode row, String field) {
        ArrayNode ids = ((ObjectNode) row).arrayNode();
        StreamSupport.stream(row.path(field).spliterator(), false)
                .map(id -> LegacyIds.toUuid(id.asText(), LegacyIds.PRODUCT).toString()).distinct().forEach(ids::add);
        ((ObjectNode) row).set(field, ids);
    }

    /** An inline photo has no URL to compare with, so any URL is right. */
    private static void convertPhoto(JsonNode row, String field) {
        if (row.path(field).asText().startsWith("data:")) {
            ((ObjectNode) row).put(field, ANY_PHOTO_URL);
        }
    }

    private static List<JsonNode> rows(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).toList();
    }

    private static List<String> ids(List<JsonNode> rows) {
        return rows.stream().map(row -> row.path("id").asText()).toList();
    }

    private static void diff(String path, JsonNode expected, JsonNode actual, List<String> differences) {
        if (expected.isObject() && actual.isObject()) {
            Set<String> names = new TreeSet<>();
            expected.fieldNames().forEachRemaining(names::add);
            actual.fieldNames().forEachRemaining(names::add);
            names.forEach(name -> diff(path + "/" + name, expected.path(name), actual.path(name), differences));
        } else if (expected.isArray() && actual.isArray()) {
            expect(path + " size", expected.size(), actual.size(), differences);
            for (int i = 0; i < Math.min(expected.size(), actual.size()); i++) {
                diff(path + "/" + i, expected.get(i), actual.get(i), differences);
            }
        } else if (!sameValue(expected, actual)) {
            differences.add(path + ": expected " + shortened(expected) + " but was " + shortened(actual));
        }
    }

    private static boolean sameValue(JsonNode expected, JsonNode actual) {
        if (expected.isNumber() && actual.isNumber()) {
            return expected.decimalValue().compareTo(actual.decimalValue()) == 0;
        }
        if (ANY_PHOTO_URL.equals(expected.asText())) {
            return MediaUrl.publicOrNull(actual.textValue()) != null;
        }
        return expected.equals(actual);
    }

    private static void expect(String what, Object expected, Object actual, List<String> differences) {
        if (!expected.equals(actual)) {
            differences.add(what + ": expected " + expected + " but was " + actual);
        }
    }

    private static String shortened(JsonNode value) {
        String text = value.isMissingNode() ? "nothing" : value.toString();
        return text.length() > 80 ? text.substring(0, 80) + "..." : text;
    }
}
