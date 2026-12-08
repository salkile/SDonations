package com.salkile.sdonations.config;

import com.salkile.sdonations.util.SdLog;
import com.salkile.sdonations.util.Yamls;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loads {@code config.yml}, {@code connectors.yml}, {@code discord.yml}, {@code announcements.yml},
 * {@code rewards.yml}, {@code storage.yml} and {@code messages.yml}.
 *
 * <p>Every bundled file is written on first start. Validation never throws: unusable values are
 * replaced by safe defaults and reported as startup warnings, so a typo cannot keep the server
 * down.</p>
 */
public final class ConfigLoader {

    /**
     * Default in-game announcement: a single template with three logical lines around {@code {head}}.
     *
     * <p>Written as an explicit newline-joined string so it cannot be broken by YAML block scalar
     * indentation, and so the same text can be documented in {@code announcements.yml}.</p>
     */
    private static final String DEFAULT_CHAT = String.join("\n",
            "<dark_gray>       </dark_gray><gradient:#2ecc71:#a8ff78><bold>\u2726 NOVA COMPRA \u2726</bold></gradient>",
            "{head}  <white><bold>{player}</bold></white> <gray>adquiriu</gray> <gold><bold>{product}</bold></gold>",
            "        <gray>por</gray> <green><bold>{amount} {currency}</bold></green><dark_gray>!</dark_gray>",
            "        <green>Solte </green><white><bold>GG</bold></white><green> para comemorar!</green>");

    private final JavaPlugin plugin;
    private final SdLog log;

    private YamlConfiguration messagesConfig;
    private YamlConfiguration messagesDefaults;

    public ConfigLoader(JavaPlugin plugin, SdLog log) {
        this.plugin = plugin;
        this.log = log;
    }

    public Messages messages() {
        YamlConfiguration defaults = new YamlConfiguration();
        try {
            defaults.loadFromString(defaults());
        } catch (Exception e) {
            log.warn("Could not parse bundled messages.yml: " + e.getMessage());
        }
        return new Messages(messagesConfig == null ? defaults : messagesConfig, defaults);
    }

    public Settings load() {
        List<String> warnings = new ArrayList<>();

        YamlConfiguration config = loadFile("config.yml", "config.yml");
        YamlConfiguration storage = loadFile("storage.yml", "storage.yml");
        YamlConfiguration connectors = loadFile("connectors.yml", "connectors.yml");
        YamlConfiguration discord = loadFile("discord.yml", "discord.yml");
        YamlConfiguration announcements = loadFile("announcements.yml", "announcements.yml");
        YamlConfiguration rewards = loadFile("rewards.yml", "rewards.yml");
        messagesConfig = loadFile("messages.yml", "messages.yml");
        messagesDefaults = new YamlConfiguration();
        try {
            messagesDefaults.loadFromString(defaults());
        } catch (Exception e) {
            warnings.add("Bundled messages.yml could not be parsed: " + e.getMessage());
        }

        String language = Yamls.string(config, "language", "en");
        if (!language.equalsIgnoreCase("en")) {
            warnings.add("Language '" + language + "' has no bundled translation; falling back to English text.");
        }
        boolean debug = Yamls.bool(config, "debug", false);
        String serverName = Yamls.string(config, "server-name", "Minecraft Server");
        if (serverName.isBlank()) {
            serverName = "Minecraft Server";
        }

        StorageSettings storageSettings = new StorageSettings(
                Yamls.string(storage, "type", "sqlite"),
                Yamls.string(storage, "sqlite.file", "sdonations.db"),
                Yamls.integer(storage, "sqlite.busy-timeout-ms", 5000),
                Yamls.integer(storage, "history.retention-days", 0)
        );
        if (!"sqlite".equalsIgnoreCase(storageSettings.type())) {
            warnings.add("storage.yml: type '" + storageSettings.type()
                    + "' is not implemented in 1.0.0 (sqlite only). Falling back to sqlite.");
            storageSettings = new StorageSettings("sqlite", storageSettings.fileName(),
                    storageSettings.busyTimeoutMs(), storageSettings.historyRetentionDays());
        }

        ConfigurationSection processingSection = config.getConfigurationSection("processing");
        ProcessingSettings processing = new ProcessingSettings(
                clamp(Yamls.integer(processingSection, "queue-capacity", 1000), 10, 100_000),
                clamp(Yamls.integer(processingSection, "workers", 2), 1, 16),
                clamp(Yamls.integer(processingSection, "reward-queue-capacity", 2000), 10, 100_000),
                clamp(Yamls.integer(processingSection, "reward-workers", 1), 1, 16),
                clamp(Yamls.integer(processingSection, "max-attempts", 5), 1, 20),
                clamp(Yamls.integer(processingSection, "base-retry-seconds", 30), 1, 3600),
                clamp(Yamls.integer(processingSection, "max-retry-seconds", 1800), 1, 86_400),
                Math.max(30, Yamls.integer(processingSection, "recovery-interval-seconds", 300)),
                Yamls.bool(processingSection, "process-pending-on-startup", true),
                clamp(Yamls.integer(processingSection, "command-timeout-seconds", 30), 5, 600)
        );

        ConfigurationSection webhookSection = config.getConfigurationSection("webhooks");
        List<String> trustedProxies = Yamls.stringList(webhookSection, "trusted-proxies");
        List<String> tebexIps = Yamls.stringList(webhookSection, "tebex-sender-ips");
        if (tebexIps.isEmpty()) {
            tebexIps = List.of("18.209.80.3", "54.87.231.232");
        }
        WebhookSettings webhook = new WebhookSettings(
                Yamls.bool(webhookSection, "enabled", true),
                Yamls.string(webhookSection, "bind-address", "0.0.0.0"),
                clamp(Yamls.integer(webhookSection, "port", 8089), 1, 65_535),
                clamp(Yamls.integer(webhookSection, "max-body-bytes", 262_144), 1024, 4_194_304),
                clamp(Yamls.integer(webhookSection, "signature-tolerance-seconds", 300), 0, 86_400),
                trustedProxies,
                tebexIps,
                Yamls.bool(webhookSection, "require-tebex-source-ip", true),
                Yamls.stringList(webhookSection, "craftingstore-sender-ips"),
                Yamls.bool(webhookSection, "require-craftingstore-source-ip", false)
        );
        if (webhook.trustedProxies().isEmpty()) {
            log.debug("No trusted proxies configured: X-Forwarded-For is ignored for security.");
        }

        Map<String, ConnectorSettings> connectorSettings = readConnectors(connectors, warnings);

        DiscordSettings discordSettings = readDiscord(discord, warnings);
        SkinSettings skinSettings = readSkin(config, warnings);
        AnnouncementSettings announcementSettings = readAnnouncements(announcements, warnings);
        List<RewardRule> rewardRules = readRewards(rewards, warnings);

        Map<String, String> aliases = new LinkedHashMap<>();
        ConfigurationSection aliasSection = rewards.getConfigurationSection("product-aliases");
        if (aliasSection != null) {
            for (String key : aliasSection.getKeys(false)) {
                String value = aliasSection.getString(key, key);
                aliases.put(key.trim(), value);
            }
        }

        boolean allowOffline = Yamls.bool(rewards, "players.allow-offline", true);
        boolean requireKnown = Yamls.bool(rewards, "players.require-known-player", false);

        for (String warning : warnings) {
            log.warn(warning);
        }
        return new Settings(language, debug, serverName, storageSettings, processing, webhook,
                connectorSettings, discordSettings, skinSettings, announcementSettings, rewardRules,
                allowOffline, requireKnown, aliases, warnings);
    }

    private Map<String, ConnectorSettings> readConnectors(YamlConfiguration yaml, List<String> warnings) {
        Map<String, ConnectorSettings> result = new LinkedHashMap<>();
        ConfigurationSection providers = yaml.getConfigurationSection("providers");
        if (providers == null) {
            warnings.add("connectors.yml has no 'providers' section: all connectors are disabled.");
            return result;
        }
        for (String key : providers.getKeys(false)) {
            ConfigurationSection section = providers.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            boolean enabled = Yamls.bool(section, "enabled", false);
            String secret = Yamls.string(section, "secret", "");
            String path = Yamls.string(section, "path", "");
            Map<String, Object> extra = new LinkedHashMap<>();
            for (String extraKey : section.getKeys(false)) {
                if (!List.of("enabled", "secret", "path").contains(extraKey)) {
                    extra.put(extraKey, section.get(extraKey));
                }
            }
            if (enabled && (secret == null || secret.isBlank())) {
                warnings.add("connectors.yml: provider '" + key
                        + "' is enabled without a secret; it will reject every webhook until configured.");
            }
            result.put(key.toLowerCase(Locale.ROOT), new ConnectorSettings(key.toLowerCase(Locale.ROOT),
                    enabled, secret, path.isBlank() ? null : path, extra));
        }
        return result;
    }

    private DiscordSettings readDiscord(YamlConfiguration yaml, List<String> warnings) {
        String url = Yamls.string(yaml, "webhook-url", "");
        if (!url.isBlank() && !url.startsWith("https://")) {
            warnings.add("discord.yml: webhook-url must be an https Discord webhook URL; delivery disabled.");
            url = "";
        }
        DiscordSettings settings = new DiscordSettings(
                Yamls.bool(yaml, "enabled", false),
                url,
                Yamls.string(yaml, "username", "SDonations"),
                Yamls.string(yaml, "avatar-url", ""),
                Yamls.string(yaml, "store-url", ""),
                Yamls.string(yaml, "store-label", "Visit our store"),
                Yamls.string(yaml, "embed-color", "#2ecc71"),
                clamp(Yamls.integer(yaml, "timeout-ms", 8000), 1000, 30_000),
                clamp(Yamls.integer(yaml, "max-attempts", 4), 1, 10),
                clamp(Yamls.integer(yaml, "queue-capacity", 500), 10, 10_000),
                clamp(Yamls.integer(yaml, "workers", 1), 1, 8),
                Yamls.bool(yaml, "include-player-head", true),
                Yamls.string(yaml, "title", "New purchase! {head}"),
                Yamls.string(yaml, "description",
                        "**{player}** just purchased **{product}**!\nAmount: **{amount} {currency}**\nProvider: `{provider_name}`"),
                Yamls.string(yaml, "footer", "{server} · {date} {time}"),
                Yamls.bool(yaml, "mention-everyone", false)
        );
        if (settings.enabled() && !settings.isUsable()) {
            warnings.add("discord.yml: enabled but webhook-url is missing or invalid; Discord delivery disabled.");
        }
        return settings;
    }

    private SkinSettings readSkin(YamlConfiguration config, List<String> warnings) {
        ConfigurationSection section = config.getConfigurationSection("skin");
        String provider = Yamls.string(section, "provider", "auto").toLowerCase(Locale.ROOT);
        if (!List.of("auto", "mojang", "textures").contains(provider)) {
            warnings.add("config.yml: skin.provider '" + provider + "' unknown; using 'auto'.");
            provider = "auto";
        }
        List<String> fallback = Yamls.stringList(section, "fallback-rows");
        if (fallback.isEmpty()) {
            fallback = List.of("<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█",
                    "<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█",
                    "<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█",
                    "<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█",
                    "<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█",
                    "<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█",
                    "<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█",
                    "<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█<#27ae60>█<#2ecc71>█");
        }
        return new SkinSettings(
                Yamls.bool(section, "enabled", true),
                provider,
                clamp(Yamls.integer(section, "cache-minutes", 240), 1, 10_080),
                clamp(Yamls.integer(section, "negative-cache-minutes", 10), 1, 1440),
                clamp(Yamls.integer(section, "timeout-ms", 5000), 500, 30_000),
                fallback,
                Yamls.bool(section, "bedrock-lookup", true),
                clamp(Yamls.integer(section, "max-concurrent-lookups", 4), 1, 32)
        );
    }

    private AnnouncementSettings readAnnouncements(YamlConfiguration yaml, List<String> warnings) {
        ConfigurationSection filtersSection = yaml.getConfigurationSection("filters");
        AnnouncementSettings.Filters filters = new AnnouncementSettings.Filters(
                Yamls.bool(filtersSection, "enabled", true),
                Yamls.stringList(filtersSection, "include-product-ids"),
                Yamls.stringList(filtersSection, "exclude-product-ids"),
                Yamls.stringList(filtersSection, "include-product-names"),
                Yamls.stringList(filtersSection, "exclude-product-names"),
                Yamls.stringList(filtersSection, "include-providers"),
                Yamls.stringList(filtersSection, "exclude-providers")
        );
        Map<String, AnnouncementSettings.TemplateOverride> templates = new LinkedHashMap<>();
        ConfigurationSection templatesSection = yaml.getConfigurationSection("templates");
        if (templatesSection != null) {
            for (String key : templatesSection.getKeys(false)) {
                ConfigurationSection section = templatesSection.getConfigurationSection(key);
                if (section == null) {
                    continue;
                }
                String match = Yamls.string(section, "match", key);
                templates.put(key.toLowerCase(Locale.ROOT), new AnnouncementSettings.TemplateOverride(
                        match,
                        Yamls.string(section, "chat", ""),
                        Yamls.string(section, "title", ""),
                        Yamls.string(section, "action-bar", ""),
                        Yamls.string(section, "sound", "")
                ));
            }
        }
        String sound = Yamls.string(yaml, "sound.sound", "entity.player.levelup");
        String chat = Yamls.string(yaml, "chat", DEFAULT_CHAT);
        if (chat == null || chat.isBlank()) {
            warnings.add("announcements.yml: 'chat' is empty, so no purchase message is broadcast in game.");
        }
        String headPosition = Yamls.string(yaml, "head.position", "left").toLowerCase(Locale.ROOT);
        if (!List.of("left", "right").contains(headPosition)) {
            warnings.add("announcements.yml: head.position '" + headPosition + "' is unknown; using 'left'.");
            headPosition = "left";
        }
        AnnouncementSettings settings = new AnnouncementSettings(
                Yamls.bool(yaml, "enabled", true),
                chat,
                Yamls.string(yaml, "title", ""),
                Yamls.string(yaml, "subtitle", ""),
                Math.max(0, Yamls.integer(yaml, "title-times.fade-in", 10)),
                Math.max(20, Yamls.integer(yaml, "title-times.stay", 60)),
                Math.max(0, Yamls.integer(yaml, "title-times.fade-out", 10)),
                Yamls.string(yaml, "action-bar", ""),
                sound,
                (float) Yamls.decimal(yaml, "sound.volume", 0.7),
                (float) Yamls.decimal(yaml, "sound.pitch", 1.2),
                Yamls.string(yaml, "particle", ""),
                Yamls.string(yaml, "permission-visibility", ""),
                Yamls.bool(yaml, "log-to-console", true),
                filters,
                templates,
                headPosition,
                Math.max(0, Yamls.integer(yaml, "head.gap", 2)),
                Yamls.bool(yaml, "spacing.blank-line-above", false),
                Yamls.bool(yaml, "spacing.blank-line-below", false)
        );
        return settings;
    }

    private List<RewardRule> readRewards(YamlConfiguration yaml, List<String> warnings) {
        List<RewardRule> rules = new ArrayList<>();
        ConfigurationSection rulesSection = yaml.getConfigurationSection("rules");
        if (rulesSection == null) {
            return rules;
        }
        for (String key : rulesSection.getKeys(false)) {
            ConfigurationSection section = rulesSection.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            List<RewardOperation> operations = readOperations(section.getConfigurationSection("commands"), key, warnings);
            List<RewardOperation> revocations = readOperations(section.getConfigurationSection("revoke"), key, warnings);
            ConfigurationSection revocationSection = section.getConfigurationSection("revocation");
            RevocationSettings revocation = new RevocationSettings(
                    Yamls.bool(revocationSection, "enabled", !revocations.isEmpty()),
                    Yamls.bool(revocationSection, "on-refund", true),
                    Yamls.bool(revocationSection, "on-chargeback", true),
                    Yamls.bool(revocationSection, "on-subscription-end", true),
                    Yamls.bool(revocationSection, "on-cancellation", false),
                    revocations,
                    Yamls.bool(revocationSection, "notify-player", true),
                    Yamls.bool(revocationSection, "notify-admins", true)
            );
            BigDecimal minAmount = BigDecimal.valueOf(Yamls.decimal(section, "min-amount", 0));
            RewardRule rule = new RewardRule(
                    key,
                    Yamls.bool(section, "enabled", true),
                    Yamls.stringList(section, "product-ids"),
                    Yamls.stringList(section, "product-names"),
                    Yamls.stringList(section, "providers"),
                    minAmount,
                    operations,
                    revocation
            );
            if (rule.enabled() && operations.isEmpty()) {
                warnings.add("rewards.yml: rule '" + key + "' has no commands and does nothing.");
            }
            rules.add(rule);
        }
        return rules;
    }

    private List<RewardOperation> readOperations(ConfigurationSection section, String ruleId, List<String> warnings) {
        List<RewardOperation> operations = new ArrayList<>();
        if (section == null) {
            return operations;
        }
        int index = 0;
        // Either a simple string list or a list of maps with type/payload/delay/offline.
        if (section.isList("operations")) {
            List<?> raw = section.getList("operations", List.of());
            for (Object element : raw) {
                if (element instanceof String text) {
                    operations.add(new RewardOperation(ruleId + "-" + (++index), "CONSOLE", text, 0, "QUEUE"));
                } else if (element instanceof Map<?, ?> rawMap) {
                    Map<String, Object> map = new LinkedHashMap<>();
                    rawMap.forEach((key, value) -> map.put(String.valueOf(key), value));
                    String type = String.valueOf(map.getOrDefault("type", "CONSOLE")).toUpperCase(Locale.ROOT);
                    String payload = String.valueOf(map.getOrDefault("payload", ""));
                    int delay = map.get("delay-seconds") instanceof Number number ? number.intValue() : 0;
                    String offline = String.valueOf(map.getOrDefault("offline", "QUEUE")).toUpperCase(Locale.ROOT);
                    if (payload.isBlank()) {
                        warnings.add("rewards.yml: rule '" + ruleId + "' has an empty payload, skipped.");
                        continue;
                    }
                    operations.add(new RewardOperation(ruleId + "-" + (++index), type, payload, Math.max(0, delay), offline));
                }
            }
            return operations;
        }
        for (String key : section.getKeys(false)) {
            if (section.isString(key)) {
                operations.add(new RewardOperation(ruleId + "-" + (++index), "CONSOLE", section.getString(key, ""), 0, "QUEUE"));
                continue;
            }
            ConfigurationSection entry = section.getConfigurationSection(key);
            if (entry == null) {
                continue;
            }
            // Object form: commands.<name>: {command: "...", delay: 5, type: CONSOLE, offline: QUEUE}
            String payload = Yamls.string(entry, "payload", Yamls.string(entry, "command", ""));
            if (payload.isBlank()) {
                warnings.add("rewards.yml: rule '" + ruleId + "' entry '" + key + "' has no payload, skipped.");
                continue;
            }
            String type = Yamls.string(entry, "type", "CONSOLE").toUpperCase(Locale.ROOT);
            int delay = Yamls.integer(entry, "delay-seconds", Yamls.integer(entry, "delay", 0));
            String offline = Yamls.string(entry, "offline", "QUEUE").toUpperCase(Locale.ROOT);
            operations.add(new RewardOperation(ruleId + "-" + key, type, payload, Math.max(0, delay), offline));
        }
        return operations;
    }

    private YamlConfiguration loadFile(String fileName, String resourceName) {
        File file = new File(plugin.getDataFolder(), fileName);
        if (!file.exists()) {
            plugin.saveResource(resourceName, false);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        try {
            yaml.load(file);
        } catch (Exception e) {
            log.error("Could not load " + fileName + ": " + e.getMessage()
                    + " — the bundled defaults are used for this file.", e);
            try {
                yaml.loadFromString(defaults());
            } catch (Exception ignored) {
                // the file stays empty; defaults are applied by the accessors above
            }
        }
        return yaml;
    }

    private String defaults() {
        try (var stream = plugin.getResource("messages.yml")) {
            if (stream == null) {
                return "";
            }
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
