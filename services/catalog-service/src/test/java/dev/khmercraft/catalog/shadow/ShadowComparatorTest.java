package dev.khmercraft.catalog.shadow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.khmercraft.catalog.migration.LegacyIds;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShadowComparatorTest {

    private static final String A = "6b216f3f9c33a149b1c42d01";
    private static final String B = "6b216f3f9c33a149b1c42d02";
    private static final ShadowCase LIST = ShadowCase.same(ShadowCase.Kind.LIST, "/api/products");

    private final ObjectMapper json = new ObjectMapper();
    private final ShadowComparator comparator = new ShadowComparator(json, Set.of("hidden"));

    @Test
    void equalRowsInAnotherOrderAgreeAndAreCounted() {
        var result = comparator.compare(LIST,
                list(legacy(A, "a", 42, "same"), legacy(B, "b", 42, "same")),
                list(catalog(B, "b", "42.00", "same"), catalog(A, "a", "42.00", "same")));

        assertThat(result.differences()).isEmpty();
        assertThat(result.accepted()).containsExactly(AcceptedDifference.ORDER_OF_EQUAL_ROWS);
    }

    @Test
    void aWrongOrderIsAMismatch() {
        var result = comparator.compare(LIST,
                list(legacy(A, "a", 42, "2026-02"), legacy(B, "b", 42, "2026-01")),
                list(catalog(B, "b", "42.00", "2026-01"), catalog(A, "a", "42.00", "2026-02")));

        assertThat(result.matches()).isFalse();
    }

    @Test
    void aValueAMissingFieldAnExtraFieldAndAnotherStatusAreMismatches() {
        ShadowResponse legacy = list(legacy(A, "a", 42, "same"));
        assertThat(comparator.compare(LIST, legacy, list(catalog(A, "a", "42.01", "same"))).differences())
                .containsExactly("/products/0/price: expected 42 but was 42.01");

        ObjectNode missing = catalog(A, "a", "42.00", "same");
        missing.remove("slug");
        assertThat(comparator.compare(LIST, legacy, list(missing)).differences()).contains("/products/0/slug: missing");

        ObjectNode extra = catalog(A, "a", "42.00", "same").put("secret", 1);
        assertThat(comparator.compare(LIST, legacy, list(extra)).differences())
                .containsExactly("/products/0/secret: not in the legacy answer");

        assertThat(comparator.compare(LIST, legacy, answer(500, json.createObjectNode())).differences())
                .containsExactly("status: expected 200 but was 500");
    }

    @Test
    void anotherIdIsAMismatch() {
        assertThat(comparator.compare(LIST, list(legacy(A, "a", 42, "same")), list(catalog(B, "a", "42.00", "same")))
                .matches()).isFalse();
    }

    @Test
    void anUnpublishedProductMustBeHidden() {
        ShadowCase hidden = ShadowCase.same(ShadowCase.Kind.DETAIL, "/api/products/hidden");
        ShadowResponse shown = answer(200, json.createObjectNode());
        assertThat(comparator.compare(hidden, shown, answer(404, json.createObjectNode())).matches()).isTrue();
        assertThat(comparator.compare(hidden, shown, shown).matches()).isFalse();
    }

    @Test
    void errorsAgreeOnStatusCodeAndMessage() {
        ShadowResponse expected = error("VALIDATION_ERROR", "Invalid product filters");
        assertThat(comparator.compare(LIST, expected, expected).matches()).isTrue();
        assertThat(comparator.compare(LIST, expected, error("OTHER", "Invalid product filters")).matches()).isFalse();
    }

    @Test
    void photosAreComparedByteForByte() {
        ShadowCase image = ShadowCase.same(ShadowCase.Kind.IMAGE, "/api/products/a/image");
        ShadowResponse photo = new ShadowResponse(200, new byte[] {1, 2});
        assertThat(comparator.compare(image, photo, new ShadowResponse(200, new byte[] {1, 2})).matches()).isTrue();
        assertThat(comparator.compare(image, photo, new ShadowResponse(200, new byte[] {1, 3})).matches()).isFalse();
    }

    private ObjectNode legacy(String id, String slug, int price, String createdAt) {
        ObjectNode product = json.createObjectNode()
                .put("id", id).put("slug", slug).put("price", price).put("createdAt", createdAt);
        product.putArray("images");
        return product;
    }

    private ObjectNode catalog(String id, String slug, String price, String createdAt) {
        ObjectNode product = json.createObjectNode()
                .put("id", LegacyIds.toUuid(id, LegacyIds.PRODUCT).toString())
                .put("slug", slug)
                .put("price", new java.math.BigDecimal(price))
                .put("createdAt", createdAt);
        product.putArray("images");
        return product;
    }

    private ShadowResponse list(ObjectNode... products) {
        ObjectNode body = json.createObjectNode().put("total", products.length);
        body.putArray("products").addAll(java.util.List.of(products));
        body.putObject("appliedFilters").put("sort", "newest");
        return answer(200, body);
    }

    private ShadowResponse error(String code, String message) {
        ObjectNode body = json.createObjectNode();
        body.putObject("error").put("code", code).put("message", message);
        return answer(422, body);
    }

    private static ShadowResponse answer(int status, ObjectNode body) {
        return new ShadowResponse(status, body.toString().getBytes(StandardCharsets.UTF_8));
    }
}
