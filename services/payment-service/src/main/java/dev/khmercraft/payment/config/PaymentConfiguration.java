package dev.khmercraft.payment.config;

import dev.khmercraft.common.domain.IdGenerator;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(PaywayProperties.class)
public class PaymentConfiguration {

    private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(1000);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    Clock paymentClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator paymentIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    RestClient paywayRestClient(RestClient.Builder builder, PaywayProperties properties) {
        return restClient(builder, properties.baseUrl());
    }

    @Bean
    RestClient orderRestClient(
            RestClient.Builder builder, @Value("${khmercraft.payment.order-uri}") String baseUrl) {
        return restClient(builder, baseUrl);
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder, @Value("${khmercraft.payment.store-uri}") String baseUrl) {
        return restClient(builder, baseUrl);
    }

    private static RestClient restClient(RestClient.Builder builder, String baseUrl) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT)
                .build());
        requests.setReadTimeout(READ_TIMEOUT);
        return builder.baseUrl(baseUrl).requestFactory(requests).build();
    }

    @Bean
    OpenAPI paymentOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new io.swagger.v3.oas.models.security.SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Payment Service")
                        .version("1.0.0")
                        .description("ABA PayWay KHQR checkout, idempotent settlement, refunds, and seller subscriptions."));
    }
}
