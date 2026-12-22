package dev.khmercraft.review.config;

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
public class ReviewConfiguration {

    private static final Duration INTERNAL_TIMEOUT = Duration.ofSeconds(2);

    @Bean
    Clock reviewClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator reviewIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    RestClient orderRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.review.order-service-uri:http://localhost:8088}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(shortTimeouts()).build();
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.review.store-service-uri:http://localhost:8085}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(shortTimeouts()).build();
    }

    @Bean
    RestClient catalogRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.review.catalog-service-uri:http://localhost:8084}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(shortTimeouts()).build();
    }

    private static JdkClientHttpRequestFactory shortTimeouts() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(INTERNAL_TIMEOUT)
                .build());
        factory.setReadTimeout(INTERNAL_TIMEOUT);
        return factory;
    }

    @Bean
    OpenAPI reviewOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Review Service")
                        .version("1.0.0")
                        .description("Verified-purchase product reviews, seller replies, flagging, and rating aggregates (§20.6)."));
    }
}
