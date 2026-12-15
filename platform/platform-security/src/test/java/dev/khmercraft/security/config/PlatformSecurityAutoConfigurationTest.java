package dev.khmercraft.security.config;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/** Wiring and A-17 fail-fast behaviour of the auto-configuration. */
class PlatformSecurityAutoConfigurationTest {

    private static final String[] COMPLETE_SETTINGS = {
            "khmercraft.security.jwt.issuer=khmercraft-auth",
            "khmercraft.security.jwt.audience=khmercraft-web",
            "khmercraft.security.jwt.jwk-set-uri=http://auth-service:9000/.well-known/jwks.json"
    };

    private final WebApplicationContextRunner servlet = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    PlatformSecurityAutoConfiguration.class,
                    SecurityAutoConfiguration.class,
                    UserDetailsServiceAutoConfiguration.class,
                    OAuth2ResourceServerAutoConfiguration.class,
                    JacksonAutoConfiguration.class));

    @Test
    void startsWithCompleteSettingsAndOwnsTheOnlyFilterChain() {
        servlet.withPropertyValues(COMPLETE_SETTINGS).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SecurityFilterChain.class);
            assertThat(context).hasSingleBean(JwtDecoder.class);
            assertThat(context).doesNotHaveBean(UserDetailsService.class);
        });
    }

    @Test
    void failsStartupWithoutJwtSettings() {
        servlet.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("khmercraft.security.jwt.issuer");
        });
    }

    @Test
    void failsStartupWithBlankAudience() {
        servlet.withPropertyValues(
                        "khmercraft.security.jwt.issuer=khmercraft-auth",
                        "khmercraft.security.jwt.audience=",
                        "khmercraft.security.jwt.jwk-set-uri=http://auth-service:9000/.well-known/jwks.json")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("khmercraft.security.jwt.audience");
                });
    }

    @Test
    void ignoresBootResourceServerPropertiesInFavourOfPlatformDecoder() {
        servlet.withPropertyValues(COMPLETE_SETTINGS)
                .withPropertyValues("spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://elsewhere/jwks")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(JwtDecoder.class);
                    assertThat(context).hasSingleBean(SecurityFilterChain.class);
                    assertThat(context).hasBean("platformJwtDecoder");
                });
    }

    @Test
    void isInertInReactiveApplications() {
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PlatformSecurityAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(PlatformSecurityAutoConfiguration.class);
                });
    }

    @Test
    void acceptsOneServiceRuleSet() {
        servlet.withPropertyValues(COMPLETE_SETTINGS)
                .withBean("rules", ServiceHttpSecurity.class, () -> routes -> routes.anyRequest().authenticated())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SecurityFilterChain.class);
                });
    }

    /** Two rule sets would be ambiguous; silently ignoring one could fall back to permitAll. */
    @Test
    void refusesToStartWithTwoServiceRuleSets() {
        servlet.withPropertyValues(COMPLETE_SETTINGS)
                .withBean("rules", ServiceHttpSecurity.class, () -> routes -> routes.anyRequest().authenticated())
                .withBean("moreRules", ServiceHttpSecurity.class, () -> routes -> routes.anyRequest().permitAll())
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("At most one ServiceHttpSecurity bean");
                });
    }
}
