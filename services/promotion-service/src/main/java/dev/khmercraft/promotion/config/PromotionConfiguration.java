package dev.khmercraft.promotion.config;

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
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

@Configuration
@EnableScheduling
public class PromotionConfiguration {

    private static final Duration INTERNAL_TIMEOUT = Duration.ofSeconds(2);
    /** payment-service calls PayWay before it answers. */
    private static final Duration PAYMENT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration MEDIA_TIMEOUT = Duration.ofSeconds(15);

    @Bean
    Clock promotionClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator promotionIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.promotion.store-service-uri:http://localhost:8085}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(INTERNAL_TIMEOUT)).build();
    }

    @Bean
    RestClient paymentRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.promotion.payment-service-uri:http://localhost:8088}") String baseUrl) {
        return builder.baseUrl(baseUrl).requestFactory(timeouts(PAYMENT_TIMEOUT)).build();
    }

    /** Uploads of up to 5 MB are decoded and stored by media-service, so it gets a longer timeout. */
    @Bean
    RestClient mediaRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.promotion.media-service-uri:http://localhost:8089}") String baseUrl) {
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
    OpenAPI promotionOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Promotion Service")
                        .version("1.0.0")
                        .description("Homepage campaigns and slides, slide payment, and seller discount codes "
                                + "(§5.8, §20.9)."));
    }
}
