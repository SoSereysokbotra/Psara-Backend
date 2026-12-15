package dev.khmercraft.test.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The checker must reject a wrong event, otherwise the producer and consumer tests prove nothing. */
class EventContractTest {

    private final EventContract contract = EventContract.load();

    @Test
    void everyEventHasAnExampleThatMatchesItsSchema() {
        assertThat(contract.types()).isNotEmpty().allSatisfy(type -> assertThat(contract.examples(type))
                .isNotEmpty()
                .allSatisfy(example -> assertThat(contract.violations(example.toString())).isEmpty()));
    }

    @Test
    void aMissingFieldIsAViolation() {
        assertThat(violationsAfter("user.registered.v1", event -> data(event).remove("email")))
                .singleElement().asString().contains("email");
    }

    @Test
    void anUndocumentedFieldIsAViolation() {
        assertThat(violationsAfter("user.registered.v1", event -> data(event).put("phone", "+85512345678")))
                .singleElement().asString().contains("phone");
        assertThat(violationsAfter("user.registered.v1", event -> event.put("tenant", "kc")))
                .singleElement().asString().contains("tenant");
    }

    @Test
    void aWrongValueIsAViolation() {
        assertThat(violationsAfter("user.registered.v1", event -> data(event).put("role", "OWNER"))).hasSize(1);
        assertThat(violationsAfter("user.registered.v1", event -> data(event).put("userId", "42"))).hasSize(1);
        assertThat(violationsAfter("user.registered.v1", event -> event.put("version", 2))).hasSize(1);
        assertThat(violationsAfter("user.registered.v1", event -> event.put("time", "yesterday"))).hasSize(1);
        assertThat(violationsAfter("user.profile.updated.v1", event -> data(event).putArray("changed"))).hasSize(1);
    }

    @Test
    void theEmailTemplateDecidesItsVariables() {
        Consumer<ObjectNode> withoutCode = event -> ((ObjectNode) data(event).path("variables")).remove("code");

        assertThat(violationsAfter("email.requested.v1", withoutCode)).singleElement().asString().contains("code");
        assertThat(violationsAfter("email.requested.v1", event -> data(event).put("template", "password-reset")))
                .isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "{}", "{\"type\":\"user.renamed.v1\"}"})
    void somethingThatIsNotADocumentedEventIsAViolation(String body) {
        assertThat(contract.violations(body)).hasSize(1);
    }

    private List<String> violationsAfter(String type, Consumer<ObjectNode> change) {
        ObjectNode event = contract.examples(type).getFirst().deepCopy();
        change.accept(event);
        return contract.violations(event.toString());
    }

    private static ObjectNode data(JsonNode event) {
        return (ObjectNode) event.path("data");
    }
}
