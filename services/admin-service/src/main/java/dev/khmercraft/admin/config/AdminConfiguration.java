package dev.khmercraft.admin.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The clients of the six services the admin screens read or command (2 s timeouts, §20.17; payout 10 s), a clock
 * and the API document.
 */
@Configuration
public class AdminConfiguration {

    private static final Duration UPSTREAM_TIMEOUT = Duration.ofSeconds(2);
    /** A payout settings change re-settles every unpaid ledger line in one transaction (P9-T11). */
    private static final Duration PAYOUT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    Clock adminClock() {
        return Clock.systemUTC();
    }

    /** The overview asks its four services at the same time, so its answer waits for the slowest, not the sum. */
    @Bean(destroyMethod = "close")
    ExecutorService adminUpstreamExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    RestClient authRestClient(RestClient.Builder builder, @Value("${khmercraft.admin.auth-service-uri}") String uri) {
        return client(builder, uri);
    }

    @Bean
    RestClient catalogRestClient(RestClient.Builder builder,
            @Value("${khmercraft.admin.catalog-service-uri}") String uri) {
        return client(builder, uri);
    }

    @Bean
    RestClient storeRestClient(RestClient.Builder builder, @Value("${khmercraft.admin.store-service-uri}") String uri) {
        return client(builder, uri);
    }

    @Bean
    RestClient paymentRestClient(RestClient.Builder builder,
            @Value("${khmercraft.admin.payment-service-uri}") String uri) {
        return client(builder, uri);
    }

    @Bean
    RestClient promotionRestClient(RestClient.Builder builder,
            @Value("${khmercraft.admin.promotion-service-uri}") String uri) {
        return client(builder, uri);
    }

    @Bean
    RestClient payoutRestClient(RestClient.Builder builder,
            @Value("${khmercraft.admin.payout-service-uri}") String uri) {
        return client(builder, uri, PAYOUT_TIMEOUT);
    }

    private static RestClient client(RestClient.Builder builder, String baseUrl) {
        return client(builder, baseUrl, UPSTREAM_TIMEOUT);
    }

    private static RestClient client(RestClient.Builder builder, String baseUrl, Duration readTimeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(UPSTREAM_TIMEOUT)
                .build());
        factory.setReadTimeout(readTimeout);
        return builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Bean
    OpenAPI adminOpenApi() {
        return new OpenAPI()
                .info(new Info().title("Psara Admin Service").version("1.0.0")
                        .description("Back-office reads composed from the owning services and the platform "
                                + "settings they own (§20.13, P12-T12): the overview, the sellers list and the "
                                + "settings. Admin only."))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
}
