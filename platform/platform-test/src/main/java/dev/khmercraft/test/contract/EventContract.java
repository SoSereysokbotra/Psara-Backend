package dev.khmercraft.test.contract;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * The committed event contract, {@code contracts/asyncapi/khmercraft-events.yaml}, for producer and
 * consumer tests (ENGINEERING_STANDARDS §7).
 *
 * <p>The published schemas are open, so that a producer can add a field without breaking consumers.
 * This check is stricter on purpose: a field the document does not list is a violation, which keeps
 * the document complete.
 */
public final class EventContract {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern EVENT_TYPE_LITERAL =
            Pattern.compile("\"([a-z][a-z0-9]*(?:\\.[a-z][a-z0-9]*)+\\.v[1-9][0-9]{0,3})\"");

    private final JsonNode document;
    private final JsonNode strictComponents;

    private EventContract(JsonNode document) {
        this.document = document;
        this.strictComponents = document.path("components").deepCopy();
        strictComponents.path("schemas").forEach(EventContract::rejectUndocumentedFields);
    }

    /** Reads the contract of this checkout, found by walking up from the module directory. */
    public static EventContract load() {
        Path file = repositoryRoot().resolve("contracts/asyncapi/khmercraft-events.yaml");
        try {
            return new EventContract(new ObjectMapper(new YAMLFactory()).readTree(file.toFile()));
        } catch (IOException ex) {
            throw new UncheckedIOException("Could not read " + file, ex);
        }
    }

    public Set<String> types() {
        Set<String> types = new TreeSet<>();
        document.path("components").path("messages").fieldNames().forEachRemaining(types::add);
        return types;
    }

    /** Types the document says the service publishes. */
    public Set<String> typesSentBy(String service) {
        return typesOf("send", service);
    }

    /** Types the document says the service consumes. */
    public Set<String> typesReceivedBy(String service) {
        return typesOf("receive", service);
    }

    /** Complete envelopes given as examples of the type. */
    public List<JsonNode> examples(String type) {
        return stream(message(type).path("examples")).map(example -> example.path("payload")).toList();
    }

    /** Every way the message body differs from its documented schema; empty when it conforms. */
    public List<String> violations(String envelopeJson) {
        JsonNode envelope;
        try {
            envelope = JSON.readTree(envelopeJson);
        } catch (JsonProcessingException ex) {
            return List.of("not valid JSON");
        }
        String type = envelope.path("type").asText();
        if (!types().contains(type)) {
            return List.of("type '" + type + "' is not in the event contract");
        }
        return schema(type).validate(envelope).stream().map(ValidationMessage::getMessage).sorted().toList();
    }

    /** Event types written as string literals in the sources, for "every published type is documented". */
    public static Set<String> typesNamedIn(Path sourceDirectory) {
        try (Stream<Path> files = Files.walk(sourceDirectory)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .flatMap(EventContract::eventTypeLiterals)
                    .collect(Collectors.toCollection(TreeSet::new));
        } catch (IOException ex) {
            throw new UncheckedIOException("Could not read " + sourceDirectory, ex);
        }
    }

    private static Stream<String> eventTypeLiterals(Path file) {
        try {
            return EVENT_TYPE_LITERAL.matcher(Files.readString(file)).results().map(match -> match.group(1));
        } catch (IOException ex) {
            throw new UncheckedIOException("Could not read " + file, ex);
        }
    }

    private Set<String> typesOf(String action, String service) {
        return stream(document.path("operations"))
                .filter(operation -> action.equals(operation.path("action").asText()))
                .filter(operation -> service.equals(operation.path("x-service").asText()))
                .flatMap(operation -> stream(operation.path("messages")))
                .map(reference -> reference.path("$ref").asText())
                .map(reference -> reference.substring(reference.lastIndexOf('/') + 1))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private JsonNode message(String type) {
        return document.path("components").path("messages").path(type);
    }

    /** The message payload as a standalone draft-07 schema whose references still resolve. */
    private JsonSchema schema(String type) {
        ObjectNode root = JSON.createObjectNode();
        root.put("$schema", "http://json-schema.org/draft-07/schema#");
        root.set("components", strictComponents);
        root.setAll((ObjectNode) message(type).path("payload"));
        SchemaValidatorsConfig config = SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build();
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7).getSchema(root, config);
    }

    /** Only schemas that list properties are closed; a bare {@code type: object} stays open. */
    private static void rejectUndocumentedFields(JsonNode schema) {
        if (schema instanceof ObjectNode object
                && "object".equals(object.path("type").asText())
                && object.has("properties")
                && !object.has("additionalProperties")) {
            object.put("additionalProperties", false);
        }
    }

    private static Stream<JsonNode> stream(JsonNode node) {
        return StreamSupport.stream(node.spliterator(), false);
    }

    private static Path repositoryRoot() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate the repository root (contracts/)");
        }
        return directory;
    }
}
