package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Flux;

/**
 * P13-T4 (spec §10.9, Q-128): bodies over the limit are refused at the edge with {@code 413 FILE_TOO_LARGE}, in the
 * error format of the path, before or while they stream; multipart bodies have the larger limit. Limits are shrunk
 * to 1 KB and 2 KB here; the defaults are 6 MB and 25 MB.
 */
@TestPropertySource(properties = {
    "khmercraft.gateway.max-body-size=1KB",
    "khmercraft.gateway.max-multipart-body-size=2KB"
})
class RequestSizeIT extends GatewayTestSupport {

    private static final String ORIGIN = "http://localhost:3000";

    @Test
    void aBodyWithinTheLimitReachesTheService() {
        post("/api/products" + BODY_PATH, MediaType.APPLICATION_JSON, 1024)
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("legacy /api/products" + BODY_PATH + " 1024");
    }

    @Test
    void aDeclaredBodyOverTheLimitIsRefusedBeforeItLeaves() {
        int calls = BODY_CALLS.get();

        post("/api/products" + BODY_PATH, MediaType.APPLICATION_JSON, 1025)
                .expectStatus().isEqualTo(413)
                .expectBody()
                .jsonPath("$.error.code").isEqualTo("FILE_TOO_LARGE")
                .jsonPath("$.error.details.maxBytes").isEqualTo(1024);

        assertThat(BODY_CALLS.get()).isEqualTo(calls);
    }

    @Test
    void v1PathsAnswerInProblemJson() {
        post("/api/v1/products" + BODY_PATH, MediaType.APPLICATION_JSON, 4096)
                .expectStatus().isEqualTo(413)
                .expectHeader().contentType("application/problem+json")
                .expectBody()
                .jsonPath("$.code").isEqualTo("FILE_TOO_LARGE")
                .jsonPath("$.status").isEqualTo(413);
    }

    @Test
    void multipartBodiesHaveTheLargerLimit() {
        MediaType multipart = MediaType.parseMediaType("multipart/form-data; boundary=x");

        post("/api/media" + BODY_PATH, multipart, 2048)
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("legacy /api/media" + BODY_PATH + " 2048");
        post("/api/media" + BODY_PATH, multipart, 2049)
                .expectStatus().isEqualTo(413)
                .expectBody().jsonPath("$.error.code").isEqualTo("FILE_TOO_LARGE");
    }

    @Test
    void aStreamedBodyWithoutALengthIsCountedAsItArrives() {
        streamed(3 * 512)
                .expectStatus().isEqualTo(413)
                .expectBody().jsonPath("$.error.code").isEqualTo("FILE_TOO_LARGE");
        streamed(2 * 512)
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("legacy /api/products" + BODY_PATH + " 1024");
    }

    private WebTestClient.ResponseSpec post(String path, MediaType type, int size) {
        return clientFrom("127.0.0.1").post().uri(path)
                .header("Origin", ORIGIN)
                .contentType(type)
                .bodyValue(new byte[size])
                .exchange();
    }

    /** Sent in 512-byte chunks with no {@code Content-Length}. */
    private WebTestClient.ResponseSpec streamed(int size) {
        Flux<DataBuffer> chunks = Flux.range(0, size / 512)
                .map(i -> DefaultDataBufferFactory.sharedInstance.wrap(new byte[512]));
        return clientFrom("127.0.0.1").post().uri("/api/products" + BODY_PATH)
                .header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .body(BodyInserters.fromDataBuffers(chunks))
                .exchange();
    }
}
