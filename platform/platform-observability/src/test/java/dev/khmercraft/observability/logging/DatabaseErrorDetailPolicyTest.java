package dev.khmercraft.observability.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/** Runs a real application, so a missing {@code spring.factories} entry fails the test too. */
class DatabaseErrorDetailPolicyTest {

    @Test
    void everyServiceTurnsTheDetailOffWithoutConfiguringIt() {
        assertThat(driverProperties()).containsEntry("logServerErrorDetail", "false");
    }

    @Test
    void aServicesOwnDriverPropertiesDoNotDropTheDefault() {
        assertThat(driverProperties("--spring.datasource.hikari.data-source-properties.socketTimeout=5"))
                .containsEntry("socketTimeout", "5")
                .containsEntry("logServerErrorDetail", "false");
    }

    @Test
    void anExplicitSettingWins() {
        assertThat(driverProperties("--" + DatabaseErrorDetailPolicy.PROPERTY + "=true"))
                .containsEntry("logServerErrorDetail", "true");
    }

    private static Map<String, String> driverProperties(String... args) {
        SpringApplication application = new SpringApplication(Empty.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        try (ConfigurableApplicationContext context = application.run(args)) {
            return Binder.get(context.getEnvironment())
                    .bind("spring.datasource.hikari.data-source-properties",
                            Bindable.mapOf(String.class, String.class))
                    .orElse(Map.of());
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {}
}
