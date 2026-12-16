package dev.khmercraft.catalog.shadow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.khmercraft.catalog.domain.MediaUrl;
import dev.khmercraft.catalog.migration.LegacyIds;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.StreamSupport;

/**
 * Compares the two answers to one read. The legacy answer is first rewritten into what the
 * specification asks of the new one: ids become UUIDs, inline photos become URLs, and the
 * {@link AcceptedDifference}s are applied and recorded. Whatever still differs is a mismatch.
 */
final class ShadowComparator {

    /** {@code differences} is empty unless the answers do not agree. */
    record Result(Set<AcceptedDifference> accepted, List<String> differences) {

        boolean matches() {
            return differences.isEmpty();
        }
    }

    private static final String ANY_PHOTO_URL = "<photo URL>";
    private static final int MAX_DIFFERENCES = 10;
    private static final int RELATED_LIMIT = 8;

    private final ObjectMapper json;
    private final Set<String> unpublished;

    /** @param unpublished ids and slugs of the products that are not for sale */
    ShadowComparator(ObjectMapper json, Set<String> unpublished) {
        this.json = json;
        this.unpublished = unpublished;
    }

    Result compare(ShadowCase request, ShadowResponse legacy, ShadowResponse catalog) {
        Set<AcceptedDifference> accepted = EnumSet.noneOf(AcceptedDifference.class);
        List<String> differences = new ArrayList<>();
        if (isUnpublished(request)) {
            accepted.add(AcceptedDifference.UNPUBLISHED_HIDDEN);
            expect("status", 404, catalog.status(), differences);
            return new Result(accepted, differences);
        }
        if (request.kind() == ShadowCase.Kind.LIST && request.catalogPath().endsWith("sort=name")) {
            accepted.add(AcceptedDifference.UNKNOWN_SORT);
            expect("status", 400, catalog.status(), differences);
            expect("error.code", "INVALID_SORT_FIELD", read(catalog).at("/error/code").asText(), differences);
            return new Result(accepted, differences);
        }
        expect("status", legacy.status(), catalog.status(), differences);
        if (!differences.isEmpty()) {
            return new Result(accepted, differences);
        }
        if (legacy.status() >= 400) {
            compareErrors(read(legacy), read(catalog), accepted, differences);
        } else {
            switch (request.kind()) {
                case IMAGE -> {
                    if (!Arrays.equals(legacy.body(), catalog.body())) {
                        differences.add("photo: " + legacy.body().length + " bytes, " + catalog.body().length
                                + " bytes or other content");
                    }
                }
                case CATEGORIES -> diff("", expectedCategories(read(legacy), accepted), read(catalog), differences);
                case DETAIL -> compareDetails((ObjectNode) read(legacy), read(catalog), accepted, differences);
                case LIST -> compareLists(request, read(legacy), read(catalog), accepted, differences);
            }
        }
        return new Result(accepted, differences);
    }

    private boolean isUnpublished(ShadowCase request) {
        if (request.kind() == ShadowCase.Kind.LIST) {
            return false;
        }
        String[] segments = request.catalogPath().split("/");
        return segments.length > 3 && unpublished.contains(segments[3]);
    }

    private static void compareErrors(
            JsonNode legacy, JsonNode catalog, Set<AcceptedDifference> accepted, List<String> differences) {
        String expectedCode = legacy.at("/error/code").asText();
        if ("PRODUCT_IMAGE_NOT_FOUND".equals(expectedCode)) {
            accepted.add(AcceptedDifference.IMAGE_CODE);
            expectedCode = "IMAGE_NOT_FOUND";
        }
        expect("error.code", expectedCode, catalog.at("/error/code").asText(), differences);
        expect("error.message", legacy.at("/error/message").asText(), catalog.at("/error/message").asText(), differences);
    }

    private void compareLists(ShadowCase request, JsonNode legacyBody, JsonNode catalog,
            Set<AcceptedDifference> accepted, List<String> differences) {
        ObjectNode legacy = (ObjectNode) legacyBody;
        if (request.catalogPath().contains("status=DRAFT")) {
            accepted.add(AcceptedDifference.UNPUBLISHED_HIDDEN);
            catalog.path("products").forEach(item ->
                    expect("products[].status", "ACTIVE", item.path("status").asText(), differences));
            return;
        }
        ObjectNode filters = (ObjectNode) legacy.path("appliedFilters");
        if (filters.path("storeId").isTextual()) {
            filters.put("storeId", LegacyIds.toUuid(filters.path("storeId").asText(), LegacyIds.STORE).toString());
        }
        if ("under-5".equals(filters.path("collection").asText())
                && (filters.path("priceMax").isNull() || filters.path("priceMax").asDouble() > 5)) {
            accepted.add(AcceptedDifference.EFFECTIVE_PRICE_CAP);
            filters.put("priceMax", 5);
        }
        for (String field : List.of("category", "subcategory", "location")) {
            String name = filters.path(field).asText("");
            if (filters.path(field).isTextual() && !name.matches("(?i)[a-z0-9](.*[a-z0-9])?")) {
                accepted.add(AcceptedDifference.NAME_FILTER);
                compareByName(field, name, catalog, differences);
                return;
            }
        }
        ArrayNode actual = (ArrayNode) catalog.path("products");
        legacy.set("products", inOrderOf(actual, products(legacy.path("products")), sortFields(filters),
                legacy.path("total").asInt() > legacy.path("products").size(), accepted));
        diff("", legacy, catalog, differences);
    }

    /** The legacy answer is wrong for such a name, so the rule itself is checked: this name, and something found. */
    private static void compareByName(String field, String name, JsonNode catalog, List<String> differences) {
        if (catalog.path("products").isEmpty()) {
            differences.add("products: none has " + field + " " + name);
        }
        catalog.path("products").forEach(product -> {
            if (!name.equalsIgnoreCase(product.path(field).asText())) {
                differences.add("products[]." + field + ": expected " + name + " but was " + product.path(field));
            }
        });
    }

    private static void compareDetails(
            ObjectNode legacy, JsonNode catalog, Set<AcceptedDifference> accepted, List<String> differences) {
        convertProduct(legacy);
        accepted.add(AcceptedDifference.DETAIL_HAS_IMAGE);
        legacy.put("hasImage", legacy.path("image").isTextual() || !legacy.path("images").isEmpty());
        accepted.add(AcceptedDifference.RELATED_NAME);
        ArrayNode expected = products(legacy.remove("relatedProducts"));
        ArrayNode actual = (ArrayNode) catalog.path("related");
        legacy.set("related", inOrderOf(
                actual, expected, List.of("rating", "soldCount"), expected.size() == RELATED_LIMIT, accepted));
        diff("", legacy, catalog, differences);
        for (JsonNode related : actual) {
            expect("related[].category", legacy.path("category"), related.path("category"), differences);
            if (related.path("id").equals(legacy.path("id"))) {
                differences.add("related: contains the product itself");
            }
        }
    }

    /** @param partial whether the result has more rows than these, so that a tie can swap one for another */
    private static ArrayNode inOrderOf(ArrayNode actual, ArrayNode expected, List<String> sortFields,
            boolean partial, Set<AcceptedDifference> accepted) {
        if (ids(expected).equals(ids(actual))
                || !sortValues(sortFields, expected).equals(sortValues(sortFields, actual))) {
            return expected;
        }
        accepted.add(AcceptedDifference.ORDER_OF_EQUAL_ROWS);
        return samePageOrder(expected, actual, partial);
    }

    /**
     * Puts the expected rows in the order of the actual ones. A row that a tie brought in from outside a
     * partial result is compared on its sort value alone; its content is covered by its own detail read.
     */
    private static ArrayNode samePageOrder(ArrayNode expected, ArrayNode actual, boolean partial) {
        ArrayNode ordered = expected.arrayNode();
        for (JsonNode row : actual) {
            ordered.add(StreamSupport.stream(expected.spliterator(), false)
                    .filter(candidate -> candidate.path("id").equals(row.path("id")))
                    .findFirst()
                    .orElseGet(() -> partial ? row : expected.objectNode()));
        }
        return ordered;
    }

    private static List<String> ids(ArrayNode products) {
        return StreamSupport.stream(products.spliterator(), false).map(row -> row.path("id").asText()).toList();
    }

    private static List<String> sortFields(JsonNode filters) {
        return switch (filters.path("collection").asText()) {
            case "best-sellers" -> List.of("soldCount", "rating");
            case "new-arrivals" -> List.of("createdAt");
            case "top-picks" -> List.of("rating", "soldCount");
            default -> switch (filters.path("sort").asText()) {
                case "price-low", "price-high" -> List.of("price");
                case "rating" -> List.of("rating", "reviewCount");
                case "popular" -> List.of("soldCount", "rating");
                default -> List.of("createdAt");
            };
        };
    }

    private static List<List<String>> sortValues(List<String> fields, ArrayNode products) {
        return StreamSupport.stream(products.spliterator(), false)
                .map(product -> fields.stream().map(field -> sortValue(product.path(field))).toList())
                .toList();
    }

    private static String sortValue(JsonNode value) {
        return value.isNumber() ? value.decimalValue().stripTrailingZeros().toPlainString() : value.asText();
    }

    private static ArrayNode products(JsonNode legacyProducts) {
        ArrayNode products = (ArrayNode) legacyProducts;
        products.forEach(product -> convertProduct((ObjectNode) product));
        return products;
    }

    private static void convertProduct(ObjectNode product) {
        convertId(product, "id", LegacyIds.PRODUCT);
        convertId(product, "sellerId", LegacyIds.STORE);
        convertId(product, "warehouseId", LegacyIds.WAREHOUSE);
        if (product.path("image").isTextual()) {
            product.put("image", photo(product.path("image").asText()));
        }
        ArrayNode images = product.arrayNode();
        product.path("images").forEach(image -> images.add(photo(image.asText())));
        product.set("images", images);
        product.path("variants").forEach(variant -> {
            String url = photo(variant.path("image").asText());
            ((ObjectNode) variant).put("image", url).put("imageUrl", url);
        });
    }

    private static void convertId(ObjectNode product, String field, int kind) {
        if (product.path(field).isTextual()) {
            product.put(field, LegacyIds.toUuid(product.path(field).asText(), kind).toString());
        }
    }

    /** An inline photo has no URL to compare with, so any URL is right; its bytes are compared by IMAGE reads. */
    private static String photo(String value) {
        return value.startsWith("data:") ? ANY_PHOTO_URL : value;
    }

    private static JsonNode expectedCategories(JsonNode legacyBody, Set<AcceptedDifference> accepted) {
        accepted.add(AcceptedDifference.CATEGORY_SHAPE);
        ObjectNode legacy = (ObjectNode) legacyBody;
        ArrayNode categories = withProducts(legacy.path("categories"), accepted);
        categories.forEach(category -> {
            ((ObjectNode) category).retain("name", "slug", "productCount", "subcategories");
            ((ObjectNode) category).set("subcategories", withProducts(category.path("subcategories"), accepted));
        });
        legacy.set("categories", categories);
        legacy.put("total", categories.size());
        return legacy;
    }

    private static ArrayNode withProducts(JsonNode nodes, Set<AcceptedDifference> accepted) {
        ArrayNode kept = ((ArrayNode) nodes).arrayNode();
        for (JsonNode node : nodes) {
            if (node.path("productCount").asLong() > 0) {
                kept.add(node);
            } else {
                accepted.add(AcceptedDifference.EMPTY_CATEGORIES);
            }
        }
        return kept;
    }

    private static void diff(String path, JsonNode expected, JsonNode actual, List<String> differences) {
        if (differences.size() >= MAX_DIFFERENCES) {
            return;
        }
        if (expected.isObject() && actual.isObject()) {
            Set<String> names = new TreeSet<>();
            expected.fieldNames().forEachRemaining(names::add);
            actual.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                if (!expected.has(name)) {
                    differences.add(path + "/" + name + ": not in the legacy answer");
                } else if (!actual.has(name)) {
                    differences.add(path + "/" + name + ": missing");
                } else {
                    diff(path + "/" + name, expected.get(name), actual.get(name), differences);
                }
            }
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
            return actual.isTextual() && MediaUrl.publicOrNull(actual.asText()) != null;
        }
        return expected.equals(actual);
    }

    private static void expect(String what, Object expected, Object actual, List<String> differences) {
        if (!expected.equals(actual)) {
            differences.add(what + ": expected " + expected + " but was " + actual);
        }
    }

    private static String shortened(JsonNode value) {
        String text = value.toString();
        return text.length() > 80 ? text.substring(0, 80) + "..." : text;
    }

    private JsonNode read(ShadowResponse response) {
        try {
            return json.readTree(response.body());
        } catch (IOException notJson) {
            throw new UncheckedIOException("The answer is not JSON", notJson);
        }
    }
}
