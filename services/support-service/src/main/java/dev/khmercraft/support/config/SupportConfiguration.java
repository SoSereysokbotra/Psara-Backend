package dev.khmercraft.support.config;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.support.domain.CaseNumbers;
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
public class SupportConfiguration {

    /** §20.17: every internal call has a 2 s timeout. */
    private static final Duration INTERNAL_TIMEOUT = Duration.ofSeconds(2);

    @Bean
    Clock supportClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator supportIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    CaseNumbers caseNumbers(Clock clock) {
        return new CaseNumbers(clock);
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.support.store-service-uri:http://localhost:8085}") String baseUrl) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(INTERNAL_TIMEOUT)
                .build());
        factory.setReadTimeout(INTERNAL_TIMEOUT);
        return builder.baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Bean
    OpenAPI supportOpenApi() {
        return new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Support Service")
                        .version("1.0.0")
                        .description("Seller and buyer support cases, their message threads and the admin case queue "
                                + "(§5.11, §20.11, feature 67)."));
    }
}
