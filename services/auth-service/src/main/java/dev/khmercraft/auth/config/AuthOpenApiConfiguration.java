package dev.khmercraft.auth.config;

import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The auth-service OpenAPI document (spec §20.14, API_CONTRACT_STRATEGY C-1/C-3/C-10).
 *
 * <p>Operations come from the controllers themselves; this bean only supplies the document-wide
 * facts a client must know: both path families are served, errors carry a stable {@code code}, and a
 * caller authenticates either with the {@code khmercraft_access} cookie it was given or with the
 * same JWT as an {@code Authorization: Bearer} header.
 */
@Configuration(proxyBeanMethods = false)
class AuthOpenApiConfiguration {

    @Bean
    OpenAPI authOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("KhmerCraft Auth Service")
                        .version("1.0.0")
                        .description("""
                                Authentication, profile, address book, wishlist and admin user \
                                management.

                                **Path families.** Every auth operation is served on its legacy path \
                                (`/auth/**`, `/api/auth/**`) and on the additive `/api/v1/auth/**` \
                                alias (C-1). The admin and address/wishlist operations likewise \
                                appear on their legacy path and their `/api/v1` alias.

                                **Sessions.** Login, verify-email and refresh set the httpOnly \
                                `khmercraft_access` (15 min) and `khmercraft_refresh` (7 days) \
                                cookies; the bodies of login/verify-email also echo the JWT under \
                                both `token` and `accessToken` (§19.6). Refuse to treat the cookie \
                                and the body token as different credentials — they are the same JWT.

                                **Errors.** The legacy envelope `{error:{code,message,details?}}` is \
                                used for `/auth/**` and `/api/**` except `/api/v1/**`, which answers \
                                RFC 9457 problem+json with the same `code` (ADR-0019). A `404` means \
                                missing *or* not owned; `403` means authenticated but wrong role \
                                (A-7); `422 VALIDATION_ERROR` lists field errors. Every code is \
                                stable and documented on its operation.
                                """))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("The access token returned by login/verify-email/refresh."))
                        .addSecuritySchemes("sessionCookie", new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE)
                                .name("khmercraft_access")
                                .description("httpOnly access-token cookie set by the session "
                                        + "endpoints.")));
    }

    /**
     * {@link CurrentUser} is resolved from the verified token, not sent by the client, so exposing it
     * as a query parameter would document an input the endpoint does not accept.
     */
    @Bean
    OperationCustomizer hideTokenResolvedArguments() {
        return (operation, handlerMethod) -> {
            Method method = handlerMethod.getMethod();
            Set<String> resolved = Arrays.stream(method.getParameters())
                    .filter(parameter -> CurrentUser.class.isAssignableFrom(parameter.getType()))
                    .map(java.lang.reflect.Parameter::getName)
                    .collect(Collectors.toSet());
            if (!resolved.isEmpty() && operation.getParameters() != null) {
                List<Parameter> remaining = operation.getParameters().stream()
                        .filter(parameter -> !resolved.contains(parameter.getName()))
                        .toList();
                operation.setParameters(remaining.isEmpty() ? null : remaining);
            }
            return operation;
        };
    }
}
