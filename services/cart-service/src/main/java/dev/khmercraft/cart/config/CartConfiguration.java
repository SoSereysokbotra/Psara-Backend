package dev.khmercraft.cart.config;

import dev.khmercraft.common.domain.IdGenerator;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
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
public class CartConfiguration {

    private static final Duration CATALOG_CONNECT_TIMEOUT = Duration.ofMillis(500);
    private static final Duration CATALOG_READ_TIMEOUT = Duration.ofSeconds(2);

    @Bean
    Clock cartClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator cartIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    RestClient catalogRestClient(
            RestClient.Builder builder, @Value("${khmercraft.cart.catalog.base-url}") String baseUrl) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CATALOG_CONNECT_TIMEOUT)
                .build());
        requests.setReadTimeout(CATALOG_READ_TIMEOUT);
        return builder.baseUrl(baseUrl).requestFactory(requests).build();
    }

    @Bean
    OpenAPI cartOpenApi() {
        return new OpenAPI()
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("KhmerCraft Cart Service")
                        .version("1.0.0")
                        .description("Server-side cart; all prices are read from catalog-service for each request."));
    }
}
