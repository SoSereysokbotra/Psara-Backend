package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.gateway.config.RouteTable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.test.context.TestPropertySource;

/**
 * P13-T6 (Q-131): with the docs on, the gateway serves every service's committed contract unchanged and lists them
 * for Swagger UI; an unknown service is {@code 404}. Off by default: {@code WebsiteRoutesDisabledIT} shows the paths then reach legacy.
 */
@TestPropertySource(properties = "khmercraft.gateway.api-docs.enabled=true")
class ApiDocsIT extends GatewayTestSupport {

    @Test
    void theListNamesEveryServiceInOrder() {
        Map<String, List<Map<String, String>>> config = clientFrom("127.0.0.1").get()
                .uri("/v3/api-docs/swagger-config")
                .exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, List<Map<String, String>>>>() { })
                .returnResult().getResponseBody();

        List<String> services = RouteTable.load().pathsByService().keySet().stream().toList();
        assertThat(config.get("urls")).extracting(url -> url.get("name")).containsExactlyElementsOf(services);
        assertThat(config.get("urls")).first()
                .isEqualTo(Map.of("name", "admin-service", "url", "/v3/api-docs/admin-service"));
    }

    @Test
    void eachContractIsServedAsCommitted() throws IOException {
        byte[] committed = Files.readAllBytes(Path.of("../../contracts/openapi/auth-service.yaml"));

        byte[] served = clientFrom("127.0.0.1").get().uri("/v3/api-docs/auth-service")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType("application/yaml")
                .expectBody().returnResult().getResponseBody();

        assertThat(served).isEqualTo(committed);
    }

    @Test
    void anUnknownServiceIsNotFound() {
        clientFrom("127.0.0.1").get().uri("/v3/api-docs/legacy").exchange().expectStatus().isNotFound();
    }
}
