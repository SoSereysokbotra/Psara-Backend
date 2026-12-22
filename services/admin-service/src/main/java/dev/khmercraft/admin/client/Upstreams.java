package dev.khmercraft.admin.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.RequestOrigin;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The internal routes of auth, store, payment, promotion, catalog and payout that the admin screens compose (P12-T12)
 * and the settings commands they delegate (Q-125). Each call carries a service token (ADR-0025) and has a 2 s timeout
 * (payout 10 s: a settings change re-settles every unpaid ledger line); any failure is an
 * {@link UpstreamUnavailableException} naming the service, never its answer (A-16), except a command's {@code 422},
 * which is passed on with its field errors. Admin-service reads and writes no other schema (A-5).
 */
@Component
public class Upstreams {

    private static final Logger log = LoggerFactory.getLogger(Upstreams.class);

    private final RestClient authRestClient;
    private final RestClient storeRestClient;
    private final RestClient paymentRestClient;
    private final RestClient promotionRestClient;
    private final RestClient catalogRestClient;
    private final RestClient payoutRestClient;
    private final ServiceTokens serviceTokens;

    public Upstreams(RestClient authRestClient, RestClient storeRestClient, RestClient paymentRestClient,
            RestClient promotionRestClient, RestClient catalogRestClient, RestClient payoutRestClient,
            ServiceTokens serviceTokens) {
        this.authRestClient = authRestClient;
        this.storeRestClient = storeRestClient;
        this.paymentRestClient = paymentRestClient;
        this.promotionRestClient = promotionRestClient;
        this.catalogRestClient = catalogRestClient;
        this.payoutRestClient = payoutRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserStats(long sellerAccounts, long sellersSince, long suspendedSellers, long buyerAccounts,
            long buyersSince) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record User(UUID id, String name, String email, String role, String status, Instant createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Users(List<User> users) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserIds(List<UUID> ids) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MonthCount(String month, long count) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Billing(long paying, long expiring, long lapsed, long free, long standard, long premium) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Expiring(UUID storeId, String storeName, String slug, String plan, Instant expiresAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StoreStats(long stores, long storesSince, long onboarded, long verified, long pendingApplications,
            Billing billing, List<MonthCount> storesPerMonth, List<Expiring> expiringSoon) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Store(UUID id, String name, String slug, String category, String location, Instant createdAt,
            String onboardingStatus, String verificationStatus, UUID ownerId, String plan, Instant planExpiresAt,
            String billingStatus) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StorePage(List<Store> stores, long total) {
    }

    /** {@code includeIds} null means any store; an empty list means none. */
    public record StoreSearch(String q, List<UUID> ownerIds, List<UUID> includeIds, String billing, int page,
            int limit) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MonthRevenue(String month, BigDecimal total, long count) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SubscriptionStats(BigDecimal allTime, BigDecimal thisMonth, long pendingPayments,
            long failedThisMonth, List<MonthRevenue> perMonth, Map<String, BigDecimal> prices) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StorePayments(UUID storeId, BigDecimal totalPaid, long paidCount, Instant lastPaidAt,
            String lastAttemptStatus, Instant lastAttemptAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StoresPayments(List<StorePayments> stores, Map<String, BigDecimal> prices) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SlideStats(long pending, long live) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProductCount(UUID storeId, long count) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProductCounts(List<ProductCount> counts) {
    }

    /** payout-service's settings view (legacy numbers). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PayoutSettings(BigDecimal commissionRate, String payoutSchedule, int payoutWeekday, int holdDays,
            BigDecimal minimumPayout, Instant nextPayoutDate, Instant updatedAt) {
    }

    /** The body of payout's {@code PUT /internal/admin/payout-settings}; {@code null} keeps a value. */
    public record PayoutSettingsChange(UUID actorUserId, BigDecimal commissionRate, String payoutSchedule,
            Integer payoutWeekday, Integer holdDays, BigDecimal minimumPayout) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PlanPrices(Map<String, BigDecimal> planPrices) {
    }

    record PlanPricesChange(UUID actorUserId, Map<String, BigDecimal> planPrices) {
    }

    public UserStats userStats(Instant since) {
        return call("auth-service", () -> authRestClient.get()
                .uri(b -> b.path("/internal/admin/user-stats").queryParam("since", since).build())
                .header(ServiceTokens.HEADER, token("auth-service")).retrieve().body(UserStats.class));
    }

    /** At most 100 ids (§20.17). */
    public List<User> users(List<UUID> ids) {
        return call("auth-service", () -> authRestClient.post().uri("/internal/users/batch")
                .header(ServiceTokens.HEADER, token("auth-service")).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("ids", ids)).retrieve().body(Users.class)).users();
    }

    /** Accounts whose name or email contains {@code text}. */
    public List<UUID> userIdsMatching(String text) {
        return call("auth-service", () -> authRestClient.get()
                .uri(b -> b.path("/internal/users/ids").queryParam("q", "{q}").build(text))
                .header(ServiceTokens.HEADER, token("auth-service")).retrieve().body(UserIds.class)).ids();
    }

    public StoreStats storeStats(Instant since, Instant seriesFrom) {
        return call("store-service", () -> storeRestClient.get()
                .uri(b -> b.path("/internal/admin/store-stats").queryParam("since", since)
                        .queryParam("seriesFrom", seriesFrom).build())
                .header(ServiceTokens.HEADER, token("store-service")).retrieve().body(StoreStats.class));
    }

    public StorePage stores(StoreSearch search) {
        return call("store-service", () -> storeRestClient.post().uri("/internal/admin/stores/search")
                .header(ServiceTokens.HEADER, token("store-service")).contentType(MediaType.APPLICATION_JSON)
                .body(search).retrieve().body(StorePage.class));
    }

    public SubscriptionStats subscriptionStats(Instant since, Instant seriesFrom) {
        return call("payment-service", () -> paymentRestClient.get()
                .uri(b -> b.path("/internal/admin/subscription-stats").queryParam("since", since)
                        .queryParam("seriesFrom", seriesFrom).build())
                .header(ServiceTokens.HEADER, token("payment-service")).retrieve().body(SubscriptionStats.class));
    }

    /** At most 100 stores. */
    public StoresPayments storePayments(List<UUID> storeIds) {
        return call("payment-service", () -> paymentRestClient.post().uri("/internal/admin/subscription-stats/by-store")
                .header(ServiceTokens.HEADER, token("payment-service")).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeIds", storeIds)).retrieve().body(StoresPayments.class));
    }

    public SlideStats slideStats() {
        return call("promotion-service", () -> promotionRestClient.get().uri("/internal/admin/slide-stats")
                .header(ServiceTokens.HEADER, token("promotion-service")).retrieve().body(SlideStats.class));
    }

    /** At most 100 stores. */
    public List<ProductCount> productCounts(List<UUID> storeIds) {
        return call("catalog-service", () -> catalogRestClient.post().uri("/internal/admin/product-counts")
                .header(ServiceTokens.HEADER, token("catalog-service")).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeIds", storeIds)).retrieve().body(ProductCounts.class)).counts();
    }

    /** The account's email, or empty when auth-service knows no such user. */
    public Optional<String> userEmail(UUID userId) {
        try {
            User user = authRestClient.get().uri("/internal/users/{id}", userId)
                    .header(ServiceTokens.HEADER, token("auth-service")).retrieve().body(User.class);
            return Optional.ofNullable(user).map(User::email);
        } catch (HttpClientErrorException.NotFound unknown) {
            return Optional.empty();
        } catch (RestClientException failed) {
            log.warn("auth-service gave no usable answer: {}", failed.getClass().getSimpleName());
            throw new UpstreamUnavailableException("auth-service", failed);
        }
    }

    public PayoutSettings payoutSettings() {
        return call("payout-service", () -> payoutRestClient.get().uri("/internal/admin/payout-settings")
                .header(ServiceTokens.HEADER, token("payout-service")).retrieve().body(PayoutSettings.class));
    }

    /** Payout validates and audits the change; its {@code 422} is passed on. */
    public PayoutSettings updatePayoutSettings(PayoutSettingsChange change, RequestOrigin origin) {
        return command("payout-service", () -> payoutRestClient.put().uri("/internal/admin/payout-settings")
                .headers(headers -> forward(headers, "payout-service", origin))
                .contentType(MediaType.APPLICATION_JSON).body(change).retrieve().body(PayoutSettings.class));
    }

    public Map<String, BigDecimal> planPrices() {
        return call("payment-service", () -> paymentRestClient.get().uri("/internal/admin/plan-prices")
                .header(ServiceTokens.HEADER, token("payment-service")).retrieve().body(PlanPrices.class))
                .planPrices();
    }

    /** Payment validates and audits the change; its {@code 422} is passed on. */
    public Map<String, BigDecimal> updatePlanPrices(UUID actorUserId, Map<String, BigDecimal> prices,
            RequestOrigin origin) {
        return command("payment-service", () -> paymentRestClient.put().uri("/internal/admin/plan-prices")
                .headers(headers -> forward(headers, "payment-service", origin))
                .contentType(MediaType.APPLICATION_JSON).body(new PlanPricesChange(actorUserId, prices))
                .retrieve().body(PlanPrices.class)).planPrices();
    }

    /** The admin's address and user agent travel to the owner, which writes them into the audit row (Q-124). */
    private void forward(HttpHeaders headers, String audience, RequestOrigin origin) {
        headers.set(ServiceTokens.HEADER, token(audience));
        if (origin.ip() != null) {
            headers.set("X-Forwarded-For", origin.ip());
        }
        if (origin.userAgent() != null) {
            headers.set(HttpHeaders.USER_AGENT, origin.userAgent());
        }
    }

    private static <T> T command(String service, Supplier<T> request) {
        try {
            return call(service, request);
        } catch (UpstreamUnavailableException failed) {
            if (failed.getCause() instanceof HttpClientErrorException rejected
                    && rejected.getStatusCode().isSameCodeAs(HttpStatus.UNPROCESSABLE_ENTITY)) {
                throw invalid(rejected);
            }
            throw failed;
        }
    }

    /** The owner's legacy error body {@code {error:{message,details}}} as this service's own {@code 422}. */
    private static PlatformException invalid(HttpClientErrorException rejected) {
        JsonNode error = null;
        try {
            JsonNode body = rejected.getResponseBodyAs(JsonNode.class);
            error = body == null ? null : body.path("error");
        } catch (RuntimeException unreadable) {
            log.debug("unreadable 422 body: {}", unreadable.getClass().getSimpleName());
        }
        Map<String, String> details = new LinkedHashMap<>();
        if (error != null && error.path("details").isObject()) {
            error.path("details").fields().forEachRemaining(field -> details.put(field.getKey(), field.getValue().asText()));
        }
        String message = error == null || error.path("message").asText().isBlank()
                ? "Validation failed" : error.path("message").asText();
        return new PlatformException(ErrorCode.VALIDATION_ERROR, message, details);
    }

    private String token(String audience) {
        return serviceTokens.mint(audience);
    }

    private static <T> T call(String service, Supplier<T> request) {
        try {
            return Objects.requireNonNull(request.get(), "empty answer");
        } catch (RestClientException | NullPointerException failed) {
            log.warn("{} gave no usable answer: {}", service, failed.getClass().getSimpleName());
            throw new UpstreamUnavailableException(service, failed);
        }
    }
}
