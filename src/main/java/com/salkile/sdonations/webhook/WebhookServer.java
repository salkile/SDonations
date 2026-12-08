package com.salkile.sdonations.webhook;

import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.provider.ConnectorResult;
import com.salkile.sdonations.api.provider.StoreConnector;
import com.salkile.sdonations.api.provider.WebhookRequest;
import com.salkile.sdonations.api.provider.WebhookResponse;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.config.WebhookSettings;
import com.salkile.sdonations.provider.CentralCartConnector;
import com.salkile.sdonations.provider.CraftingStoreConnector;
import com.salkile.sdonations.provider.TebexConnector;
import com.salkile.sdonations.transaction.TransactionProcessor;
import com.salkile.sdonations.util.SdLog;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Minimal, dependency-free HTTP endpoint that receives store webhooks.
 *
 * <p>Hardening applied here, before any connector sees the request:</p>
 * <ul>
 *   <li>only {@code POST} is accepted ({@code 405} otherwise);</li>
 *   <li>the body is read with a hard size limit ({@code 413} when exceeded);</li>
 *   <li>unknown paths return {@code 404};</li>
 *   <li>{@code X-Forwarded-For} is honoured only when the peer is a configured trusted proxy;</li>
 *   <li>the reply is sent as soon as the events are queued, never after reward execution.</li>
 * </ul>
 */
public final class WebhookServer {

    private final SdLog log;
    private final TransactionProcessor processor;
    private volatile ConnectorManager connectors;
    private volatile Settings settings;

    private HttpServer server;
    private ExecutorService executor;

    private final AtomicLong received = new AtomicLong();
    private final AtomicLong accepted = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();

    public WebhookServer(SdLog log, TransactionProcessor processor, ConnectorManager connectors, Settings settings) {
        this.log = log;
        this.processor = processor;
        this.connectors = connectors;
        this.settings = settings;
    }

    public void applySettings(Settings settings, ConnectorManager connectors) {
        this.settings = settings;
        this.connectors = connectors;
        restartIfNeeded();
    }

    public synchronized void start() {
        WebhookSettings webhook = settings.webhook();
        if (!webhook.enabled()) {
            log.info("Webhook listener is disabled in config.yml (webhooks.enabled: false).");
            return;
        }
        try {
            server = HttpServer.create(new InetSocketAddress(webhook.bindAddress(), webhook.port()), 0);
            executor = Executors.newFixedThreadPool(4, runnable -> {
                Thread created = new Thread(runnable, "SDonations-Webhook");
                created.setDaemon(true);
                return created;
            });
            server.setExecutor(executor);
            server.createContext("/", new Dispatcher());
            server.start();
            log.info("Webhook listener started on {}:{} — paths: {}",
                    webhook.bindAddress(), webhook.port(), connectors.allPaths());
        } catch (IOException e) {
            log.error("Could not start the webhook listener on port " + webhook.port()
                    + ": " + e.getMessage() + ". Set a free port in config.yml (webhooks.port).", e);
        }
    }

    private synchronized void restartIfNeeded() {
        if (server == null) {
            return;
        }
        WebhookSettings webhook = settings.webhook();
        int port = server.getAddress().getPort();
        String bind = server.getAddress().getAddress().getHostAddress();
        boolean changed = port != webhook.port() || !bind.equals(webhook.bindAddress()) || !webhook.enabled();
        if (changed) {
            log.info("Webhook settings changed; restarting the listener.");
            stop();
            start();
        }
    }

    public synchronized void stop() {
        if (server != null) {
            server.stop(1);
            server = null;
            log.info("Webhook listener stopped.");
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    public boolean isRunning() {
        return server != null;
    }

    public int port() {
        return server == null ? -1 : server.getAddress().getPort();
    }

    public long received() {
        return received.get();
    }

    public long accepted() {
        return accepted.get();
    }

    public long rejected() {
        return rejected.get();
    }

    private final class Dispatcher implements HttpHandler {

        @Override
        public void handle(HttpExchange exchange) {
            received.incrementAndGet();
            WebhookSettings webhook = settings.webhook();
            try {
                String path = exchange.getRequestURI().getPath();
                if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                    respond(exchange, WebhookResponse.text(405, "method not allowed"));
                    return;
                }
                Optional<StoreConnector> connector = connectors.forPath(path);
                if (connector.isEmpty()) {
                    respond(exchange, WebhookResponse.notFound());
                    return;
                }
                byte[] body = readBody(exchange, webhook.maxBodyBytes());
                if (body == null) {
                    rejected.incrementAndGet();
                    respond(exchange, WebhookResponse.tooLarge());
                    return;
                }
                String remote = resolveRemoteAddress(exchange, webhook);
                WebhookRequest request = new WebhookRequest(exchange.getRequestMethod(), path,
                        copyHeaders(exchange.getRequestHeaders()), body, remote);

                ConnectorResult result = dispatch(connector.get(), request, webhook);
                if (result.hasEvents()) {
                    for (PurchaseEvent event : result.events()) {
                        processor.accept(event);
                    }
                    accepted.addAndGet(result.events().size());
                } else if (result.response().status() >= 400) {
                    rejected.incrementAndGet();
                }
                respond(exchange, result.response());
            } catch (Exception e) {
                log.error("Unhandled error while serving a webhook: " + e.getMessage(), e);
                rejected.incrementAndGet();
                try {
                    respond(exchange, WebhookResponse.serverError("internal error"));
                } catch (IOException ignored) {
                    // the connection is already gone
                }
            } finally {
                exchange.close();
            }
        }

        private ConnectorResult dispatch(StoreConnector connector, WebhookRequest request, WebhookSettings webhook) {
            try {
                if (connector instanceof TebexConnector tebex) {
                    return tebex.handle(request, webhook);
                }
                if (connector instanceof CentralCartConnector centralCart) {
                    return centralCart.handle(request);
                }
                if (connector instanceof CraftingStoreConnector craftingStore) {
                    return craftingStore.handle(request, webhook);
                }
                return connector.handle(request);
            } catch (RuntimeException e) {
                log.error("Connector " + connector.key() + " threw while handling a webhook: " + e.getMessage(), e);
                return ConnectorResult.rejected(WebhookResponse.serverError("connector error"));
            }
        }

        private byte[] readBody(HttpExchange exchange, int maxBytes) throws IOException {
            String declared = exchange.getRequestHeaders().getFirst("Content-Length");
            if (declared != null) {
                try {
                    if (Long.parseLong(declared) > maxBytes) {
                        return null;
                    }
                } catch (NumberFormatException ignored) {
                    // fall through to the streaming limit
                }
            }
            try (InputStream input = exchange.getRequestBody()) {
                byte[] buffer = new byte[8192];
                java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    if (output.size() > maxBytes) {
                        return null;
                    }
                }
                return output.toByteArray();
            }
        }

        /**
         * Resolves the effective sender address.
         *
         * <p>{@code X-Forwarded-For} is only trusted when the direct peer is a configured proxy,
         * otherwise any client could spoof the Tebex allow list.</p>
         */
        private String resolveRemoteAddress(HttpExchange exchange, WebhookSettings webhook) {
            String peer = exchange.getRemoteAddress().getAddress().getHostAddress();
            if (!isTrustedProxy(peer, webhook.trustedProxies())) {
                return peer;
            }
            String forwarded = exchange.getRequestHeaders().getFirst("X-Forwarded-For");
            if (forwarded == null || forwarded.isBlank()) {
                return peer;
            }
            String first = forwarded.split(",")[0].trim();
            return first.isEmpty() ? peer : first;
        }

        private boolean isTrustedProxy(String peer, List<String> proxies) {
            for (String proxy : proxies) {
                if (proxy == null || proxy.isBlank()) {
                    continue;
                }
                String candidate = proxy.trim();
                if (candidate.equals(peer)) {
                    return true;
                }
                if (candidate.contains("/") && cidrContains(candidate, peer)) {
                    return true;
                }
            }
            return false;
        }

        private boolean cidrContains(String cidr, String address) {
            try {
                String[] parts = cidr.split("/");
                byte[] network = java.net.InetAddress.getByName(parts[0]).getAddress();
                byte[] target = java.net.InetAddress.getByName(address).getAddress();
                if (network.length != target.length) {
                    return false;
                }
                int bits = Integer.parseInt(parts[1]);
                int fullBytes = bits / 8;
                int remainder = bits % 8;
                for (int i = 0; i < fullBytes; i++) {
                    if (network[i] != target[i]) {
                        return false;
                    }
                }
                if (remainder == 0) {
                    return true;
                }
                int mask = 0xFF << (8 - remainder);
                return (network[fullBytes] & mask) == (target[fullBytes] & mask);
            } catch (Exception e) {
                return false;
            }
        }

        private Map<String, List<String>> copyHeaders(Headers headers) {
            Map<String, List<String>> copy = new HashMap<>();
            headers.forEach((key, values) -> copy.put(key, List.copyOf(values)));
            return copy;
        }

        private void respond(HttpExchange exchange, WebhookResponse response) throws IOException {
            byte[] body = response.body();
            exchange.getResponseHeaders().set("Content-Type", response.contentType());
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(response.status(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            }
        }
    }

    /** Normalizes a path for comparisons (used by the command output). */
    public static String normalize(String path) {
        if (path == null) {
            return "/";
        }
        String value = path.trim().toLowerCase(Locale.ROOT);
        return value.startsWith("/") ? value : "/" + value;
    }
}
