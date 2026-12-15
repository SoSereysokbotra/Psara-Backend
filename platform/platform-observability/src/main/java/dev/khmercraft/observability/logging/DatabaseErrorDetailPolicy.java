package dev.khmercraft.observability.logging;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Keeps row values out of database error messages (A-16). By default the PostgreSQL driver appends
 * the server's detail line, for example {@code Key (email)=(someone@example.com) already exists},
 * and Hibernate logs it. The constraint name is part of the message itself, so it stays visible.
 *
 * <p>Added with the lowest precedence: a developer can turn the detail back on for a local run.
 */
public final class DatabaseErrorDetailPolicy implements EnvironmentPostProcessor {

    static final String PROPERTY = "spring.datasource.hikari.data-source-properties.logServerErrorDetail";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources()
                .addLast(new MapPropertySource("khmercraftDatabaseErrorDetail", Map.of(PROPERTY, "false")));
    }
}
