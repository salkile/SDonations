package com.salkile.sdonations.announce;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Guards the promise of {@code /sd test simulate}: the preview path is presentation only.
 *
 * <p>These are source-level checks, which is exactly what is needed here: they fail if a future change
 * wires the simulation into persistence, the transaction pipeline, rewards, Discord or the Bukkit event
 * bus. A behavioural test could not prove the absence of those side effects as directly.</p>
 */
class SimulationIsolationTest {

    private static final Path ROOT = Path.of("src/main/java/com/salkile/sdonations");

    @Test
    void simulationFactoryHasNoInfrastructureDependencies() throws IOException {
        String source = read(ROOT.resolve("announce/SimulationPurchase.java"));
        for (String forbidden : List.of("Storage", "SqliteStorage", "TransactionProcessor", "RewardEngine",
                "RevocationEngine", "DiscordDelivery", "WebhookServer", "callEvent", "Persistence")) {
            assertFalse(source.contains(forbidden),
                    "SimulationPurchase must not depend on " + forbidden + " — it is a value factory only");
        }
    }

    @Test
    void previewPathTouchesNoStorageRewardsOrDiscord() throws IOException {
        String source = read(ROOT.resolve("announce/AnnouncementService.java"));
        String preview = methodBody(source, "public CompletableFuture<PreviewOutcome> preview(");
        assertNotNull(preview, "preview(Transaction) must exist");
        for (String forbidden : List.of("storage", "Storage", "processor", "reward", "Reward", "revocation",
                "discord", "Discord", "callEvent", "fire(")) {
            assertFalse(preview.contains(forbidden),
                    "Preview must not reference " + forbidden + " — it only renders the announcement");
        }
        // The renderer is reached through faceRows(), which prefers the row-aware renderer and only falls
        // back to renderFace() for third-party implementations.
        assertTrue(preview.contains("faceRowsPatiently(") || preview.contains("faceRows("),
                "the preview must reuse the shared skin renderer");
        assertTrue(preview.contains("AnnouncementFilter"), "the preview must reuse the real announcement filters");
        assertTrue(preview.contains("TemplateResolver"), "the preview must reuse the real templates");
        assertTrue(preview.contains("broadcast("), "the preview must reuse the real broadcast path");
    }

    @Test
    void commandSimulationOnlyReachesTheAnnouncementService() throws IOException {
        String source = read(ROOT.resolve("command/SdCommand.java"));
        String handler = methodBody(source, "private boolean testSimulate(");
        assertNotNull(handler, "testSimulate must exist");
        for (String forbidden : List.of("processor()", "storage()", "rewards()", "discord()", "connectors()")) {
            assertFalse(handler.contains(forbidden),
                    "The simulation command must not call " + forbidden + " — no transaction, reward or delivery");
        }
        assertTrue(handler.contains("isOp()"), "the command must be restricted to operators");
        assertTrue(handler.contains("announcements().preview("), "the command must only ask for a preview");
    }

    @Test
    void previewIsNotPublishedOnThePublicTransactionApi() throws IOException {
        String api = read(ROOT.resolve("api/TransactionService.java"));
        assertFalse(api.toLowerCase(Locale.ROOT).contains("simulate"),
                "the public API must not expose a simulation that could be mistaken for a purchase");
        String simulation = read(ROOT.resolve("announce/SimulationPurchase.java"));
        assertTrue(simulation.contains("package com.salkile.sdonations.announce"),
                "the simulation helper must stay outside the published API package");
    }

    @Test
    void everySimulationMessageKeyExistsInTheBundledMessages() throws IOException {
        String messagesRef = read(ROOT.resolve("config/MessagesRef.java"));
        String messages = read(Path.of("src/main/resources/messages.yml"));
        List<String> keys = new ArrayList<>();
        try (Stream<String> lines = messagesRef.lines()) {
            lines.filter(line -> line.contains("\"command.test-simulate."))
                    .forEach(line -> {
                        int start = line.indexOf('"') + 1;
                        int end = line.indexOf('"', start);
                        keys.add(line.substring(start, end));
                    });
        }
        assertFalse(keys.isEmpty(), "the simulation messages must be declared");
        for (String key : keys) {
            String leaf = key.substring(key.lastIndexOf('.') + 1);
            assertTrue(messages.contains(leaf + ":"),
                    "messages.yml is missing the key " + key);
        }
        // English only, as the project requires for 1.0.x.
        assertTrue(messages.contains("You must be an operator to use this command."));
        assertTrue(messages.contains("This command can only be used by a player."));
        assertTrue(messages.contains("Rendering a preview of a purchase announcement"));
        assertTrue(messages.contains("Preview complete."));
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    /** Extracts a method body by brace matching, starting at {@code signature}. */
    private static String methodBody(String source, String signature) {
        int signatureIndex = source.indexOf(signature);
        if (signatureIndex < 0) {
            return null;
        }
        int brace = source.indexOf('{', signatureIndex);
        if (brace < 0) {
            return null;
        }
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(brace, i + 1);
                }
            }
        }
        return source.substring(brace);
    }
}
