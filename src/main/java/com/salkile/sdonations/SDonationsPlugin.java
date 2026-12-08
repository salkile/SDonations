package com.salkile.sdonations;

import com.salkile.sdonations.announce.AnnouncementService;
import com.salkile.sdonations.api.SDonationsApi;
import com.salkile.sdonations.api.extension.ExtensionRegistry;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.skin.SkinRenderer;
import com.salkile.sdonations.command.SdCommand;
import com.salkile.sdonations.config.ConfigLoader;
import com.salkile.sdonations.config.Messages;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.discord.DiscordDelivery;
import com.salkile.sdonations.platform.Players;
import com.salkile.sdonations.reward.BukkitCommandRunner;
import com.salkile.sdonations.reward.RewardEngine;
import com.salkile.sdonations.reward.RevocationEngine;
import com.salkile.sdonations.config.SkinSettings;
import com.salkile.sdonations.platform.MainThreadExecutor;
import com.salkile.sdonations.skin.BedrockSkinSource;
import com.salkile.sdonations.skin.CachingSkinRenderer;
import com.salkile.sdonations.skin.MojangSkinSource;
import com.salkile.sdonations.skin.ProfileSkinSource;
import com.salkile.sdonations.skin.SkinGlyphs;
import com.salkile.sdonations.skin.SkinSource;
import com.salkile.sdonations.storage.SqliteStorage;
import com.salkile.sdonations.storage.Storage;
import com.salkile.sdonations.transaction.TransactionApi;
import com.salkile.sdonations.transaction.TransactionProcessor;
import com.salkile.sdonations.util.SdLog;
import com.salkile.sdonations.webhook.ConnectorManager;
import com.salkile.sdonations.webhook.WebhookServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SDonations 1.0.1 — donations and purchases platform for Paper.
 *
 * <p>Wiring order matters and is deliberate: storage first (so nothing can be lost), then services,
 * then the webhook listener, then recovery of whatever was interrupted by the previous shutdown.</p>
 */
public final class SDonationsPlugin extends JavaPlugin implements Listener {

    private SdLog log;
    private ConfigLoader configLoader;
    private volatile Messages messages;
    private volatile Settings settings;

    private SqliteStorage storage;
    private Players players;
    private ConnectorManager connectors;
    private TransactionProcessor processor;
    private RewardEngine rewards;
    private RevocationEngine revocations;
    private AnnouncementService announcements;
    private DiscordDelivery discord;
    private CachingSkinRenderer skins;
    private WebhookServer webhooks;
    private TransactionApi transactionApi;

    private HttpClient httpClient;
    private ExecutorService ioPool;
    private final AtomicBoolean reloading = new AtomicBoolean();
    private int recoveryTaskId = -1;

    @Override
    public void onEnable() {
        log = new SdLog(getLogger());
        configLoader = new ConfigLoader(this, log);
        settings = configLoader.load();
        messages = configLoader.messages();
        log.setDebug(settings.debug());

        try {
            storage = new SqliteStorage(settings.storage(), getDataFolder(), log);
            storage.initialize();
        } catch (Exception e) {
            log.error("SDonations could not open its database and will disable itself. "
                    + "Fix the storage settings in storage.yml.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        players = new Players(log);
        httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(2000, settings.skin().timeoutMs())))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        ioPool = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "SDonations-IO");
            thread.setDaemon(true);
            return thread;
        });

        connectors = new ConnectorManager(log, settings);
        BukkitCommandRunner commandRunner = new BukkitCommandRunner(this, players, log,
                settings.processing().commandTimeoutSeconds());
        rewards = new RewardEngine(this, storage, players, commandRunner, connectors, log);
        revocations = new RevocationEngine(storage, rewards, commandRunner, players, log);
        processor = new TransactionProcessor(this, storage, players, rewards, revocations, log);
        announcements = new AnnouncementService(this, buildSkinRenderer(), log);
        discord = new DiscordDelivery(storage, httpClient, log);
        transactionApi = new TransactionApi(this, storage, processor);

        processor.applySettings(settings);
        rewards.applySettings(settings);
        announcements.applySettings(settings);
        discord.applySettings(settings);

        // Publish the public API services.
        Bukkit.getServicesManager().register(SDonationsApi.class, new ApiFacade(), this, ServicePriority.Normal);
        Bukkit.getServicesManager().register(ExtensionRegistry.class, connectors, this, ServicePriority.Normal);
        Bukkit.getServicesManager().register(SkinRenderer.class, skins, this, ServicePriority.Normal);
        Bukkit.getServicesManager().register(
                com.salkile.sdonations.api.announce.AnnouncementService.class, announcements, this,
                ServicePriority.Normal);
        Bukkit.getServicesManager().register(com.salkile.sdonations.api.TransactionService.class,
                transactionApi, this, ServicePriority.Normal);

        webhooks = new WebhookServer(log, processor, connectors, settings);
        webhooks.start();

        PluginCommand command = getCommand("sd");
        if (command != null) {
            SdCommand executor = new SdCommand(this);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
            // Bukkit sends its own permission message before the executor runs. Ask it not to, so a
            // non-operator always receives the plugin's configured message (which, for
            // /sd test simulate, is the dedicated "you must be an operator" text).
            command.permissionMessage(Component.empty());
        }
        getServer().getPluginManager().registerEvents(this, this);
        startRecoveryTask();

        if (settings.processing().processOnStartup()) {
            processor.recover().thenAccept(count ->
                    log.info("Startup recovery finished: " + count + " reward operation(s) re-queued."));
            discord.recover().thenAccept(count -> {
                if (count > 0) {
                    log.info("Startup recovery: " + count + " pending Discord announcement(s) re-queued.");
                }
            });
        }

        log.info("SDonations " + getPluginMeta().getVersion() + " enabled (schema v"
                + SqliteStorage.SCHEMA_VERSION + ", " + settings.rewardRules().size() + " reward rule(s)).");
        for (String warning : settings.startupWarnings()) {
            log.warn("Configuration: " + warning);
        }
    }

    private SkinRenderer buildSkinRenderer() {
        SkinSettings skin = settings.skin();
        int timeoutMs = skin.timeoutMs();
        MainThreadExecutor mainThread = new MainThreadExecutor(this);
        List<SkinSource> sources = new java.util.ArrayList<>(3);

        // 1. The server's own profile cache. Fastest and always the real skin of an online player.
        //    The texture of a profile is not thread safe, so the read hops to the main thread and the PNG
        //    itself is downloaded here on the I/O worker.
        ProfileSkinSource.TextureLookup lookup = (name, uuid) -> {
            if (uuid == null || uuid.isBlank()) {
                return java.util.Optional.empty();
            }
            java.util.UUID parsed;
            try {
                parsed = java.util.UUID.fromString(uuid);
            } catch (IllegalArgumentException e) {
                return java.util.Optional.empty();
            }
            java.util.concurrent.CompletableFuture<java.util.Optional<ProfileSkinSource.TextureReference>> answer =
                    new java.util.concurrent.CompletableFuture<>();
            try {
                mainThread.execute(() -> answer.complete(players.skinTexture(parsed)));
            } catch (RuntimeException e) {
                return java.util.Optional.empty();
            }
            try {
                // Bounded: a laggy main thread must never block a skin lookup indefinitely.
                return answer.get(Math.min(timeoutMs, 3000), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return java.util.Optional.empty();
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                log.debug("Profile texture lookup timed out for {}", name);
                return java.util.Optional.empty();
            }
        };
        boolean fetchOnWorker = skin.provider().equals("auto") || skin.provider().equals("textures");
        if (fetchOnWorker) {
            sources.add(new ProfileSkinSource(ioPool, lookup, timeoutMs));
        }

        // 2. Bedrock players (Geyser/Floodgate) through the documented GeyserMC endpoint.
        if (skin.bedrockLookup()) {
            sources.add(new BedrockSkinSource(httpClient, ioPool, timeoutMs, log));
        }

        // 3. Public Mojang APIs. Slowest, works for offline players too.
        sources.add(new MojangSkinSource(httpClient, ioPool, timeoutMs, log));

        skins = new CachingSkinRenderer(skin, sources, ioPool, log);
        return skins;
    }

    private void startRecoveryTask() {
        long interval = Math.max(30, settings.processing().recoveryIntervalSeconds());
        recoveryTaskId = Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> {
            try {
                rewards.recoverQueue();
                discord.recover();
            } catch (RuntimeException e) {
                log.debug("Recovery pass failed: {}", e.getMessage());
            }
        }, interval * 20L, interval * 20L).getTaskId();
    }

    @Override
    public void onDisable() {
        if (recoveryTaskId != -1) {
            Bukkit.getScheduler().cancelTask(recoveryTaskId);
        }
        if (webhooks != null) {
            webhooks.stop();
        }
        if (processor != null) {
            processor.shutdown();
        }
        if (rewards != null) {
            rewards.shutdown();
        }
        if (discord != null) {
            discord.shutdown();
        }
        if (storage != null) {
            storage.close();
        }
        if (ioPool != null) {
            ioPool.shutdown();
            try {
                if (!ioPool.awaitTermination(5, TimeUnit.SECONDS)) {
                    ioPool.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Bukkit.getServicesManager().unregisterAll(this);
        log.info("SDonations disabled.");
    }

    /* ----------------------------------------------------------------- reload */

    /** Reloads every configuration file. The returned future completes with {@code true} on success. */
    public CompletableFuture<Boolean> reloadAll() {
        if (!reloading.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(false);
        }
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        try {
            Settings reloaded = configLoader.load();
            Messages reloadedMessages = configLoader.messages();
            this.settings = reloaded;
            this.messages = reloadedMessages;
            log.setDebug(reloaded.debug());
            processor.applySettings(reloaded);
            rewards.applySettings(reloaded);
            announcements.applySettings(reloaded);
            discord.applySettings(reloaded);
            skins.applySettings(reloaded.skin());
            connectors.applySettings(reloaded);
            webhooks.applySettings(reloaded, connectors);
            log.info("Configuration reloaded (" + reloaded.rewardRules().size() + " reward rule(s), "
                    + reloaded.connectors().size() + " connector(s)).");
            result.complete(true);
        } catch (RuntimeException e) {
            log.error("Configuration reload failed: " + e.getMessage(), e);
            result.complete(false);
        } finally {
            reloading.set(false);
        }
        return result;
    }

    /* ------------------------------------------------------------- accessors */

    public Settings settings() {
        return settings;
    }

    public Messages messages() {
        return messages;
    }

    public Storage storage() {
        return storage;
    }

    public ConnectorManager connectors() {
        return connectors;
    }

    public TransactionProcessor processor() {
        return processor;
    }

    public RewardEngine rewards() {
        return rewards;
    }

    public AnnouncementService announcements() {
        return announcements;
    }

    public DiscordDelivery discord() {
        return discord;
    }

    public SkinRenderer skinRenderer() {
        return skins;
    }

    public WebhookServer webhooks() {
        return webhooks;
    }

    public SdLog log() {
        return log;
    }

    public TransactionApi transactionApi() {
        return transactionApi;
    }

    public boolean toggleDebug() {
        boolean enabled = !log.isDebug();
        log.setDebug(enabled);
        return enabled;
    }

    public List<String> recentTransactionIds() {
        return storage.query(com.salkile.sdonations.storage.TransactionQuery.recent(20)).join().stream()
                .map(row -> String.valueOf(row.id()))
                .toList();
    }

    /* ------------------------------------------------------------- event bus */

    /** Fires the completion pipeline: Discord first (independent), then the Minecraft announcement. */
    @EventHandler
    public void onTransactionCompleted(com.salkile.sdonations.api.event.TransactionEvent.Completed event) {
        Transaction transaction = event.transaction();
        try {
            discord.enqueue(transaction);
        } catch (RuntimeException e) {
            log.error("Discord delivery could not be queued for transaction " + transaction.id()
                    + ": " + e.getMessage(), e);
        }
        try {
            announcements.announce(transaction);
        } catch (RuntimeException e) {
            log.error("Announcement failed for transaction " + transaction.id() + ": " + e.getMessage(), e);
        }
    }

    @EventHandler
    public void onTransactionReversed(com.salkile.sdonations.api.event.TransactionEvent.Reversed event) {
        log.info("Transaction " + event.transaction().transactionId() + " was reversed ("
                + event.transaction().status() + ").");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        String name = event.getPlayer().getName();
        String uuid = event.getPlayer().getUniqueId().toString();
        rewards.resumeForPlayer(name, uuid).thenAccept(count -> {
            if (count > 0) {
                event.getPlayer().sendMessage(MiniMessage.miniMessage().deserialize(
                        "<gray>You have <green>" + count + "</green> pending purchase reward(s) being delivered now.</gray>"));
            }
        });
        if (skins != null) {
            skins.invalidate(uuid);
        }
    }

    /* --------------------------------------------------------- test helpers */

    public void testDiscord(org.bukkit.command.CommandSender sender) {
        Transaction fake = new Transaction(0L, "manual", "discord-test-" + Instant.now().toEpochMilli(),
                com.salkile.sdonations.api.model.TransactionKind.PURCHASE,
                com.salkile.sdonations.api.model.TransactionStatus.COMPLETED, "salkile", null,
                java.math.BigDecimal.ONE, "BRL",
                List.of(new com.salkile.sdonations.api.model.Product("test", "SDonations test purchase", 1, null)),
                Instant.now(), Instant.now(), null, "test");
        discord.enqueue(fake);
    }

    /**
     * Diagnostic for the skin pipeline: prints the UUID used, which source answered, the texture size and the
     * rendered face with its colours, so a missing face can be traced instead of guessed.
     */
    public void testSkin(org.bukkit.command.CommandSender sender, String playerName) {
        String uuid = null;
        var online = players.online(playerName);
        if (online.isPresent()) {
            uuid = online.get().getUniqueId().toString();
        }
        String resolvedUuid = uuid;
        sender.sendMessage(MiniMessage.miniMessage().deserialize("<gray>Skin diagnostic for <white>"
                + playerName + "</white> (uuid: <white>" + (resolvedUuid == null ? "unknown, will ask Mojang" : resolvedUuid)
                + "</white>)</gray>"));
        skins.renderRows(playerName, resolvedUuid).thenAccept(rows -> Bukkit.getScheduler().runTask(this, () -> {
            boolean placeholder = skins.cachedFace(playerName, resolvedUuid).isEmpty();
            sender.sendMessage(MiniMessage.miniMessage().deserialize(placeholder
                    ? "<red>Source: placeholder</red> <gray>— no skin could be resolved. Check the console line "
                      + "'No skin could be resolved' and that the server can reach api.mojang.com and "
                      + "textures.minecraft.net.</gray>"
                    : "<green>Source: real skin</green> <gray>(" + rows.size() + " rows of "
                      + (rows.isEmpty() ? 0 : rows.getFirst().children().size()) + " pixels)</gray>"));
            for (var row : SkinGlyphs.fullBlockRows(rows)) {
                sender.sendMessage(row);
            }
        }));
    }

    /** Facade implementing the public API entry point. */
    private final class ApiFacade implements SDonationsApi {
        @Override
        public String version() {
            return getPluginMeta().getVersion();
        }

        @Override
        public ExtensionRegistry extensions() {
            return connectors;
        }

        @Override
        public com.salkile.sdonations.api.TransactionService transactions() {
            return transactionApi;
        }

        @Override
        public com.salkile.sdonations.api.announce.AnnouncementService announcements() {
            return announcements;
        }

        @Override
        public SkinRenderer skins() {
            return skins;
        }
    }
}
