package dev.khmercraft.share.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** The catalog and store clients (2 s timeouts, as every internal call) and the API document. */
@Configuration
public class ShareConfiguration {

    private static final Duration UPSTREAM_TIMEOUT = Duration.ofSeconds(2);

    @Bean
    RestClient catalogRestClient(RestClient.Builder builder,
            @Value("${khmercraft.share.catalog-service-uri:http://localhost:8084}") String baseUrl) {
        return builder.clone().baseUrl(baseUrl).requestFactory(timeouts()).build();
    }

    @Bean
    RestClient storeRestClient(RestClient.Builder builder,
            @Value("${khmercraft.share.store-service-uri:http://localhost:8085}") String baseUrl) {
        return builder.clone().baseUrl(baseUrl).requestFactory(timeouts()).build();
    }

    private static JdkClientHttpRequestFactory timeouts() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(UPSTREAM_TIMEOUT)
                .build());
        factory.setReadTimeout(UPSTREAM_TIMEOUT);
        return factory;
    }

    @Bean
    OpenAPI shareOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Psara Share Service")
                .version("1.0.0")
                .description("Public Open Graph preview pages for products and stores (§5.16, §20.14). Answers HTML, "
                        + "never JSON; a missing, archived or unfinished item is one generic 404 page."));
    }
}
