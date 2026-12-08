# Public API

Everything below compiles against `SDonations-1.0.1-api.jar`. The API JAR contains only
`com.salkile.sdonations.api.**`; its compile dependencies are limited to the Bukkit/Adventure API that Paper
already provides, so you never bundle a second Adventure or Gson.

## 1. Add the dependency

Download `SDonations-1.0.1-api.jar` from the [releases page](https://github.com/salkile/SDonations/releases)
and install it into your local repository, or point Maven at it as a system/local dependency:

```bash
mvn install:install-file \
  -Dfile=SDonations-1.0.1-api.jar \
  -DgroupId=com.salkile -DartifactId=sdonations-api -Dversion=1.0.1 -Dpackaging=jar
```

```xml
<dependency>
  <groupId>com.salkile</groupId>
  <artifactId>sdonations-api</artifactId>
  <version>1.0.1</version>
  <scope>provided</scope>
</dependency>
```

`provided` is correct: SDonations is already on the server.

In your `plugin.yml`:

```yaml
depend: [ SDonations ]          # or softdepend + null checks
```

A complete, compiling project is in
[`examples/extension-example`](https://github.com/salkile/SDonations/tree/main/examples/extension-example).

## 2. Get the services



The API JAR (`SDonations-1.0.1-api.jar`) contains only `com.salkile.sdonations.api.**` and its compile
dependencies are limited to the Bukkit/Adventure API that Paper already provides.



```java
ServicesManager services = Bukkit.getServicesManager();
SDonationsApi api = services.load(SDonationsApi.class);
if (api == null) {
    getLogger().warning("SDonations is not installed");
    return;
}
```

Individual services are also registered on their own, so a plugin only interested in one of them can load
it directly: `ExtensionRegistry`, `TransactionService`, `AnnouncementService`, `SkinRenderer`.

### Available interfaces

| Interface | Purpose |
|---|---|
| `SDonationsApi` | entry point: version + all services |
| `ExtensionRegistry` | register connectors and reward types |
| `TransactionService` | read transactions, submit a normalized event |
| `AnnouncementService` | broadcast announcements, custom templates |
| `SkinRenderer` | render an 8×8 face, cached and asynchronous |
| `StoreConnector` | implement a new provider |
| `RewardType` | implement a new reward kind |

Events (Bukkit event bus, fired asynchronously):
`TransactionEvent.Received`, `TransactionEvent.Completed`, `TransactionEvent.Failed`,
`TransactionEvent.Reversed`.

### Example: a custom connector

```java
public final class MyStoreConnector implements StoreConnector {

    @Override
    public String key() {
        return "mystore";
    }

    @Override
    public String displayName() {
        return "My Store";
    }

    @Override
    public List<String> webhookPaths() {
        return List.of("/mystore/webhook");
    }

    @Override
    public boolean isReady() {
        return SECRET != null && !SECRET.isBlank();
    }

    @Override
    public Optional<String> configurationProblem() {
        return isReady() ? Optional.empty() : Optional.of("missing secret");
    }

    @Override
    public ConnectorResult handle(WebhookRequest request) {
        String provided = request.header("X-MyStore-Signature").orElse("");
        String expected = Crypto.hmacSha256Hex(SECRET, request.bodyAsString());
        if (!Crypto.constantTimeEquals(expected, provided)) {
            return ConnectorResult.rejected(WebhookResponse.unauthorized("bad signature"));
        }
        JsonObject payload = Json.parseObject(request.bodyAsString()).orElse(null);
        if (payload == null) {
            return ConnectorResult.rejected(WebhookResponse.badRequest("not json"));
        }
        PurchaseEvent event = new PurchaseEvent(
                key(),
                Json.string(payload, "id").orElseThrow(),
                TransactionKind.PURCHASE,
                Json.string(payload, "player").orElseThrow(),
                null,
                Json.decimal(payload, "total").orElse(BigDecimal.ZERO),
                Json.string(payload, "currency").orElse("USD"),
                List.of(Product.of(Json.string(payload, "sku").orElse("unknown"), "My product")),
                Instant.now(),
                Json.string(payload, "event_id").orElse(null),
                null,
                "mystore purchase");
        return ConnectorResult.of(event);
    }
}
```

Register it after SDonations has enabled:

```java
@EventHandler
public void onEnable(ServerLoadEvent event) {
    ExtensionRegistry registry = Bukkit.getServicesManager().load(ExtensionRegistry.class);
    if (registry != null) {
        registry.registerConnector(new MyStoreConnector());
    }
}
```

The connector immediately serves its path and benefits from validation, persistence, deduplication,
reward rules, announcements and Discord delivery — no core changes required.

### Example: a custom reward type

```java
public final class WebhookReward implements RewardType {

    @Override
    public String type() {
        return "MY_WEBHOOK";
    }

    @Override
    public void execute(RewardContext context) throws Exception {
        // context.payload() is already placeholder-expanded and comes from rewards.yml
        sendToMySystem(context.playerName(), context.transaction().transactionId(), context.payload());
    }
}
```

```yaml
# rewards.yml
rules:
  notify:
    commands:
      hook: { type: MY_WEBHOOK, command: "vip-granted" }
```

### Submitting an event outside a webhook

```java
TransactionService transactions = services.load(TransactionService.class);
transactions.submit(event).thenAccept(result -> result.ifPresent(tx ->
        getLogger().info("stored transaction " + tx.id())));
```

`submit` runs the complete pipeline: validation, deduplication, reward rules, announcements and Discord.
It is the recommended way to bridge a provider that cannot send webhooks.

### Skins

```java
SkinRenderer skins = services.load(SkinRenderer.class);
skins.renderFace("Notch", null).thenAccept(face ->
        Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage(face)));
```

`renderFace` never completes exceptionally: an unavailable skin yields the configured fallback.

## Lifecycle

- Load the services **after** SDonations has enabled: `ServerLoadEvent` with
  `event.getLoadType() == LoadType.SERVER_LOAD`, or in your `onEnable` with `depend: [ SDonations ]`.
- `getServicesManager().load(...)` returns `null` when the plugin is missing — always check, and prefer
  `softdepend` plus a null check if SDonations is optional for your plugin.
- The services you register (connectors, reward types) live for the server session. Registering the same
  key twice is refused with a warning rather than silently replacing.
- Announcement and skin calls are asynchronous. Hop back to the main thread with
  `Bukkit.getScheduler().runTask(...)` before sending messages to players.

## Gotchas

- **Never** take a command from an event payload. Reward commands come from `rewards.yml` only.
- `renderFace` never completes exceptionally; do not add your own fallback — configure `skin.fallback-rows`.
- `TransactionService.submit` runs the full pipeline, including rewards. Use it for a provider that cannot
  send webhooks, not as a test hook; for tests use `/sd simulate`.

---

<sub>Developed by tybakk (salkile).</sub>
