package dev.khmercraft.gateway.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The public paths each service owns (spec §20.15, P13-T1), read from {@code gateway-routes.yml}. That file is
 * generated from the committed OpenAPI contracts by {@code GatewayRouteTableTest}, which fails when the two differ,
 * so a new endpoint cannot be left on the legacy upstream by accident. Paths are exact, with one-segment
 * {@code {variables}}: no two services claim a path that could match the same request, so the order of the routes
 * does not matter, and the families split across services ({@code /api/sellers/**}, {@code /api/admin/**},
 * {@code /api/products/{id}/reviews}) need no rewrite rules.
 */
public final class RouteTable {

    public static final String RESOURCE = "gateway-routes.yml";

    private final Map<String, List<String>> pathsByService;

    private RouteTable(Map<String, List<String>> pathsByService) {
        this.pathsByService = pathsByService;
    }

    public static RouteTable load() {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            return parse(in);
        } catch (IOException missing) {
            throw new IllegalStateException("Could not read " + RESOURCE, missing);
        }
    }

    static RouteTable parse(InputStream in) {
        Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
        if (!(loaded instanceof Map<?, ?> raw)) {
            throw new IllegalStateException(RESOURCE + " must map each service to its paths");
        }
        Map<String, List<String>> table = new TreeMap<>();
        raw.forEach((service, paths) -> {
            if (!(paths instanceof List<?> list)) {
                throw new IllegalStateException(RESOURCE + ": " + service + " must list its paths");
            }
            List<String> copy = new ArrayList<>();
            list.forEach(path -> copy.add(String.valueOf(path)));
            table.put(String.valueOf(service), List.copyOf(copy));
        });
        return new RouteTable(Collections.unmodifiableMap(table));
    }

    /** Service name (as in {@code contracts/openapi/<service>.yaml}) to its paths, services in name order. */
    public Map<String, List<String>> pathsByService() {
        return pathsByService;
    }
}
