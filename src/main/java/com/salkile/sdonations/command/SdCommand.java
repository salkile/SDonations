package com.salkile.sdonations.command;

import com.salkile.sdonations.SDonationsPlugin;
import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.config.Messages;
import com.salkile.sdonations.config.MessagesRef;
import com.salkile.sdonations.announce.AnnouncementService;
import com.salkile.sdonations.announce.SimulationPurchase;
import com.salkile.sdonations.config.RewardRule;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.storage.OperationRecord;
import com.salkile.sdonations.storage.OperationState;
import com.salkile.sdonations.storage.Storage;
import com.salkile.sdonations.storage.StoredTransaction;
import com.salkile.sdonations.storage.TransactionQuery;
import com.salkile.sdonations.util.Clock;
import com.salkile.sdonations.util.Placeholders;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * {@code /sd} command tree.
 *
 * <p>Every subcommand checks its own permission and never prints secrets: connector secrets and
 * Discord URLs are shown only as configured/not configured.</p>
 */
public final class SdCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("help", "version", "status", "providers", "queue",
            "history", "transaction", "retry", "rewards", "simulate", "test", "debug", "reload");

    /** Targets offered by {@code /sd test <target>}. */
    private static final List<String> TEST_TARGETS = List.of("simulate", "tebex", "centralcart", "craftingstore",
            "discord", "skin");

    private final SDonationsPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    public SdCommand(SDonationsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label,
                             @NotNull String[] args) {
        if (args.length == 0) {
            return help(sender);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        try {
            return switch (sub) {
                case "help", "?" -> help(sender);
                case "version" -> version(sender);
                case "status" -> status(sender);
                case "providers" -> providers(sender);
                case "queue" -> queue(sender);
                case "history" -> history(sender, args);
                case "transaction", "tx" -> transaction(sender, args);
                case "retry" -> retry(sender, args);
                case "rewards" -> rewards(sender);
                case "simulate" -> simulate(sender, args);
                case "test" -> test(sender, args);
                case "debug" -> debug(sender);
                case "reload" -> reload(sender);
                default -> {
                    plugin.messages().send(sender, MessagesRef.UNKNOWN_SUBCOMMAND, Map.of("input", sub));
                    yield true;
                }
            };
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Command /sd " + sub + " failed: " + e.getMessage());
            send(sender, "<red>An internal error occurred; see the console for details.</red>");
            return true;
        }
    }

    /* ------------------------------------------------------------- helpers */

    private boolean require(CommandSender sender, String permission) {
        if (sender.hasPermission("sdonations.admin") || sender.hasPermission(permission)) {
            return true;
        }
        plugin.messages().send(sender, MessagesRef.NO_PERMISSION, Map.of("permission", permission));
        return false;
    }

    private void send(CommandSender sender, String miniMessageText) {
        sender.sendMessage(miniMessage.deserialize(miniMessageText));
    }

    private Messages messages() {
        return plugin.messages();
    }

    /* ----------------------------------------------------------- subcommands */

    private boolean help(CommandSender sender) {
        messages().send(sender, MessagesRef.HELP_HEADER);
        for (String line : messages().rawList("command.help.lines")) {
            send(sender, line);
        }
        messages().send(sender, MessagesRef.HELP_FOOTER);
        return true;
    }

    private boolean version(CommandSender sender) {
        messages().send(sender, MessagesRef.VERSION, Map.of(
                "version", plugin.getPluginMeta().getVersion(),
                "api_version", plugin.getPluginMeta().getAPIVersion() == null ? "?" : plugin.getPluginMeta().getAPIVersion(),
                "server", plugin.getServer().getName() + " " + plugin.getServer().getVersion()));
        return true;
    }

    private boolean status(CommandSender sender) {
        if (!require(sender, "sdonations.admin")) {
            return true;
        }
        Settings settings = plugin.settings();
        Storage storage = plugin.storage();
        messages().send(sender, MessagesRef.STATUS_HEADER);
        line(sender, "Server", settings.serverName());
        line(sender, "Storage", settings.storage().type().toLowerCase(Locale.ROOT) + " ("
                + settings.storage().fileName() + "), schema v" + com.salkile.sdonations.storage.SqliteStorage.SCHEMA_VERSION);
        line(sender, "Webhook listener", plugin.webhooks().isRunning()
                ? "running on port " + plugin.webhooks().port() : "<red>stopped</red>");
        line(sender, "Transactions", storage.count().join() + " stored, "
                + storage.countByStatus("COMPLETED").join() + " completed, "
                + storage.countByStatus("FAILED").join() + " failed");
        line(sender, "Processing queue", plugin.processor().queued() + " queued, "
                + plugin.processor().processed() + " processed, " + plugin.processor().rejected() + " rejected");
        line(sender, "Reward queue", plugin.rewards().pendingCount() + " pending, "
                + plugin.rewards().executed() + " executed, " + plugin.rewards().failed() + " failed, "
                + plugin.rewards().deferred() + " deferred");
        line(sender, "Ambiguous operations", String.valueOf(storage.countOperationsInState("AMBIGUOUS").join()));
        line(sender, "Discord", settings.discord().isUsable()
                ? "enabled (" + plugin.discord().delivered() + " delivered, " + plugin.discord().failedCount() + " failed)"
                : "disabled");
        line(sender, "Skin renderer", settings.skin().enabled() ? "enabled (" + settings.skin().provider() + ")" : "disabled");
        line(sender, "Debug", settings.debug() ? "on" : "off");
        messages().send(sender, MessagesRef.STATUS_FOOTER);
        return true;
    }

    private void line(CommandSender sender, String key, String value) {
        sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <gray>" + key + ": <white>" + value + "</white>"));
    }

    private boolean providers(CommandSender sender) {
        if (!require(sender, "sdonations.providers")) {
            return true;
        }
        messages().send(sender, MessagesRef.PROVIDERS_HEADER);
        for (var connector : plugin.connectors().connectors()) {
            String state = connector.isReady()
                    ? "<green>ready</green>"
                    : "<red>" + com.salkile.sdonations.util.Text.stripTags(
                    connector.configurationProblem().orElse("not ready")) + "</red>";
            String paths = String.join(", ", connector.webhookPaths());
            sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <white>" + connector.displayName()
                    + "</white> <gray>(" + connector.key() + ") — " + state + " <dark_gray>" + paths));
        }
        String base = plugin.settings().webhook().enabled()
                ? "http://<server>:" + plugin.settings().webhook().port()
                : "<red>listener disabled</red>";
        messages().send(sender, MessagesRef.PROVIDERS_HINT, Map.of("base", base));
        return true;
    }

    private boolean queue(CommandSender sender) {
        if (!require(sender, "sdonations.queue")) {
            return true;
        }
        messages().send(sender, MessagesRef.QUEUE_HEADER);
        Storage storage = plugin.storage();
        for (String state : List.of("PENDING", "RETRY_PENDING", "DEFERRED_OFFLINE", "RUNNING", "AMBIGUOUS", "FAILED")) {
            sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <gray>" + state + ": <white>"
                    + storage.countOperationsInState(state).join()));
        }
        sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <gray>Discord queue: <white>"
                + plugin.discord().queueSize()));
        sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <gray>Processing queue: <white>"
                + plugin.processor().queued()));
        return true;
    }

    private boolean history(CommandSender sender, String[] args) {
        if (!require(sender, "sdonations.history")) {
            return true;
        }
        int page = 1;
        if (args.length > 1) {
            try {
                page = Math.max(1, Integer.parseInt(args[1]));
            } catch (NumberFormatException e) {
                messages().send(sender, MessagesRef.INVALID_ARGUMENT, Map.of("input", args[1]));
                return true;
            }
        }
        int limit = 8;
        int offset = (page - 1) * limit;
        List<StoredTransaction> rows = plugin.storage().query(new TransactionQuery(null, null, null, limit, offset)).join();
        if (rows.isEmpty()) {
            messages().send(sender, MessagesRef.HISTORY_EMPTY);
            return true;
        }
        messages().send(sender, MessagesRef.HISTORY_HEADER, Map.of("page", String.valueOf(page)));
        for (StoredTransaction row : rows) {
            sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <white>#" + row.id() + "</white> <gray>"
                    + row.provider() + " <white>" + row.playerName() + "</white> <gray>"
                    + row.toTransaction().productNames() + " <gold>" + formatAmount(row.amount(), row.currency())
                    + "</gold> " + statusColor(row.status().name()) + row.status()
                    + "</" + statusColorClose(row.status().name()) + "> <dark_gray>" + Clock.stamp(row.createdAt())));
        }
        return true;
    }

    private static String statusColor(String status) {
        return switch (status) {
            case "COMPLETED" -> "<green>";
            case "PARTIAL", "RETRY_PENDING", "AWAITING_PURCHASE" -> "<yellow>";
            case "FAILED", "REJECTED" -> "<red>";
            case "REFUNDED", "REVOKED", "CANCELLED" -> "<aqua>";
            default -> "<gray>";
        };
    }

    private static String statusColorClose(String status) {
        return statusColor(status).replace("<", "</");
    }

    private boolean transaction(CommandSender sender, String[] args) {
        if (!require(sender, "sdonations.history")) {
            return true;
        }
        if (args.length < 2) {
            messages().send(sender, MessagesRef.INVALID_ARGUMENT, Map.of("input", "/sd transaction <id>"));
            return true;
        }
        Optional<StoredTransaction> stored = resolveTransaction(args[1]);
        if (stored.isEmpty()) {
            messages().send(sender, MessagesRef.TRANSACTION_NOT_FOUND, Map.of("input", args[1]));
            return true;
        }
        StoredTransaction row = stored.get();
        messages().send(sender, MessagesRef.TRANSACTION_HEADER, Map.of("id", String.valueOf(row.id())));
        detail(sender, "Provider", row.provider());
        detail(sender, "Transaction", row.transactionId());
        detail(sender, "Kind", row.kind().name());
        detail(sender, "Status", row.status().name());
        detail(sender, "Player", row.playerName() + (row.playerUuid() == null ? "" : " (" + row.playerUuid() + ")"));
        detail(sender, "Amount", formatAmount(row.amount(), row.currency()));
        detail(sender, "Products", row.toTransaction().productNames());
        detail(sender, "Created", Clock.stamp(row.createdAt()));
        detail(sender, "Note", row.note() == null ? "-" : row.note());
        List<OperationRecord> operations = plugin.storage().operationsFor(row.id()).join();
        if (operations.isEmpty()) {
            detail(sender, "Rewards", "none recorded");
        } else {
            sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <gray>Reward operations:"));
            for (OperationRecord operation : operations) {
                sender.sendMessage(miniMessage.deserialize("<dark_gray>│   <white>" + operation.operationId()
                        + "</white> <gray>" + operation.kind() + "/" + operation.type() + " "
                        + statusColor(operation.state().name()) + operation.state()
                        + "</" + statusColorClose(operation.state().name()) + "> <dark_gray>"
                        + (operation.lastError() == null ? "" : operation.lastError())));
            }
        }
        return true;
    }

    private void detail(CommandSender sender, String key, String value) {
        sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <gray>" + key + ": <white>" + value + "</white>"));
    }

    private Optional<StoredTransaction> resolveTransaction(String input) {
        try {
            long id = Long.parseLong(input);
            return plugin.storage().findById(id).join();
        } catch (NumberFormatException ignored) {
            // fall through to provider:transaction-id form
        }
        String[] parts = input.split(":", 2);
        if (parts.length == 2) {
            return plugin.storage().findByKey(parts[0].toLowerCase(Locale.ROOT), parts[1]).join();
        }
        return Optional.empty();
    }

    private boolean retry(CommandSender sender, String[] args) {
        if (!require(sender, "sdonations.retry")) {
            return true;
        }
        if (args.length < 2) {
            messages().send(sender, MessagesRef.INVALID_ARGUMENT, Map.of("input", "/sd retry <id>"));
            return true;
        }
        Optional<StoredTransaction> stored = resolveTransaction(args[1]);
        if (stored.isEmpty()) {
            messages().send(sender, MessagesRef.TRANSACTION_NOT_FOUND, Map.of("input", args[1]));
            return true;
        }
        long id = stored.get().id();
        plugin.processor().retry(id).thenAccept(count -> {
            if (count == 0) {
                plugin.messages().send(sender, MessagesRef.RETRY_NOTHING);
            } else {
                plugin.messages().send(sender, MessagesRef.RETRY_QUEUED, Map.of("count", String.valueOf(count)));
            }
        });
        return true;
    }

    private boolean rewards(CommandSender sender) {
        if (!require(sender, "sdonations.rewards")) {
            return true;
        }
        List<RewardRule> rules = plugin.settings().rewardRules();
        if (rules.isEmpty()) {
            messages().send(sender, MessagesRef.REWARDS_EMPTY);
            return true;
        }
        messages().send(sender, MessagesRef.REWARDS_HEADER, Map.of("count", String.valueOf(rules.size())));
        for (RewardRule rule : rules) {
            String products = rule.productIds().isEmpty() ? "*" : String.join(", ", rule.productIds());
            sender.sendMessage(miniMessage.deserialize("<dark_gray>│ <white>" + rule.id() + "</white> <gray>"
                    + (rule.enabled() ? "<green>enabled</green>" : "<red>disabled</red>")
                    + " products=<white>" + products + "</white> commands=<white>"
                    + rule.operations().size() + "</white> revoke=<white>"
                    + (rule.revocation().enabled() ? rule.revocation().operations().size() + " cmd" : "off")
                    + "</white>"));
        }
        return true;
    }

    private boolean simulate(CommandSender sender, String[] args) {
        if (!require(sender, "sdonations.simulate")) {
            return true;
        }
        if (args.length < 4) {
            messages().send(sender, MessagesRef.INVALID_ARGUMENT,
                    Map.of("input", "/sd simulate <provider> <player> <product_id> [amount] [currency]"));
            return true;
        }
        String provider = args[1].toLowerCase(Locale.ROOT);
        if (!"manual".equals(provider) && !plugin.settings().isProviderEnabled(provider)) {
            messages().send(sender, MessagesRef.PROVIDER_DISABLED, Map.of("provider", provider,
                    "reason", "disabled in connectors.yml — use 'manual' to simulate without a provider"));
            return true;
        }
        String player = args[2];
        String productId = args[3];
        BigDecimal amount = BigDecimal.ZERO;
        String currency = "BRL";
        if (args.length > 4) {
            try {
                amount = new BigDecimal(args[4].replace(",", "."));
            } catch (NumberFormatException e) {
                messages().send(sender, MessagesRef.INVALID_ARGUMENT, Map.of("input", args[4]));
                return true;
            }
        }
        if (args.length > 5) {
            currency = args[5].toUpperCase(Locale.ROOT);
        }
        PurchaseEvent event = new PurchaseEvent(provider, "sim-" + System.currentTimeMillis(),
                TransactionKind.PURCHASE, player, null, amount, currency,
                List.of(new Product(productId, displayProductName(productId), 1, amount)),
                Instant.now(), "sim-" + System.nanoTime(), null, "simulated via /sd simulate");
        plugin.processor().accept(event).thenAccept(result -> {
            if (result.isEmpty()) {
                plugin.messages().send(sender, MessagesRef.SIMULATE_FAILED);
            } else {
                plugin.messages().send(sender, MessagesRef.SIMULATE_SENT,
                        Map.of("id", String.valueOf(result.get().id()), "player", player, "product", productId));
            }
        });
        return true;
    }

    private String displayProductName(String productId) {
        String alias = plugin.settings().productAliases().get(productId);
        return alias == null ? productId : alias;
    }

    private boolean test(CommandSender sender, String[] args) {
        if (!require(sender, "sdonations.test")) {
            return true;
        }
        String provider = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : null;
        if ("simulate".equals(provider)) {
            return testSimulate(sender, args);
        }
        if (provider != null && plugin.connectors().connector(provider).isEmpty()
                && !provider.equals("discord") && !provider.equals("skin")) {
            messages().send(sender, MessagesRef.PROVIDER_UNKNOWN, Map.of("provider", provider));
            return true;
        }
        if ("discord".equals(provider)) {
            List<String> problems = plugin.discord().validate();
            if (problems.isEmpty()) {
                messages().send(sender, MessagesRef.TEST_SENT, Map.of("provider", "discord"));
                plugin.testDiscord(sender);
            } else {
                messages().send(sender, MessagesRef.TEST_FAILED,
                        Map.of("provider", "discord", "reason", String.join(", ", problems)));
            }
            return true;
        }
        if ("skin".equals(provider)) {
            String target = args.length > 2 ? args[2] : (sender instanceof Player player ? player.getName() : "Notch");
            plugin.testSkin(sender, target);
            return true;
        }
        if (provider == null) {
            messages().send(sender, MessagesRef.INVALID_ARGUMENT,
                    Map.of("input", "/sd test <simulate|tebex|centralcart|craftingstore|discord|skin> [player]"));
            return true;
        }
        var connector = plugin.connectors().connector(provider).orElse(null);
        if (connector == null) {
            messages().send(sender, MessagesRef.PROVIDER_UNKNOWN, Map.of("provider", provider));
            return true;
        }
        if (!connector.isReady()) {
            messages().send(sender, MessagesRef.PROVIDER_DISABLED, Map.of("provider", provider,
                    "reason", connector.configurationProblem().orElse("not configured")));
            return true;
        }
        messages().send(sender, MessagesRef.TEST_SENT, Map.of("provider", connector.displayName()));
        send(sender, "<gray>Endpoint: <white>" + String.join(", ", connector.webhookPaths())
                + "</white> — send a signed request with your store's test button.</gray>");
        return true;
    }


    /**
     * {@code /sd test simulate} — renders a purchase announcement for the sender's own player.
     *
     * <p>Presentation only. The synthetic transaction built here is never inserted into the database,
     * never queued by the transaction processor, never processed by the reward or revocation engines,
     * never turned into a Bukkit transaction event and never sent to Discord. The only collaborator
     * touched is {@link AnnouncementService}, so the output is identical to a real purchase: same
     * filters, same templates, same placeholders, same skin renderer and cache, same sound,
     * title and action bar.</p>
     */
    private boolean testSimulate(CommandSender sender, String[] args) {
        // Operators only, and the check runs before anything else so a non-op learns nothing about state.
        if (!(sender instanceof Player player) || !player.isOp()) {
            if (sender instanceof Player) {
                messages().send(sender, MessagesRef.SIMULATE_NO_PERMISSION);
            } else {
                // The console has no skin, so the command is meaningless there.
                messages().send(sender, MessagesRef.SIMULATE_PLAYERS_ONLY);
            }
            return true;
        }
        Settings settings = plugin.settings();
        if (!settings.announcements().enabled()) {
            messages().send(sender, MessagesRef.SIMULATE_DISABLED);
            return true;
        }

        BigDecimal amount = SimulationPurchase.DEFAULT_AMOUNT;
        if (args.length > 2) {
            try {
                amount = new BigDecimal(args[2].replace(",", "."));
                if (amount.signum() < 0) {
                    amount = SimulationPurchase.DEFAULT_AMOUNT;
                }
            } catch (NumberFormatException e) {
                messages().send(sender, MessagesRef.SIMULATE_INVALID_AMOUNT, Map.of("input", args[2]));
                return true;
            }
        }
        // Optional: a real product id lets an administrator preview a product-specific template.
        String productId = args.length > 3 && !args[3].isBlank()
                ? args[3].trim() : SimulationPurchase.DEFAULT_PRODUCT_ID;
        String productName = SimulationPurchase.resolveName(productId, null, settings.productAliases());

        // The sender is online by definition, so their real UUID is available for the skin lookup.
        Transaction simulation = SimulationPurchase.create(player.getName(), player.getUniqueId().toString(),
                productId, productName, amount, SimulationPurchase.DEFAULT_CURRENCY,
                SimulationPurchase.DEFAULT_PROVIDER, settings.productAliases());

        messages().send(sender, MessagesRef.SIMULATE_STARTED, Map.of(
                "product", productName,
                "amount", amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(),
                "currency", simulation.currency()));

        plugin.announcements().preview(simulation).whenComplete((outcome, error) -> {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (error != null) {
                    plugin.getLogger().warning("Purchase simulation failed: " + error.getMessage());
                    plugin.messages().send(sender, MessagesRef.SIMULATE_FAILED);
                    return;
                }
                if (outcome == AnnouncementService.PreviewOutcome.SUPPRESSED_BY_FILTER) {
                    plugin.messages().send(sender, MessagesRef.SIMULATE_FILTERED,
                            Map.of("product", productName));
                    return;
                }
                if (outcome == AnnouncementService.PreviewOutcome.FAILED) {
                    plugin.messages().send(sender, MessagesRef.SIMULATE_FAILED);
                    return;
                }
                plugin.messages().send(sender, MessagesRef.SIMULATE_COMPLETED);
                plugin.log().debug("Purchase simulation rendered for {} ({}), transaction id {}",
                        player.getName(), productName, simulation.transactionId());
            });
        });
        return true;
    }

    private boolean debug(CommandSender sender) {
        if (!require(sender, "sdonations.debug")) {
            return true;
        }
        boolean enabled = plugin.toggleDebug();
        messages().send(sender, MessagesRef.DEBUG_TOGGLED, Map.of("state", enabled ? "enabled" : "disabled"));
        return true;
    }

    private boolean reload(CommandSender sender) {
        if (!require(sender, "sdonations.reload")) {
            return true;
        }
        messages().send(sender, MessagesRef.RELOAD_START);
        plugin.reloadAll().thenAccept(success -> {
            if (success) {
                plugin.messages().send(sender, MessagesRef.RELOAD_DONE);
            } else {
                plugin.messages().send(sender, MessagesRef.RELOAD_FAILED);
            }
        });
        return true;
    }

    /* -------------------------------------------------------- tab completion */

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return filter(SUBCOMMANDS, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "transaction", "retry" -> filter(plugin.recentTransactionIds(), args[1]);
                case "test" -> filter(TEST_TARGETS, args[1]);
                case "simulate" -> filter(List.of("tebex", "centralcart", "craftingstore", "manual"), args[1]);
                default -> List.of();
            };
        }
        if (args.length == 3 && sub.equals("simulate")) {
            return filter(plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList(), args[2]);
        }
        if (args.length == 4 && sub.equals("simulate")) {
            return filter(plugin.settings().productAliases().keySet().stream().toList(), args[3]);
        }
        if (sub.equals("test") && args.length >= 3 && "simulate".equalsIgnoreCase(args[1])) {
            if (args.length == 3) {
                return filter(List.of(SimulationPurchase.DEFAULT_AMOUNT.toPlainString()), args[2]);
            }
            if (args.length == 4) {
                return filter(plugin.settings().productAliases().keySet().stream().toList(), args[3]);
            }
        }
        return List.of();
    }

    private static List<String> filter(List<String> options, String prefix) {
        String normalized = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(normalized)) {
                result.add(option);
            }
        }
        return result;
    }

    /** Formats an amount with its currency for command output. */
    public static String formatAmount(BigDecimal amount, String currency) {
        if (amount == null) {
            return "-";
        }
        return amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
                + " " + (currency == null ? "" : currency.toUpperCase(Locale.ROOT));
    }

    /** Unused placeholder kept so the compiler keeps the import list honest. */
    @SuppressWarnings("unused")
    private static Map<String, String> emptyPlaceholders() {
        return new HashMap<>();
    }

    @SuppressWarnings("unused")
    private static Component unusedComponent() {
        return Component.empty();
    }
}
