package dev.khmercraft.catalog.config;

import dev.khmercraft.common.domain.IdGenerator;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class CatalogConfiguration {

    @Bean
    IdGenerator catalogIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.catalog.store-service-uri:http://localhost:8085}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(shortTimeouts()).build();
    }

    @Bean
    RestClient mediaRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.catalog.media-service-uri:http://localhost:8087}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(shortTimeouts()).build();
    }

    @Bean
    RestClient orderRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.catalog.order-service-uri:http://localhost:8088}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(shortTimeouts()).build();
    }

    private static SimpleClientHttpRequestFactory shortTimeouts() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return factory;
    }

    @Bean
    OpenAPI catalogOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Catalog Service")
                        .version("1.0.0")
                        .description("""
                                Catalog reads and writes (spec §20.2, §20.16). Legacy paths answer the legacy JSON \
                                with numeric money and the `{error:{code,message,details?}}` envelope; `/api/v1` \
                                answers string money with a currency and RFC 9457 problem+json with the same `code` \
                                (ADR-0019).
                                """));
    }
}
