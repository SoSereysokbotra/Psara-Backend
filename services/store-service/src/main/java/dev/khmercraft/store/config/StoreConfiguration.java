package dev.khmercraft.store.config;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.store.event.ReviewAggregateUpdatedConsumer;
import dev.khmercraft.store.event.SellerRegisteredConsumer;
import dev.khmercraft.store.event.SubscriptionPaidConsumer;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.amqp.core.Declarables;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class StoreConfiguration {

    /** §20.17 gives an internal call two seconds. */
    private static final Duration INTERNAL_CALL_TIMEOUT = Duration.ofSeconds(2);

    @Bean
    Clock storeClock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator storeIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    Declarables sellerRegisteredQueue() {
        return EventTopology.consumerQueue(
                SellerRegisteredConsumer.CONSUMER_GROUP, SellerRegisteredConsumer.EVENT_TYPE);
    }

    @Bean
    Declarables storeReviewAggregateQueue() {
        return EventTopology.consumerQueue(
                ReviewAggregateUpdatedConsumer.CONSUMER_GROUP, ReviewAggregateUpdatedConsumer.EVENT_TYPE);
    }

    @Bean
    Declarables storeSubscriptionPaidQueue() {
        return EventTopology.consumerQueue(
                SubscriptionPaidConsumer.CONSUMER_GROUP, SubscriptionPaidConsumer.EVENT_TYPE);
    }

    /** HTTP/1.1, because the JDK client otherwise asks every plain-text server for an HTTP/2 upgrade. */
    @Bean
    RestClient catalogRestClient(
            RestClient.Builder builder, @Value("${khmercraft.store.catalog.base-url}") String baseUrl) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(INTERNAL_CALL_TIMEOUT)
                .build());
        requests.setReadTimeout(INTERNAL_CALL_TIMEOUT);
        return builder.baseUrl(baseUrl).requestFactory(requests).build();
    }

    @Bean
    RestClient authRestClient(
            RestClient.Builder builder,
            @Value("${khmercraft.store.auth.base-url:http://localhost:8082}") String baseUrl) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(INTERNAL_CALL_TIMEOUT)
                .build());
        requests.setReadTimeout(INTERNAL_CALL_TIMEOUT);
        return builder.baseUrl(baseUrl).requestFactory(requests).build();
    }

    @Bean
    OpenAPI storeOpenApi() {
        return new OpenAPI()
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("RS256 access token of auth-service; the khmercraft_access cookie works too.")))
                .info(new Info()
                        .title("Psara Store Service")
                        .version("1.0.0")
                        .description("""
                                Store directory, storefronts and the owner's view (spec §20.7, §20.8). Legacy paths \
                                answer the legacy JSON with numeric money and the `{error:{code,message,details?}}` envelope; \
                                `/api/v1` answers string money with a currency and RFC 9457 problem+json with the same \
                                `code` (ADR-0019).
                                """));
    }
}
