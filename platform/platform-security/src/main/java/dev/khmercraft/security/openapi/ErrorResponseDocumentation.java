package dev.khmercraft.security.openapi;

import dev.khmercraft.common.api.error.ErrorResponseRenderer;
import dev.khmercraft.common.api.error.RenderedError;
import dev.khmercraft.common.domain.ErrorCode;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springdoc.core.customizers.OpenApiCustomizer;

/**
 * Adds a typed response to the OpenAPI document for every {@link ErrorCode} that an operation names in
 * its description (API_CONTRACT_STRATEGY §8, TD-012). The status comes from the code, and the example
 * from the renderer that answers real requests, so neither can differ from what a client receives.
 */
public final class ErrorResponseDocumentation implements OpenApiCustomizer {

    private static final String LEGACY_SCHEMA = "ErrorResponse";
    private static final String PROBLEM_SCHEMA = "ProblemResponse";

    private final ErrorResponseRenderer renderer = new ErrorResponseRenderer();

    @Override
    public void customise(OpenAPI document) {
        if (document.getPaths() == null) {
            return;
        }
        if (document.getComponents() == null) {
            document.setComponents(new Components());
        }
        document.getComponents()
                .addSchemas(LEGACY_SCHEMA, legacySchema())
                .addSchemas(PROBLEM_SCHEMA, problemSchema());
        document.getPaths().forEach((path, item) ->
                item.readOperations().forEach(operation -> addErrors(path, operation)));
    }

    private void addErrors(String path, Operation operation) {
        if (operation.getResponses() == null) {
            operation.setResponses(new ApiResponses());
        }
        codesIn(operation.getDescription()).stream()
                .collect(Collectors.groupingBy(ErrorCode::httpStatus, TreeMap::new, Collectors.toList()))
                .forEach((status, codes) -> operation.getResponses()
                        .putIfAbsent(String.valueOf(status), response(path, codes)));
    }

    /** A code with a random request id in its body has no stable example, so INTERNAL_ERROR is left out. */
    private static List<ErrorCode> codesIn(String description) {
        if (description == null) {
            return List.of();
        }
        return Arrays.stream(ErrorCode.values())
                .filter(code -> code != ErrorCode.INTERNAL_ERROR)
                .filter(code -> Pattern.compile("(?<![A-Z_])" + code.code() + "(?![A-Z_])").matcher(description).find())
                .toList();
    }

    private ApiResponse response(String path, List<ErrorCode> codes) {
        String requestPath = path.replaceAll("[{}]", "");
        MediaType mediaType = new MediaType();
        String contentType = null;
        for (ErrorCode code : codes) {
            RenderedError rendered = renderer.render(requestPath, code, readable(code));
            contentType = rendered.contentType();
            mediaType.addExamples(code.code(), new Example().value(rendered.body()));
        }
        boolean problem = contentType.contains("problem");
        mediaType.schema(new Schema<>().$ref(problem ? PROBLEM_SCHEMA : LEGACY_SCHEMA));
        return new ApiResponse()
                .description(codes.stream().map(ErrorCode::code).collect(Collectors.joining(", ")))
                .content(new Content().addMediaType(contentType, mediaType));
    }

    private static String readable(ErrorCode code) {
        String words = code.code().replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static Schema<?> legacySchema() {
        Schema<?> error = new ObjectSchema()
                .addProperty("code", new StringSchema())
                .addProperty("message", new StringSchema())
                .addProperty("details", new ObjectSchema().additionalProperties(true))
                .required(List.of("code", "message"));
        return new ObjectSchema().addProperty("error", error).required(List.of("error"));
    }

    private static Schema<?> problemSchema() {
        return new ObjectSchema()
                .addProperty("type", new StringSchema().format("uri"))
                .addProperty("title", new StringSchema())
                .addProperty("status", new IntegerSchema())
                .addProperty("detail", new StringSchema())
                .addProperty("instance", new StringSchema())
                .addProperty("code", new StringSchema())
                .additionalProperties(true)
                .required(List.of("type", "title", "status", "detail", "instance", "code"));
    }
}
