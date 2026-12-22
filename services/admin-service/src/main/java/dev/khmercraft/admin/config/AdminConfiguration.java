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

/** The clients of the five services the admin screens read (2 s timeouts, §20.17), a clock and the API document. */
@Configuration
public class AdminConfiguration {

    private static final Duration UPSTREAM_TIMEOUT = Duration.ofSeconds(2);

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

    private static RestClient client(RestClient.Builder builder, String baseUrl) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(UPSTREAM_TIMEOUT)
                .build());
        factory.setReadTimeout(UPSTREAM_TIMEOUT);
        return builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Bean
    OpenAPI adminOpenApi() {
        return new OpenAPI()
                .info(new Info().title("Psara Admin Service").version("1.0.0")
                        .description("Back-office reads composed from the owning services (§20.13, P12-T12): the "
                                + "overview and the sellers list. Admin only."))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
}
