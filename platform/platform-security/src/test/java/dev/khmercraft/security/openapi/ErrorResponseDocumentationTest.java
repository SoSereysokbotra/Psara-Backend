package dev.khmercraft.security.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ErrorResponseDocumentationTest {

    @Test
    void everyCodeNamedInADescriptionGetsItsStatusSchemaAndRuntimeExample() {
        ApiResponses legacy = documented("/api/products/{id}", "Errors: 404 PRODUCT_NOT_FOUND, 422 VALIDATION_ERROR.");

        assertThat(legacy).containsOnlyKeys("200", "404", "422");
        MediaType notFound = legacy.get("404").getContent().get("application/json");
        assertThat(notFound.getSchema().get$ref()).isEqualTo("#/components/schemas/ErrorResponse");
        assertThat(notFound.getExamples().get("PRODUCT_NOT_FOUND").getValue()).isEqualTo(
                Map.of("error", Map.of("code", "PRODUCT_NOT_FOUND", "message", "Product not found")));
    }

    @Test
    void versionedPathsGetTheProblemShapeAndCodesWithOneStatusShareAResponse() {
        ApiResponses problem = documented("/api/v1/auth/login", "409 EMAIL_IN_USE or 409 SLUG_TAKEN");

        MediaType conflict = problem.get("409").getContent().get("application/problem+json");
        assertThat(conflict.getSchema().get$ref()).isEqualTo("#/components/schemas/ProblemResponse");
        assertThat(conflict.getExamples()).containsOnlyKeys("EMAIL_IN_USE", "SLUG_TAKEN");
    }

    @Test
    void aLongerNameOrAMissingDescriptionAddsNothing() {
        assertThat(documented("/a", "NOT_FORBIDDEN_AT_ALL and INTERNAL_ERROR")).containsOnlyKeys("200");
        assertThat(documented("/a", null)).containsOnlyKeys("200");
    }

    private static ApiResponses documented(String path, String description) {
        Operation operation = new Operation().description(description)
                .responses(new ApiResponses().addApiResponse("200", new ApiResponse().description("OK")));
        new ErrorResponseDocumentation().customise(
                new OpenAPI().paths(new Paths().addPathItem(path, new PathItem().get(operation))));
        return operation.getResponses();
    }
}
