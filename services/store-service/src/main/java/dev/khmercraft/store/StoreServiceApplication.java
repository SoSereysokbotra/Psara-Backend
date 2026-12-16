package dev.khmercraft.store;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Profiles;

/**
 * The store service. The {@code migration} and {@code shadow} profiles turn it into a one-off job
 * that ends when its runner has finished. The Mongo driver belongs to the migration alone.
 */
@SpringBootApplication(exclude = MongoAutoConfiguration.class)
public class StoreServiceApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(StoreServiceApplication.class, args);
        if (context.getEnvironment().acceptsProfiles(Profiles.of("migration", "shadow"))) {
            System.exit(SpringApplication.exit(context));
        }
    }
}
