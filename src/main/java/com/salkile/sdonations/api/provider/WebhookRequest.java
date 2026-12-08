package com.salkile.sdonations.api.provider;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Provider-independent HTTP request handed to a connector.
 *
 * @param method        HTTP method
 * @param path          request path, without query string
 * @param headers       request headers, names case-insensitive for lookup
 * @param body          raw body bytes, exactly as received (needed for signature checks)
 * @param remoteAddress socket peer address of the connection
 */
public record WebhookRequest(String method, String path, Map<String, List<String>> headers,
                             byte[] body, String remoteAddress) {

    public WebhookRequest {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        body = body == null ? new byte[0] : body.clone();
    }

    public Optional<String> header(String name) {
        if (name == null) {
            return Optional.empty();
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                List<String> values = entry.getValue();
                if (values != null && !values.isEmpty() && values.getFirst() != null) {
                    return Optional.of(values.getFirst());
                }
            }
        }
        return Optional.empty();
    }

    public String bodyAsString() {
        return new String(body, java.nio.charset.StandardCharsets.UTF_8);
    }

    public String lowerPath() {
        return path == null ? "" : path.toLowerCase(Locale.ROOT);
    }

    /** Classification used for logging, without leaking body contents. */
    public String describe() {
        return method + ' ' + path + " from " + remoteAddress + " (" + body.length + " bytes)";
    }
}
