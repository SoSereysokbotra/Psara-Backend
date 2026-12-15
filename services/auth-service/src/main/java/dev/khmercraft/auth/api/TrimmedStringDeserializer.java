package dev.khmercraft.auth.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import java.io.IOException;

/** Trims a text field while binding, so Bean Validation measures the value that is stored. */
class TrimmedStringDeserializer extends StdScalarDeserializer<String> {

    private static final long serialVersionUID = 1L;

    TrimmedStringDeserializer() {
        super(String.class);
    }

    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        String value = parser.getValueAsString();
        return value == null ? null : value.trim();
    }
}
