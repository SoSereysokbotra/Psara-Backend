package dev.khmercraft.test.integration;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.ChannelCallback;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "spring.application.name=platform-test")
class AbstractIntegrationTestIT extends AbstractIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    void randomPortApplicationAndAllThreeDependenciesAreWired() {
        ResponseEntity<String> response = http.getForEntity("http://localhost:" + port + "/test-support/health", String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isEqualTo("ok");
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("khmercraft_test");
        Boolean rabbitChannelOpen = rabbit.execute((ChannelCallback<Boolean>) channel -> channel.isOpen());
        assertThat(rabbitChannelOpen).isTrue();

        String key = "platform-test:" + UUID.randomUUID();
        redis.opsForValue().set(key, "connected");
        assertThat(redis.opsForValue().get(key)).isEqualTo("connected");
        redis.delete(key);
    }
}
