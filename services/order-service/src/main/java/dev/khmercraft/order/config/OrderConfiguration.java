package dev.khmercraft.order.config;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.order.domain.OrderNumberGenerator;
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
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

@Configuration
@EnableScheduling
public class OrderConfiguration {

    private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(500);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    @Bean
    Clock orderClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator orderIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    OrderNumberGenerator orderNumberGenerator(Clock orderClock) {
        return new OrderNumberGenerator(orderClock);
    }

    @Bean
    RestClient catalogRestClient(
            RestClient.Builder builder, @Value("${khmercraft.order.catalog-uri}") String baseUrl) {
        return restClient(builder, baseUrl);
    }

    @Bean
    RestClient cartRestClient(
            RestClient.Builder builder, @Value("${khmercraft.order.cart-uri}") String baseUrl) {
        return restClient(builder, baseUrl);
    }

    @Bean
    RestClient paymentRestClient(
            RestClient.Builder builder, @Value("${khmercraft.order.payment-uri}") String baseUrl) {
        return restClient(builder, baseUrl);
    }

    @Bean
    RestClient storeRestClient(
            RestClient.Builder builder, @Value("${khmercraft.order.store-uri}") String baseUrl) {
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
    OpenAPI orderOpenApi() {
        return new OpenAPI()
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Order Service")
                        .version("1.0.0")
                        .description("Checkout saga, order lifecycle, buyer/seller/admin order views, and internal hooks."));
    }
}
