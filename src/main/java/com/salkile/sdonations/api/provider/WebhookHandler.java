package com.salkile.sdonations.api.provider;

/**
 * Optional hook that lets a connector ask for extra HTTP behaviour (custom paths, health pings).
 * Not required for a working connector; the built-in ones only implement {@link StoreConnector}.
 */
public interface WebhookHandler {

    /**
     * @return the reply when the path is handled, empty when the request should be dispatched
     *         to the regular connector matching logic.
     */
    java.util.Optional<WebhookResponse> handleAuxiliary(WebhookRequest request);
}
