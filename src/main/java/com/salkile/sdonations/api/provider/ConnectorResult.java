package com.salkile.sdonations.api.provider;

import com.salkile.sdonations.api.model.PurchaseEvent;

import java.util.List;
import java.util.Objects;

/**
 * Outcome of parsing a webhook: zero or more normalized events plus the reply to send back.
 *
 * <p>A single webhook may carry several events (a Tebex payment with two packages is normalized
 * into one event with two products, but a provider could legitimately batch). The HTTP reply is
 * sent as soon as the events are durably queued.</p>
 */
public record ConnectorResult(List<PurchaseEvent> events, WebhookResponse response) {

    public ConnectorResult {
        events = events == null ? List.of() : List.copyOf(events);
        Objects.requireNonNull(response, "response");
    }

    public static ConnectorResult of(PurchaseEvent event) {
        return new ConnectorResult(List.of(event), WebhookResponse.ok("{\"status\":\"accepted\"}"));
    }

    public static ConnectorResult of(List<PurchaseEvent> events) {
        return new ConnectorResult(events, WebhookResponse.ok("{\"status\":\"accepted\"}"));
    }

    /** Accepted but intentionally ignored (unsubscribed event, non-purchase event, ...). */
    public static ConnectorResult ignored(String reason) {
        return new ConnectorResult(List.of(), WebhookResponse.ok("{\"status\":\"ignored\",\"reason\":" + quote(reason) + "}"));
    }

    public static ConnectorResult rejected(WebhookResponse response) {
        return new ConnectorResult(List.of(), response);
    }

    public boolean hasEvents() {
        return !events.isEmpty();
    }

    private static String quote(String value) {
        String safe = value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
        return '"' + safe + '"';
    }
}
