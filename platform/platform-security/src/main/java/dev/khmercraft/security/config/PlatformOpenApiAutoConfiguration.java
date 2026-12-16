package dev.khmercraft.security.config;

import dev.khmercraft.security.openapi.ErrorResponseDocumentation;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;

/** Contract details that every service's exported OpenAPI document shares. */
@AutoConfiguration
@ConditionalOnClass(OpenApiCustomizer.class)
public class PlatformOpenApiAutoConfiguration {

    @Bean
    OpenApiCustomizer errorResponseDocumentation() {
        return new ErrorResponseDocumentation();
    }
}
