package com.salkile.sdonations.api.provider;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Reply the HTTP layer sends back to the store.
 *
 * <p>Providers retry on any non-2xx status, so failures are reported explicitly and never
 * swallowed: a rejected signature is 401, an unsupported path is 404.</p>
 */
public record WebhookResponse(int status, String contentType, byte[] body) {

    public static WebhookResponse ok(String body) {
        return json(200, body);
    }

    public static WebhookResponse json(int status, String body) {
        return new WebhookResponse(status, "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    public static WebhookResponse text(int status, String body) {
        return new WebhookResponse(status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    public static WebhookResponse empty(int status) {
        return new WebhookResponse(status, "text/plain; charset=utf-8", new byte[0]);
    }

    public static WebhookResponse badRequest(String reason) {
        return text(400, reason);
    }

    public static WebhookResponse unauthorized(String reason) {
        return text(401, reason);
    }

    public static WebhookResponse notFound() {
        return text(404, "unknown endpoint");
    }

    public static WebhookResponse serverError(String reason) {
        return text(500, reason);
    }

    public static WebhookResponse tooLarge() {
        return text(413, "payload too large");
    }

    public WebhookResponse {
        Objects.requireNonNull(contentType, "contentType");
        body = body == null ? new byte[0] : body;
    }
}
