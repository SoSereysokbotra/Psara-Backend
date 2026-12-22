package dev.khmercraft.gateway.docs;

import dev.khmercraft.gateway.config.RouteTable;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

/**
 * Aggregated API docs (P13-T6, spec §10.12): the gateway serves every service's committed contract
 * ({@code contracts/openapi/<service>.yaml}, copied into the jar at build time) at {@code /v3/api-docs/<service>},
 * and at {@code /v3/api-docs/swagger-config} the list of them in the shape Swagger UI's {@code configUrl} reads.
 * Non-production only (spec §20.14): the beans exist only with {@code GATEWAY_API_DOCS_ENABLED=true}; otherwise the
 * paths go to the legacy upstream like any undeclared path. The services' own {@code /v3/api-docs} and Swagger UI
 * are never routed by the gateway.
 * TODO(decision): committed contracts instead of the live documents, and no UI bundled. See Q-131 in
 * docs/decisions/open-questions.md.
 */
@Configuration
@ConditionalOnProperty(prefix = "khmercraft.gateway.api-docs", name = "enabled", havingValue = "true")
public class ApiDocsConfiguration {

    static final String PREFIX = "/v3/api-docs/";
    private static final MediaType YAML = MediaType.parseMediaType("application/yaml");

    @Bean
    RouterFunction<ServerResponse> apiDocsRoutes() {
        Map<String, byte[]> contracts = contracts(RouteTable.load().pathsByService().keySet().stream().toList());
        List<Map<String, String>> urls = contracts.keySet().stream()
                .map(service -> Map.of("name", service, "url", PREFIX + service))
                .toList();
        Map<String, Object> config = Map.of("urls", urls);
        return RouterFunctions.route()
                .GET(PREFIX + "swagger-config", request -> ServerResponse.ok()
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(config))
                .GET(PREFIX + "{service}", request -> {
                    byte[] contract = contracts.get(request.pathVariable("service"));
                    return contract == null
                            ? ServerResponse.notFound().build()
                            : ServerResponse.ok().contentType(YAML).bodyValue(contract);
                })
                .build();
    }

    /** Every service in the route table must have its contract in the jar, or startup fails. */
    static Map<String, byte[]> contracts(List<String> services) {
        Map<String, byte[]> contracts = new LinkedHashMap<>();
        for (String service : services) {
            try (InputStream in = new ClassPathResource("openapi/" + service + ".yaml").getInputStream()) {
                contracts.put(service, in.readAllBytes());
            } catch (IOException missing) {
                throw new IllegalStateException("No contract for " + service + " in the gateway jar", missing);
            }
        }
        return Collections.unmodifiableMap(contracts);
    }
}
