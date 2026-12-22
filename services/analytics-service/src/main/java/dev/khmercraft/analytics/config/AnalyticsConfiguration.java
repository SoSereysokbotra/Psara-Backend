package dev.khmercraft.analytics.config;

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

/** Clock, ids, the internal clients (§20.17, 2 s), the refresh and report schedules, OpenAPI. */
@Configuration
@EnableScheduling
public class AnalyticsConfiguration {

    private static final Duration INTERNAL_TIMEOUT = Duration.ofSeconds(2);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator idGenerator(Clock clock) {
        return new IdGenerator(clock);
    }

    @Bean
    RestClient orderRestClient(RestClient.Builder builder,
            @Value("${khmercraft.analytics.order-service-uri:http://localhost:8087}") String baseUrl) {
        return builder.clone().baseUrl(baseUrl).requestFactory(timeouts()).build();
    }

    @Bean
    RestClient storeRestClient(RestClient.Builder builder,
            @Value("${khmercraft.analytics.store-service-uri:http://localhost:8085}") String baseUrl) {
        return builder.clone().baseUrl(baseUrl).requestFactory(timeouts()).build();
    }

    private static JdkClientHttpRequestFactory timeouts() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(INTERNAL_TIMEOUT)
                .build());
        factory.setReadTimeout(INTERNAL_TIMEOUT);
        return factory;
    }

    @Bean
    OpenAPI analyticsOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Analytics Service")
                        .version("1.0.0")
                        .description("Seller sales reports and dashboard, admin analytics and report exports (§5.15, "
                                + "§20.7, §20.13, §20.16, features 43, 55, 66). Facts are built from events."));
    }
}
