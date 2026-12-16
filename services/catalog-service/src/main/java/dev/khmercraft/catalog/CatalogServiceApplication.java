package dev.khmercraft.catalog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Profiles;

/**
 * The catalog service. The {@code migration} and {@code shadow} profiles turn it into a one-off job
 * that ends when its runner has finished. The Mongo driver belongs to the migration alone, so Boot
 * must not open a client of its own in the running service.
 */
@SpringBootApplication(exclude = MongoAutoConfiguration.class)
public class CatalogServiceApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(CatalogServiceApplication.class, args);
        if (context.getEnvironment().acceptsProfiles(Profiles.of("migration", "shadow"))) {
            System.exit(SpringApplication.exit(context));
        }
    }
}
