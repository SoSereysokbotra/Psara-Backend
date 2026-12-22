package dev.khmercraft.share.client;

/** catalog-service or store-service did not answer usefully; the page says nothing about the item. */
public class UpstreamUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UpstreamUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
