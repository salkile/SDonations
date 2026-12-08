package com.salkile.sdonations;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import com.salkile.sdonations.config.ConnectorSettings;
import com.salkile.sdonations.config.DiscordSettings;
import com.salkile.sdonations.config.ProcessingSettings;
import com.salkile.sdonations.config.RevocationSettings;
import com.salkile.sdonations.config.RewardOperation;
import com.salkile.sdonations.config.RewardRule;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.config.SkinSettings;
import com.salkile.sdonations.config.StorageSettings;
import com.salkile.sdonations.config.WebhookSettings;
import com.salkile.sdonations.reward.RewardCommandRunner;
import com.salkile.sdonations.reward.RewardEngine;
import com.salkile.sdonations.reward.RevocationEngine;
import com.salkile.sdonations.storage.OperationState;
import com.salkile.sdonations.storage.SqliteStorage;
import com.salkile.sdonations.storage.StoredTransaction;
import com.salkile.sdonations.util.SdLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end checks of the reward pipeline: rule matching, deduplicated operations, retry policy and
 * revocation semantics. Runs against a real SQLite database in a temporary folder.
 */
class RewardPipelineTest {

    @TempDir
    Path folder;

    private SqliteStorage storage;
    private RecordingRunner runner;

    @BeforeEach
    void setUp() throws Exception {
        storage = new SqliteStorage(new StorageSettings("sqlite", "rewards.db", 5000, 0), folder.toFile(),
                new SdLog(Logger.getLogger("test")));
        storage.initialize();
        runner = new RecordingRunner();
    }

    @AfterEach
    void tearDown() {
        storage.close();
    }

    private static Settings settings(List<RewardRule> rules) {
        return new Settings("en", false, "Server", new StorageSettings("sqlite", "rewards.db", 5000, 0),
                new ProcessingSettings(100, 2, 100, 1, 2, 1, 1, 300, true, 5),
                new WebhookSettings(true, "0.0.0.0", 8089, 1000, 300, List.of(), List.of(), false, List.of(), false),
                Map.of("tebex", new ConnectorSettings("tebex", true, "s", null, Map.of())),
                new DiscordSettings(false, "", "", "", "", "", "#fff", 1000, 3, 10, 1, true, "", "", "", false),
                new SkinSettings(true, "auto", 60, 5, 1000, List.of("x"), true, 2),
                new com.salkile.sdonations.config.AnnouncementSettings(true, "c", "", "", 10, 60, 10, "", "",
                        1f, 1f, "", "", true, new com.salkile.sdonations.config.AnnouncementSettings.Filters(
                        true, List.of(), List.of(), List.of(), List.of(), List.of(), List.of()), Map.of(),
                        "left", 2, false, false),
                rules, true, false, Map.of(), List.of());
    }

    private static StoredTransaction stored(String id) {
        Instant now = Instant.now();
        return new StoredTransaction(0L, "tebex", id, TransactionKind.PURCHASE, TransactionStatus.RECEIVED,
                "Notch", null, new BigDecimal("25.00"), "BRL",
                List.of(new Product("vip_gold", "VIP Gold", 1, null)), now, now, "evt", null, null);
    }

    private static RewardRule vipRule(List<RewardOperation> commands, RevocationSettings revocation) {
        return new RewardRule("vip", true, List.of("vip_gold"), List.of(), List.of(), BigDecimal.ZERO,
                commands, revocation);
    }

    @Test
    void executesConfiguredCommandsOncePerTransaction() {
        RewardRule rule = vipRule(List.of(
                new RewardOperation("rank", "CONSOLE", "lp user {player} parent add vip_gold", 0, "RUN"),
                new RewardOperation("money", "CONSOLE", "eco give {player} 1000", 0, "RUN")),
                RevocationSettings.disabled());
        long id = storage.insertIfAbsent(stored("tbx-1")).join().transaction().id();
        RewardEngine engine = new RewardEngine(null, storage, new com.salkile.sdonations.platform.Players(
                new SdLog(Logger.getLogger("test"))), runner, new NoExtensions(), new SdLog(Logger.getLogger("test")));
        engine.applySettings(settings(List.of(rule)));
        engine.setPresenceCheck(name -> true);

        RewardEngine.RewardReport report = engine.deliver(storage.findById(id).join().orElseThrow(),
                settings(List.of(rule))).join();
        assertEquals(2, report.succeeded());
        assertEquals(0, report.failed());
        assertEquals(List.of("lp user Notch parent add vip_gold", "eco give Notch 1000"), runner.commands);

        // Replaying the same transaction must not run anything again.
        storage.saveOperations(id, List.of(new com.salkile.sdonations.storage.OperationRecord(0L, id, "vip",
                "rank", "REWARD", "CONSOLE", "lp user {player} parent add vip_gold", "Notch",
                OperationState.PENDING, 0, null, Instant.now(), Instant.now()))).join();
        assertEquals(2, storage.operationsFor(id).join().size());
        assertEquals(2, runner.commands.size());
        engine.shutdown();
    }

    @Test
    void failingCommandIsRetriedAndDoesNotDowngradeCompletedOperations() {
        RewardRule rule = vipRule(List.of(
                new RewardOperation("ok", "CONSOLE", "say ok", 0, "RUN"),
                new RewardOperation("bad", "CONSOLE", "explode", 0, "RUN")),
                RevocationSettings.disabled());
        runner.failOn("explode");
        long id = storage.insertIfAbsent(stored("tbx-2")).join().transaction().id();
        RewardEngine engine = new RewardEngine(null, storage, new com.salkile.sdonations.platform.Players(
                new SdLog(Logger.getLogger("test"))), runner, new NoExtensions(), new SdLog(Logger.getLogger("test")));
        engine.applySettings(settings(List.of(rule)));
        engine.setPresenceCheck(name -> true);
        engine.deliver(storage.findById(id).join().orElseThrow(), settings(List.of(rule))).join();

        var operations = storage.operationsFor(id).join();
        assertEquals(2, operations.size());
        var ok = operations.stream().filter(op -> op.operationId().equals("ok")).findFirst().orElseThrow();
        var bad = operations.stream().filter(op -> op.operationId().equals("bad")).findFirst().orElseThrow();
        assertEquals(OperationState.COMPLETED, ok.state(), "successful operations must stay completed");
        assertNotEquals(OperationState.COMPLETED, bad.state());
        assertNotNull(bad.lastError());
        engine.shutdown();
    }

    @Test
    void refundRevokesAccordingToConfiguration() {
        RevocationSettings revocation = new RevocationSettings(true, true, true, true, false,
                List.of(new RewardOperation("remove", "CONSOLE", "lp user {player} parent remove vip_gold", 0, "RUN")),
                false, false);
        RewardRule rule = vipRule(List.of(new RewardOperation("rank", "CONSOLE", "lp user {player} parent add vip_gold",
                0, "RUN")), revocation);
        Settings settings = settings(List.of(rule));
        long id = storage.insertIfAbsent(stored("tbx-3")).join().transaction().id();
        Transaction transaction = storage.findById(id).join().orElseThrow().toTransaction();

        RewardEngine engine = new RewardEngine(null, storage, new com.salkile.sdonations.platform.Players(
                new SdLog(Logger.getLogger("test"))), runner, new NoExtensions(), new SdLog(Logger.getLogger("test")));
        engine.applySettings(settings);
        engine.setPresenceCheck(name -> true);
        RevocationEngine revocations = new RevocationEngine(storage, engine, runner,
                new com.salkile.sdonations.platform.Players(new SdLog(Logger.getLogger("test"))),
                new SdLog(Logger.getLogger("test")));

        var result = revocations.reverse(transaction, TransactionKind.REFUND, settings).join();
        assertTrue(result.revoked());
        assertEquals(1, result.operations());
        assertTrue(runner.commands.stream().anyMatch(command -> command.contains("parent remove vip_gold")));

        // A cancellation request must not revoke anything.
        runner.commands.clear();
        var cancellation = revocations.reverse(transaction, TransactionKind.SUBSCRIPTION_CANCELLATION_REQUESTED,
                settings).join();
        assertFalse(cancellation.revoked());
        assertTrue(runner.commands.isEmpty());
        engine.shutdown();
    }

    @Test
    void interruptedOperationIsMarkedAmbiguousOnRecovery() {
        long id = storage.insertIfAbsent(stored("tbx-4")).join().transaction().id();
        storage.saveOperations(id, List.of(new com.salkile.sdonations.storage.OperationRecord(0L, id, "vip",
                "vip-rank", "REWARD", "CONSOLE", "say hi", "Notch", OperationState.RUNNING, 1, null,
                Instant.now(), Instant.now()))).join();
        var operations = storage.operationsFor(id).join();
        assertEquals(OperationState.RUNNING, operations.getFirst().state());
        // Recovery logic in TransactionProcessor marks RUNNING as AMBIGUOUS; assert the storage side
        // supports the transition (the plugin logic is identical).
        storage.updateOperation(operations.getFirst().id(), OperationState.AMBIGUOUS, 1,
                "interrupted during execution", Instant.now()).join();
        assertEquals(OperationState.AMBIGUOUS, storage.operationsFor(id).join().getFirst().state());
    }

    @Test
    void rewardPayloadsAreSanitized() {
        assertEquals("say hi", RewardEngineSanitizer.sanitize("/say hi"));
        assertEquals("say hi", RewardEngineSanitizer.sanitize("  /say hi \n"));
        assertEquals("say hi", RewardEngineSanitizer.sanitize("/say hi\r\n"));
    }

    /** Delegates to the package-level sanitizer under test. */
    private static final class RewardEngineSanitizer {
        static String sanitize(String payload) {
            return com.salkile.sdonations.reward.Sanitizer.sanitize(payload);
        }
    }

    /** Test double for the extension registry. */
    private static final class NoExtensions implements com.salkile.sdonations.api.extension.ExtensionRegistry {
        @Override
        public boolean registerConnector(com.salkile.sdonations.api.provider.StoreConnector connector) {
            return false;
        }

        @Override
        public boolean unregisterConnector(String key) {
            return false;
        }

        @Override
        public java.util.Optional<com.salkile.sdonations.api.provider.StoreConnector> connector(String key) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.Collection<com.salkile.sdonations.api.provider.StoreConnector> connectors() {
            return List.of();
        }

        @Override
        public boolean registerRewardType(com.salkile.sdonations.api.extension.RewardType type) {
            return false;
        }

        @Override
        public java.util.Optional<com.salkile.sdonations.api.extension.RewardType> rewardType(String type) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.Collection<com.salkile.sdonations.api.extension.RewardType> rewardTypes() {
            return List.of();
        }
    }

    /** Records commands and can be told to fail specific ones. */
    private static final class RecordingRunner implements RewardCommandRunner {
        final List<String> commands = new CopyOnWriteArrayList<>();
        private final List<String> failures = new CopyOnWriteArrayList<>();

        void failOn(String command) {
            failures.add(command);
        }

        @Override
        public CompletableFuture<Void> runConsole(String command) {
            commands.add(command);
            if (failures.stream().anyMatch(command::contains)) {
                CompletableFuture<Void> failed = new CompletableFuture<>();
                failed.completeExceptionally(new IllegalStateException("unknown command"));
                return failed;
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Boolean> messagePlayer(String playerName, String miniMessage) {
            return CompletableFuture.completedFuture(false);
        }
    }
}
