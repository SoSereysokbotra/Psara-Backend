package dev.khmercraft.pos.config;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.pos.domain.PosNumbers;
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
public class PosConfiguration {

    /** §20.17: every internal call has a 2 s timeout. */
    private static final Duration INTERNAL_TIMEOUT = Duration.ofSeconds(2);
    /** payment-service may call PayWay before it answers. */
    private static final Duration PAYMENT_TIMEOUT = Duration.ofSeconds(10);

    @Bean
    Clock posClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator posIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    PosNumbers posNumbers(Clock clock) {
        return new PosNumbers(clock);
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.pos.store-service-uri:http://localhost:8085}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(INTERNAL_TIMEOUT)).build();
    }

    @Bean
    RestClient catalogRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.pos.catalog-service-uri:http://localhost:8084}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(INTERNAL_TIMEOUT)).build();
    }

    @Bean
    RestClient paymentRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.pos.payment-service-uri:http://localhost:8088}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(PAYMENT_TIMEOUT)).build();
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
    OpenAPI posOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara POS Service")
                        .version("1.0.0")
                        .description("In-store registers, shifts, cash drawer, sales, refunds, voids, reports and "
                                + "KHQR (§5.12, §20.10)."));
    }
}
