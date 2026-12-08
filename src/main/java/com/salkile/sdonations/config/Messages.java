package com.salkile.sdonations.config;

import com.salkile.sdonations.util.Placeholders;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.List;
import java.util.Map;

/**
 * Reloadable message catalogue backed by {@code messages.yml}.
 *
 * <p>Templates are MiniMessage. Missing keys fall back to the bundled defaults so a partially
 * translated file never produces empty output.</p>
 */
public final class Messages {

    private final YamlConfiguration config;
    private final YamlConfiguration defaults;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final String prefix;

    public Messages(YamlConfiguration config, YamlConfiguration defaults) {
        this.config = config;
        this.defaults = defaults;
        this.prefix = raw("prefix");
    }

    public String raw(String key) {
        String value = config.getString(key);
        if (value == null && defaults != null) {
            value = defaults.getString(key);
        }
        return value == null ? "" : value;
    }

    public List<String> rawList(String key) {
        if (config.isList(key)) {
            return config.getStringList(key);
        }
        if (defaults != null && defaults.isList(key)) {
            return defaults.getStringList(key);
        }
        return List.of();
    }

    public Component component(String key, Map<String, String> placeholders) {
        String template = Placeholders.apply(raw(key), placeholders);
        return miniMessage.deserialize(template);
    }

    public Component component(String key) {
        return miniMessage.deserialize(raw(key));
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        String template = raw(key);
        if (template.isBlank()) {
            return;
        }
        String withPrefix = template.startsWith("{prefix}") ? template.replace("{prefix}", prefix) : prefix + template;
        sender.sendMessage(miniMessage.deserialize(Placeholders.apply(withPrefix, placeholders)));
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }

    public void sendRaw(CommandSender sender, String miniMessageText) {
        sender.sendMessage(miniMessage.deserialize(miniMessageText));
    }

    public String plain(String key) {
        return PlainTextComponentSerializer.plainText().serialize(component(key));
    }

    public String prefix() {
        return prefix;
    }

    public MiniMessage miniMessage() {
        return miniMessage;
    }
}
