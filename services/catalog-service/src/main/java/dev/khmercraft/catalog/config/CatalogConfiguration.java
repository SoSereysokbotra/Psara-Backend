package dev.khmercraft.catalog.config;

import dev.khmercraft.common.domain.IdGenerator;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CatalogConfiguration {

    @Bean
    IdGenerator catalogIdGenerator() {
        return new IdGenerator();
    }

    @Bean
    OpenAPI catalogOpenApi() {
        return new OpenAPI().info(new Info()
                .title("KhmerCraft Catalog Service")
                .version("1.0.0")
                .description("""
                        Public product and category reads (spec §20.2). Legacy paths answer the legacy JSON with \
                        numeric money and the `{error:{code,message,details?}}` envelope; `/api/v1` answers string \
                        money with a currency and RFC 9457 problem+json with the same `code` (ADR-0019).
                        """));
    }
}
