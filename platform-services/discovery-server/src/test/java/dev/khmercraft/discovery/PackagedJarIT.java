package dev.khmercraft.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;

/**
 * BUG-014: the packaged jar must start with {@code java -jar}. Other tests run from classes, so they
 * stay green when the packaging is wrong. Runs after {@code package}; use {@code ./mvnw verify}.
 */
class PackagedJarIT {

    @Test
    void jarIsExecutableAndCarriesItsDependencies() throws IOException {
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> jars = Files.newDirectoryStream(Path.of("target"), "discovery-server-*.jar")) {
            jars.forEach(found::add);
        }

        assertThat(found).hasSize(1).allSatisfy(PackagedJarIT::assertExecutable);
    }

    private static void assertExecutable(Path path) throws IOException {
        try (JarFile jar = new JarFile(path.toFile())) {
            Attributes manifest = jar.getManifest().getMainAttributes();
            assertThat(manifest.getValue(Attributes.Name.MAIN_CLASS))
                    .isEqualTo("org.springframework.boot.loader.launch.JarLauncher");
            assertThat(manifest.getValue("Start-Class")).isEqualTo(DiscoveryServerApplication.class.getName());
            assertThat(jar.stream().filter(entry -> entry.getName().startsWith("BOOT-INF/lib/"))).isNotEmpty();
        }
    }
}
