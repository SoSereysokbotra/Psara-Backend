package dev.khmercraft.promotion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;

/** Mongo is used only by the explicit legacy migration, never at startup (BUG-039). */
@SpringBootApplication(scanBasePackages = "dev.khmercraft", exclude = MongoAutoConfiguration.class)
public class PromotionServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PromotionServiceApplication.class, args);
    }
}
