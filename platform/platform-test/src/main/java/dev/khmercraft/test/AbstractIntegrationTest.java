package dev.khmercraft.test;

import dev.khmercraft.test.container.TestInfrastructure;
import dev.khmercraft.test.security.TestJwtConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Full-context integration test base. Subclasses share one real Postgres, RabbitMQ, and Redis
 * container set per JVM and receive a random HTTP port.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestJwtConfiguration.class)
public abstract class AbstractIntegrationTest {

    /** Signs the service tokens of every test application (ADR-0025). */
    protected static final String SERVICE_TOKEN_SECRET = "integration-test-service-token-secret";

    @DynamicPropertySource
    static void registerInfrastructure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", TestInfrastructure.POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", TestInfrastructure.POSTGRES::getUsername);
        properties.add("spring.datasource.password", TestInfrastructure.POSTGRES::getPassword);
        properties.add("spring.rabbitmq.host", TestInfrastructure.RABBIT::getHost);
        properties.add("spring.rabbitmq.port", TestInfrastructure.RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username", TestInfrastructure.RABBIT::getAdminUsername);
        properties.add("spring.rabbitmq.password", TestInfrastructure.RABBIT::getAdminPassword);
        properties.add("spring.rabbitmq.publisher-confirm-type", () -> "correlated");
        properties.add("spring.data.redis.host", TestInfrastructure.REDIS::getHost);
        properties.add("spring.data.redis.port", TestInfrastructure.REDIS::getFirstMappedPort);
        properties.add("spring.data.redis.password", TestInfrastructure::redisPassword);
        properties.add("khmercraft.security.jwt.issuer", () -> dev.khmercraft.test.security.TestJwtFactory.ISSUER);
        properties.add("khmercraft.security.jwt.audience", () -> dev.khmercraft.test.security.TestJwtFactory.AUDIENCE);
        properties.add("khmercraft.security.jwt.jwk-set-uri", () -> "http://localhost:1/test-jwks");
        properties.add("khmercraft.security.service-token.secret", () -> SERVICE_TOKEN_SECRET);
        // auth-service signs with the same fixture key its test decoder verifies against.
        properties.add("khmercraft.security.jwt.private-key", dev.khmercraft.test.security.TestJwtFactory::privateKeyPem);
    }
}
