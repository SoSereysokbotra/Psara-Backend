package dev.khmercraft.catalog.shadow;

/** What a system answered. A redirect to a photo is followed, so {@code body} holds the photo itself. */
record ShadowResponse(int status, byte[] body) {
}
