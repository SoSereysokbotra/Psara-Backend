package dev.khmercraft.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.security.ServiceTokens;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The store figures admin-service composes (P12-T12): counts, month series and a filtered page of stores. */
class InternalAdminStoreIT extends StoreIntegrationTest {

    private static final ServiceTokens ADMIN_SIDE =
            new ServiceTokens("admin-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());

    @Test
    void statsCountStoresApplicationsAndMonthsInTheMarketZone() {
        silkStore();
        clayStore();
        // 17:30 UTC on 31 Oct is already 1 Nov in Phnom Penh.
        insertStore("late", "Late Store", "2026-10-31T17:30:00Z", UUID.randomUUID());
        insertStore("old", "Old Store", "2025-01-01T00:00:00Z", UUID.randomUUID());
        jdbc.update("INSERT INTO seller_applications (id, user_id, first_name, last_name, phone_number, province, "
                + "primary_category, status) VALUES (gen_random_uuid(), gen_random_uuid(), 'A', 'B', '012', 'PP', "
                + "'Silk', 'SUBMITTED'), (gen_random_uuid(), gen_random_uuid(), 'A', 'B', '012', 'PP', 'Silk', "
                + "'UNDER_REVIEW'), (gen_random_uuid(), gen_random_uuid(), 'A', 'B', '012', 'PP', 'Silk', 'APPROVED')");

        JsonNode stats = call(HttpMethod.GET,
                "/internal/admin/store-stats?since=2026-10-31T17:00:00Z&seriesFrom=2026-05-31T17:00:00Z", null,
                ADMIN_SIDE.mint("store-service")).getBody();

        long total = jdbc.queryForObject("SELECT count(*) FROM stores", Long.class);
        assertThat(stats.path("stores").asLong()).isEqualTo(total);
        assertThat(stats.path("onboarded").asLong()).isEqualTo(
                jdbc.queryForObject("SELECT count(*) FROM stores WHERE onboarding_status = 'COMPLETED'", Long.class));
        assertThat(stats.path("verified").asLong()).isEqualTo(
                jdbc.queryForObject("SELECT count(*) FROM stores WHERE verification_status = 'VERIFIED'", Long.class));
        assertThat(stats.path("pendingApplications").asLong()).isEqualTo(2);
        assertThat(stats.path("storesPerMonth").toString()).contains("\"month\":\"2026-11\"")
                .doesNotContain("2026-10").doesNotContain("2025-01");
        assertThat(stats.path("storesSince").asLong()).isEqualTo(
                jdbc.queryForObject("SELECT count(*) FROM stores WHERE created_at >= '2026-10-31T17:00:00Z'", Long.class));
    }

    @Test
    void searchFiltersByTextOwnerAndIdListsNewestFirst() {
        UUID ownerA = UUID.randomUUID();
        UUID first = insertStore("angkor-weaves", "Angkor Weaves", "2026-11-01T00:00:00Z", ownerA);
        UUID second = insertStore("mekong-clay", "Mekong Clay", "2026-11-02T00:00:00Z", UUID.randomUUID());
        UUID third = insertStore("pepper-house", "Pepper House", "2026-11-03T00:00:00Z", UUID.randomUUID());
        String token = ADMIN_SIDE.mint("store-service");

        JsonNode all = search(Map.of(), token).getBody();
        assertThat(all.path("total").asLong()).isEqualTo(3);
        assertThat(all.path("stores").findValuesAsText("slug"))
                .containsExactly("pepper-house", "mekong-clay", "angkor-weaves");
        JsonNode row = all.path("stores").get(2);
        assertThat(row.path("ownerId").asText()).isEqualTo(ownerA.toString());
        assertThat(row.path("onboardingStatus").asText()).isEqualTo("COMPLETED");
        assertThat(row.path("createdAt").asText()).startsWith("2026-11-01");

        assertThat(search(Map.of("q", "CLAY"), token).getBody().path("stores").findValuesAsText("slug"))
                .containsExactly("mekong-clay");
        assertThat(search(Map.of("q", "nobody", "ownerIds", List.of(ownerA)), token).getBody()
                .path("stores").findValuesAsText("slug")).containsExactly("angkor-weaves");
        assertThat(search(Map.of("q", "%"), token).getBody().path("total").asLong()).isZero();
        assertThat(search(Map.of("includeIds", List.of(first, third)), token).getBody()
                .path("stores").findValuesAsText("slug")).containsExactly("pepper-house", "angkor-weaves");
        assertThat(search(Map.of("includeIds", List.of()), token).getBody().path("total").asLong()).isZero();
        assertThat(search(Map.of("excludeIds", List.of(second)), token).getBody().path("total").asLong()).isEqualTo(2);

        Map<String, Object> paged = new HashMap<>();
        paged.put("page", 2);
        paged.put("limit", 2);
        JsonNode page2 = search(paged, token).getBody();
        assertThat(page2.path("total").asLong()).isEqualTo(3);
        assertThat(page2.path("stores").findValuesAsText("slug")).containsExactly("angkor-weaves");

        assertThat(search(Map.of("limit", 101), token).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(search(Map.of("page", 0), token).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(search(Map.of(), null).getStatusCode())
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    @Test
    void billingBucketsFollowTheLegacyRules() {
        UUID paying = billed("paying", "STANDARD", "now() + interval '30 days'");
        UUID expiring = billed("expiring", "PREMIUM", "now() + interval '3 days'");
        UUID lapsedPaid = billed("lapsed-paid", "PREMIUM", "now() - interval '1 day'");
        UUID lapsedStarter = billed("lapsed-starter", "STARTER", "now() - interval '40 days'");
        UUID free = billed("free", "STARTER", "NULL");
        String token = ADMIN_SIDE.mint("store-service");

        JsonNode billing = call(HttpMethod.GET,
                "/internal/admin/store-stats?since=2026-01-01T00:00:00Z&seriesFrom=2026-01-01T00:00:00Z", null, token)
                .getBody();
        assertThat(billing.path("billing").toString())
                .isEqualTo("{\"paying\":1,\"expiring\":1,\"lapsed\":2,\"free\":1,\"standard\":1,\"premium\":1}");
        assertThat(billing.path("expiringSoon").findValuesAsText("slug")).containsExactly("expiring");

        assertThat(ids(search(Map.of("billing", "paying"), token))).containsExactly(paying.toString());
        assertThat(ids(search(Map.of("billing", "expiring"), token))).containsExactly(expiring.toString());
        assertThat(ids(search(Map.of("billing", "lapsed"), token)))
                .containsExactlyInAnyOrder(lapsedPaid.toString(), lapsedStarter.toString());
        assertThat(ids(search(Map.of("billing", "free"), token))).containsExactly(free.toString());
        assertThat(search(Map.of("billing", "all"), token).getBody().path("total").asLong()).isEqualTo(5);
        assertThat(search(Map.of("billing", "gold"), token).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        JsonNode row = search(Map.of("billing", "expiring"), token).getBody().path("stores").get(0);
        assertThat(row.path("plan").asText()).isEqualTo("PREMIUM");
        assertThat(row.path("billingStatus").asText()).isEqualTo("expiring");
        assertThat(row.path("planExpiresAt").asText()).isNotBlank();
    }

    private UUID billed(String slug, String plan, String expiresAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO stores (id, user_id, store_name, slug, onboarding_status, subscription_plan, "
                + "plan_expires_at) VALUES (?, gen_random_uuid(), ?, ?, 'COMPLETED', ?, " + expiresAt + ")",
                id, slug, slug, plan);
        return id;
    }

    private static java.util.List<String> ids(ResponseEntity<JsonNode> page) {
        return page.getBody().path("stores").findValuesAsText("id");
    }

    private UUID insertStore(String slug, String name, String createdAt, UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO stores (id, user_id, store_name, slug, onboarding_status, created_at) "
                + "VALUES (?, ?, ?, ?, 'COMPLETED', ?::timestamptz)", id, owner, name, slug, createdAt);
        return id;
    }

    private ResponseEntity<JsonNode> search(Map<String, Object> body, String token) {
        return call(HttpMethod.POST, "/internal/admin/stores/search", body, token);
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set(ServiceTokens.HEADER, token);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }
}
