package dev.khmercraft.gateway.filter;

import dev.khmercraft.gateway.config.DeprecationProperties;
import dev.khmercraft.gateway.config.RouteTable;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

/**
 * Marks responses on legacy paths as deprecated (P13-T11, C-11): {@code Deprecation: @<epoch seconds>} (RFC 9745)
 * and {@code Sunset: <HTTP-date>} (RFC 8594). A legacy path is one of the contract paths outside {@code /api/v1}
 * whose {@code /api/v1} twin is also in a contract ({@code /api/x} has {@code /api/v1/x}, {@code /auth/x} has
 * {@code /api/v1/auth/x}); a path with no such twin keeps no header, since there is nothing to move to. The headers
 * are added whichever upstream answers.
 * TODO(decision): which paths are marked and when. See Q-130 in docs/decisions/open-questions.md.
 */
@Component
public class LegacyDeprecationFilter implements GlobalFilter, Ordered {

    private static final String V1 = "/api/v1";

    private final DeprecationProperties properties;
    private final List<PathPattern> legacyPaths;

    public LegacyDeprecationFilter(DeprecationProperties properties) {
        this.properties = properties;
        this.legacyPaths = properties.enabled() ? legacyPaths(RouteTable.load()) : List.of();
    }

    @Override
    public int getOrder() {
        return -50;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (properties.enabled() && isLegacy(exchange.getRequest().getPath().pathWithinApplication())) {
            exchange.getResponse().beforeCommit(() -> {
                HttpHeaders headers = exchange.getResponse().getHeaders();
                headers.set("Deprecation", "@" + properties.deprecatedAt().getEpochSecond());
                headers.setDate("Sunset", properties.sunset().toEpochMilli());
                return Mono.empty();
            });
        }
        return chain.filter(exchange);
    }

    private boolean isLegacy(PathContainer path) {
        for (PathPattern pattern : legacyPaths) {
            if (pattern.matches(path)) {
                return true;
            }
        }
        return false;
    }

    static List<PathPattern> legacyPaths(RouteTable table) {
        Set<String> all = table.pathsByService().values().stream()
                .flatMap(List::stream)
                .map(LegacyDeprecationFilter::shape)
                .collect(Collectors.toSet());
        PathPatternParser parser = new PathPatternParser();
        return table.pathsByService().values().stream()
                .flatMap(List::stream)
                .filter(path -> {
                    String successor = successor(path);
                    return successor != null && all.contains(shape(successor));
                })
                .map(parser::parse)
                .toList();
    }

    /** The {@code /api/v1} path that replaces a legacy one, or {@code null} when the path is not legacy. */
    static String successor(String path) {
        if (path.equals(V1) || path.startsWith(V1 + "/")) {
            return null;
        }
        if (path.startsWith("/api/")) {
            return V1 + path.substring("/api".length());
        }
        if (path.equals("/auth") || path.startsWith("/auth/")) {
            return V1 + path;
        }
        return null;
    }

    /** Variable names differ between a legacy path and its twin; compare the shapes. */
    private static String shape(String path) {
        return path.replaceAll("\\{[^/}]+}", "{}");
    }
}
