package dev.khmercraft.payout.config;

import dev.khmercraft.common.domain.IdGenerator;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class PayoutConfiguration {

    private static final Duration INTERNAL_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration MEDIA_TIMEOUT = Duration.ofSeconds(15);

    @Bean
    Clock payoutClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator payoutIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    RestClient orderRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.payout.order-service-uri:http://localhost:8087}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(INTERNAL_TIMEOUT)).build();
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.payout.store-service-uri:http://localhost:8085}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(INTERNAL_TIMEOUT)).build();
    }

    /** Uploads of up to 5 MB are decoded and stored by media-service, so it gets a longer timeout. */
    @Bean
    RestClient mediaRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.payout.media-service-uri:http://localhost:8089}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(MEDIA_TIMEOUT)).build();
    }

    private static JdkClientHttpRequestFactory timeouts(Duration timeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(INTERNAL_TIMEOUT)
                .build());
        factory.setReadTimeout(timeout);
        return factory;
    }

    @Bean
    OpenAPI payoutOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Payout Service")
                        .version("1.0.0")
                        .description("Seller payables ledger, payout accounts, and admin payouts (§5.7, §20.12)."));
    }
}
