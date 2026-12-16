package dev.khmercraft.cart.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class CartCache {

    private static final Logger log = LoggerFactory.getLogger(CartCache.class);
    private static final Duration TTL = Duration.ofSeconds(15);
    private static final TypeReference<List<CartReference>> REFERENCES = new TypeReference<>() {
    };

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public CartCache(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public Optional<List<CartReference>> get(UUID userId) {
        try {
            String value = redis.opsForValue().get(key(userId));
            if (value == null) {
                return Optional.empty();
            }
            return Optional.of(List.copyOf(json.readValue(value, REFERENCES)));
        } catch (JsonProcessingException invalid) {
            log.warn("Discarding unreadable cart cache entry for user {}", userId);
            invalidate(userId);
            return Optional.empty();
        } catch (DataAccessException unavailable) {
            log.warn("Cart cache read failed; using PostgreSQL ({})", unavailable.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public void put(UUID userId, List<CartReference> references) {
        try {
            redis.opsForValue().set(key(userId), json.writeValueAsString(references), TTL);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Could not encode cart references", invalid);
        } catch (DataAccessException unavailable) {
            log.warn("Cart cache write failed ({})", unavailable.getClass().getSimpleName());
        }
    }

    public void invalidate(UUID userId) {
        try {
            redis.delete(key(userId));
        } catch (DataAccessException unavailable) {
            log.warn("Cart cache invalidation failed ({})", unavailable.getClass().getSimpleName());
        }
    }

    private static String key(UUID userId) {
        return "khmercraft:cart:references:" + userId;
    }
}
