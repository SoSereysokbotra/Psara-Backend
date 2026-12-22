package dev.khmercraft.notification.config;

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

/** Shared beans: clock, ids, the internal clients (§20.17, 2 s), the dispatcher and stream schedules, OpenAPI. */
@Configuration
@EnableScheduling
public class NotificationConfiguration {

    /** §20.17: every internal call has a 2 s timeout. */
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
    RestClient authRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.notification.auth-service-uri:http://localhost:8082}") String baseUrl) {
        return builder.clone().baseUrl(baseUrl).requestFactory(timeouts()).build();
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.notification.store-service-uri:http://localhost:8085}") String baseUrl) {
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
    OpenAPI notificationOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Notification Service")
                        .version("1.0.0")
                        .description("In-app notifications, their SSE stream and the legacy seller feed (§5.10, §20.16, "
                                + "feature 74). Email is sent from events and has no public endpoint."));
    }
}
