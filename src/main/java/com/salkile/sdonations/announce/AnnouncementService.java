package com.salkile.sdonations.announce;

import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.skin.SkinRenderer;
import com.salkile.sdonations.config.AnnouncementSettings;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.skin.FaceRowSource;
import com.salkile.sdonations.util.Placeholders;
import com.salkile.sdonations.util.SdLog;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Minecraft purchase announcements.
 *
 * <p>Flow: the filter decides whether the purchase is public, the player's face is rendered
 * asynchronously, and the final block is broadcast on the server thread. If the skin lookup fails the
 * configured placeholder is used, so a slow Mojang API never delays or blocks the announcement.</p>
 *
 * <h2>Layout</h2>
 *
 * <p>{@code chat} is a template that may span several lines. The line containing {@code {head}} becomes
 * the anchor of a two-column block: the face is drawn on its left (or right, see
 * {@code head.position}) and the remaining lines flow beside it. Lines written <em>before</em> the
 * {@code {head}} line stay above the block, so a header such as {@code ✦ NOVA COMPRA ✦} is centred over
 * the whole composition instead of next to the face. See {@link AnnouncementLayout} for why.</p>
 */
public final class AnnouncementService implements com.salkile.sdonations.api.announce.AnnouncementService {

    /** Delay before the preview retries a face that resolved to the placeholder. */
    private static final long PREVIEW_RETRY_DELAY_SECONDS = 2L;

    private final Plugin plugin;
    private final SkinRenderer skins;
    private final SdLog log;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    private volatile Settings settings;

    public AnnouncementService(Plugin plugin, SkinRenderer skins, SdLog log) {
        this.plugin = plugin;
        this.skins = skins;
        this.log = log;
    }

    public void applySettings(Settings settings) {
        this.settings = settings;
    }

    @Override
    public void announce(Transaction transaction) {
        Settings snapshot = settings;
        if (snapshot == null || transaction == null) {
            return;
        }
        AnnouncementSettings announcement = snapshot.announcements();
        if (!announcement.enabled()) {
            return;
        }
        if (!AnnouncementFilter.allows(transaction, announcement)) {
            log.debug("Announcement suppressed by filters for transaction {}", transaction.transactionId());
            return;
        }
        TemplateResolver.Resolved templates = TemplateResolver.resolve(transaction, announcement);
        Map<String, String> placeholders = Placeholders.forTransaction(transaction, snapshot.serverName());

        faceRows(transaction).thenAccept(rows -> runSync(() -> broadcast(transaction, announcement, templates,
                placeholders, rows, true)));
    }

    @Override
    public void announceCustom(Transaction transaction, String miniMessageTemplate) {
        Settings snapshot = settings;
        if (snapshot == null || transaction == null || miniMessageTemplate == null) {
            return;
        }
        Map<String, String> placeholders = Placeholders.forTransaction(transaction, snapshot.serverName());
        String withoutHead = miniMessageTemplate.replace("{head}", "");
        Component message = miniMessage.deserialize(Placeholders.apply(withoutHead, placeholders));
        runSync(() -> broadcastComponent(List.of(message)));
    }

    /**
     * Previews the announcement of a transaction without touching the transaction pipeline.
     *
     * <p>This runs exactly the same steps as {@link #announce(Transaction)} — filter, template
     * resolution, placeholder expansion, skin rendering, chat/title/action-bar/sound/particle output —
     * but it is invoked directly by the command instead of by the transaction pipeline. It never
     * persists, never queues, never grants rewards, never fires a Bukkit event and never reaches
     * Discord.</p>
     *
     * @param transaction the synthetic transaction built by {@code /sd test simulate}
     * @return future completing with what the preview produced
     */
    public CompletableFuture<PreviewOutcome> preview(Transaction transaction) {
        Settings snapshot = settings;
        if (snapshot == null || transaction == null) {
            return CompletableFuture.completedFuture(PreviewOutcome.FAILED);
        }
        AnnouncementSettings announcement = snapshot.announcements();
        if (!announcement.enabled()) {
            return CompletableFuture.completedFuture(PreviewOutcome.FAILED);
        }
        if (!AnnouncementFilter.allows(transaction, announcement)) {
            log.debug("Simulated announcement suppressed by filters for product {}",
                    transaction.primaryProductId());
            return CompletableFuture.completedFuture(PreviewOutcome.SUPPRESSED_BY_FILTER);
        }
        TemplateResolver.Resolved templates = TemplateResolver.resolve(transaction, announcement);
        Map<String, String> placeholders = Placeholders.forTransaction(transaction, snapshot.serverName());

        return faceRowsPatiently(transaction).thenApply(rows -> {
            if (!isRealFace(transaction, rows)) {
                // Do not pretend the preview worked: say the skin is unavailable and let the command explain.
                log.info("Preview for " + transaction.playerName() + " ran without a real skin: no source "
                        + "returned a texture. The layout below is the placeholder.");
            }
            runSync(() -> broadcast(transaction, announcement, templates, placeholders, rows, false));
            return PreviewOutcome.ANNOUNCED;
        });
    }

    /**
     * @param ANNOUNCED           the preview was broadcast (same rendering as a real purchase)
     * @param SUPPRESSED_BY_FILTER the announcement filters excluded the product, so this is what players
     *                            would <em>not</em> see — explained to the administrator instead
     * @param FAILED              the preview could not run (plugin reloading, services unavailable)
     */
    public enum PreviewOutcome {
        ANNOUNCED,
        SUPPRESSED_BY_FILTER,
        FAILED
    }

    /* --------------------------------------------------------------- rendering */

    /**
     * Renders the chat block: everything above the {@code {head}} line, the two-column block itself and
     * everything below it.
     */
    List<Component> composeChat(AnnouncementSettings announcement, String template,
                                Map<String, String> placeholders, List<Component> faceRows) {
        if (template == null || template.isBlank()) {
            return List.of();
        }
        List<String> rawLines = new ArrayList<>(List.of(template.replace("\\r", "").split("\n", -1)));
        int headIndex = -1;
        for (int i = 0; i < rawLines.size(); i++) {
            if (rawLines.get(i).contains("{head}")) {
                headIndex = i;
                break;
            }
        }
        List<Component> output = new ArrayList<>();
        if (announcement.blankLineAbove()) {
            output.add(Component.empty());
        }
        if (headIndex < 0) {
            // No {head} at all: nothing to align, render the lines as written.
            for (String line : rawLines) {
                output.add(miniMessage.deserialize(Placeholders.apply(line, placeholders)));
            }
            if (announcement.blankLineBelow()) {
                output.add(Component.empty());
            }
            return List.copyOf(output);
        }

        for (int i = 0; i < headIndex; i++) {
            output.add(miniMessage.deserialize(Placeholders.apply(rawLines.get(i), placeholders)));
        }

        // The anchor line becomes the first text line beside the face; following lines continue after it.
        String anchor = rawLines.get(headIndex);
        String headless = anchor.replace("{head}", "");
        List<Component> textLines = new ArrayList<>();
        textLines.add(miniMessage.deserialize(Placeholders.apply(strip(headless, announcement.headGap()), placeholders)));
        for (int i = headIndex + 1; i < rawLines.size(); i++) {
            String line = rawLines.get(i);
            if (line.contains("{head}")) {
                // A second {head} on another line would repeat the face; ignore the marker.
                line = line.replace("{head}", "");
            }
            textLines.add(miniMessage.deserialize(Placeholders.apply(line, placeholders)));
        }

        output.addAll(AnnouncementLayout.twoColumn(faceRows, textLines, announcement.faceOnRight(),
                " ".repeat(Math.max(1, announcement.headGap()))));
        if (announcement.blankLineBelow()) {
            output.add(Component.empty());
        }
        return List.copyOf(output);
    }

    /**
     * Removes the spaces that were only there to indent the template.
     *
     * <p>The face is drawn to the left of the text, so leading indentation on the anchor line would push
     * the message away from it and break the straight edge between the columns.</p>
     */
    private static String strip(String line, int gap) {
        String trimmed = line.replaceAll("^\\s+", "");
        return trimmed;
    }

    private void broadcast(Transaction transaction, AnnouncementSettings announcement,
                           TemplateResolver.Resolved templates, Map<String, String> placeholders,
                           List<Component> faceRows, boolean realPurchase) {
        List<Component> lines = composeChat(announcement, templates.chat(), placeholders, faceRows);
        if (!lines.isEmpty()) {
            broadcastComponent(lines);
        }
        if (announcement.consoleLog()) {
            // A preview must not read like a genuine purchase in the server log.
            log.info((realPurchase ? "Purchase announced: " : "Simulated announcement (preview, not a purchase): ")
                    + transaction.playerName() + " -> " + transaction.productNames());
        }
        if (templates.title() != null && !templates.title().isBlank()) {
            Component title = render(templates.title(), placeholders);
            Component subtitle = templates.subtitle() == null || templates.subtitle().isBlank()
                    ? Component.empty() : render(templates.subtitle(), placeholders);
            Title.Times times = Title.Times.times(
                    Duration.ofMillis(Math.max(0, announcement.titleFadeIn()) * 50L),
                    Duration.ofMillis(Math.max(1, announcement.titleStay()) * 50L),
                    Duration.ofMillis(Math.max(0, announcement.titleFadeOut()) * 50L));
            Title fullTitle = Title.title(title, subtitle, times);
            for (Player player : audience(announcement)) {
                player.showTitle(fullTitle);
            }
        }
        if (templates.actionBar() != null && !templates.actionBar().isBlank()) {
            Component actionBar = render(templates.actionBar(), placeholders);
            for (Player player : audience(announcement)) {
                player.sendActionBar(actionBar);
            }
        }
        playEffects(announcement, templates.sound(), transaction);
    }

    private void playEffects(AnnouncementSettings announcement, String templateSound, Transaction transaction) {
        String key = templateSound == null || templateSound.isBlank() ? announcement.sound() : templateSound;
        if (key == null || key.isBlank()) {
            return;
        }
        Sound sound;
        try {
            org.bukkit.NamespacedKey namespacedKey = org.bukkit.NamespacedKey.fromString(
                    key.trim().toLowerCase(java.util.Locale.ROOT));
            sound = namespacedKey == null ? null : org.bukkit.Registry.SOUND_EVENT.get(namespacedKey);
        } catch (RuntimeException e) {
            sound = null;
        }
        if (sound == null) {
            log.debug("Unknown sound '{}' in announcements.yml", key);
            return;
        }
        for (Player player : audience(announcement)) {
            player.playSound(player.getLocation(), sound, announcement.soundVolume(), announcement.soundPitch());
        }
        if (announcement.particle() != null && !announcement.particle().isBlank()) {
            try {
                Particle particle = Particle.valueOf(announcement.particle().trim()
                        .toUpperCase(java.util.Locale.ROOT));
                for (Player player : audience(announcement)) {
                    player.spawnParticle(particle, player.getLocation().add(0, 1, 0), 20, 0.5, 0.5, 0.5, 0.05);
                }
            } catch (IllegalArgumentException e) {
                log.debug("Unknown particle '{}' in announcements.yml", announcement.particle());
            }
        }
    }

    private Component render(String template, Map<String, String> placeholders) {
        return miniMessage.deserialize(Placeholders.apply(template.replace("{head}", ""), placeholders));
    }

    /**
     * Requests the face as rows. Uses the row-aware renderer when available and degrades to splitting the
     * whole-face component otherwise, so a third-party {@link SkinRenderer} still works.
     */
    private CompletableFuture<List<Component>> faceRows(Transaction transaction) {
        if (skins instanceof FaceRowSource rowSource) {
            return rowSource.renderRows(transaction.playerName(), transaction.playerUuid())
                    .exceptionally(error -> List.of());
        }
        return skins.renderFace(transaction.playerName(), transaction.playerUuid())
                .thenApply(face -> splitRows(face))
                .exceptionally(error -> List.of());
    }

    /**
     * Retries the face once, without ever blocking a thread.
     *
     * <p>The placeholder exists so a slow skin API never <em>delays</em> a live announcement. The operator
     * preview is the opposite case: an instant placeholder tells the operator nothing useful. So when the
     * first compose lands on the placeholder, the cache entry is dropped after a short delay and the face is
     * requested again — and only the second result is used. Everything stays asynchronous: the main thread
     * is never parked waiting for HTTP.</p>
     */
    private CompletableFuture<List<Component>> faceRowsPatiently(Transaction transaction) {
        return faceRows(transaction).thenCompose(rows -> {
            if (isRealFace(transaction, rows)) {
                return CompletableFuture.completedFuture(rows);
            }
            return CompletableFuture
                    .supplyAsync(() -> {
                        skins.invalidate(transaction.playerUuid());
                        return faceRows(transaction).join();
                    }, CompletableFuture.delayedExecutor(PREVIEW_RETRY_DELAY_SECONDS,
                            java.util.concurrent.TimeUnit.SECONDS))
                    .thenApply(retried -> isRealFace(transaction, retried) ? retried : rows);
        });
    }

    /**
     * Tells a real face from the placeholder using the renderer's own bookkeeping: the renderer records
     * whether the cached entry is a placeholder, and a placeholder is never reported by
     * {@code cachedFace}. The rows are also checked so an empty result is never mistaken for a face.
     */
    private boolean isRealFace(Transaction transaction, List<Component> rows) {
        if (rows == null || rows.isEmpty()) {
            return false;
        }
        return skins.cachedFace(transaction.playerName(), transaction.playerUuid()).isPresent();
    }

    /** Splits a whole-face component on its newlines; used only for foreign renderers. */
    static List<Component> splitRows(Component face) {
        if (face == null) {
            return List.of();
        }
        String plain = PlainTextComponentSerializer.plainText().serialize(face);
        if (!plain.contains("\n")) {
            return List.of(face);
        }
        List<Component> rows = new ArrayList<>();
        for (String line : plain.split("\n", -1)) {
            rows.add(Component.text(line));
        }
        return List.copyOf(rows);
    }

    private void broadcastComponent(List<Component> lines) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission("sdonations.announce.hidden")) {
                continue;
            }
            for (Component line : lines) {
                player.sendMessage(line);
            }
        }
        for (Component line : lines) {
            Bukkit.getConsoleSender().sendMessage(PlainTextComponentSerializer.plainText().serialize(line));
        }
    }

    private List<Player> audience(AnnouncementSettings announcement) {
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        String permission = announcement.permissionVisibility();
        if (permission == null || permission.isBlank()) {
            return online;
        }
        return online.stream().filter(player -> player.hasPermission(permission)).toList();
    }

    private void runSync(Runnable runnable) {
        if (Bukkit.isPrimaryThread()) {
            runnable.run();
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, runnable);
        } catch (RuntimeException e) {
            log.debug("Could not broadcast announcement: {}", e.getMessage());
        }
    }
}
