package com.salkile.sdonations.storage;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import com.salkile.sdonations.config.StorageSettings;
import com.salkile.sdonations.util.SdLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class SqliteStorageTest {

    @TempDir
    Path folder;

    private SqliteStorage storage;

    @BeforeEach
    void setUp() throws Exception {
        storage = new SqliteStorage(new StorageSettings("sqlite", "test.db", 5000, 0),
                folder.toFile(), new SdLog(Logger.getLogger("test")));
        storage.initialize();
    }

    @AfterEach
    void tearDown() {
        storage.close();
    }

    private static StoredTransaction transaction(String id) {
        Instant now = Instant.now();
        return new StoredTransaction(0L, "tebex", id, TransactionKind.PURCHASE, TransactionStatus.RECEIVED,
                "Notch", "069a79f4-44e9-4726-a5be-fca90e38aaf5", new BigDecimal("10.00"), "BRL",
                List.of(new Product("4", "VIP", 1, new BigDecimal("10.00"))), now, now, "evt-" + id, null, null);
    }

    @Test
    void schemaVersionIsCurrent() throws Exception {
        assertEquals(SqliteStorage.SCHEMA_VERSION, 6);
        // Re-opening must not lose data and must be a no-op migration.
        StoredTransaction stored = storage.insertIfAbsent(transaction("tbx-1")).join().transaction();
        storage.close();
        storage = new SqliteStorage(new StorageSettings("sqlite", "test.db", 5000, 0),
                folder.toFile(), new SdLog(Logger.getLogger("test")));
        storage.initialize();
        assertTrue(storage.findByKey("tebex", "tbx-1").join().isPresent());
        assertEquals(stored.id(), storage.findByKey("tebex", "tbx-1").join().get().id());
    }

    @Test
    void duplicateProviderTransactionIsRejected() {
        var first = storage.insertIfAbsent(transaction("tbx-dup")).join();
        var second = storage.insertIfAbsent(transaction("tbx-dup")).join();
        assertTrue(first.inserted());
        assertFalse(second.inserted(), "same provider + transaction id must not be inserted twice");
        assertEquals(first.transaction().id(), second.transaction().id());
        assertEquals(1L, storage.count().join());
    }

    @Test
    void operationsAreIdempotentPerTransaction() {
        long id = storage.insertIfAbsent(transaction("tbx-ops")).join().transaction().id();
        Instant now = Instant.now();
        OperationRecord operation = new OperationRecord(0L, id, "vip", "vip-1", "REWARD", "CONSOLE",
                "give {player} diamond 1", "Notch", OperationState.PENDING, 0, null, now, now);
        storage.saveOperations(id, List.of(operation)).join();
        storage.saveOperations(id, List.of(operation)).join();
        assertEquals(1, storage.operationsFor(id).join().size(), "operations must not be duplicated");
    }

    @Test
    void reversalCanBeStoredBeforeThePurchase() {
        assertTrue(storage.findByKey("tebex", "tbx-late").join().isEmpty());
        storage.recordReversal("tebex", "tbx-late", "REFUND", "early refund", Instant.now()).join();
        var pending = storage.findPendingReversal("tebex", "tbx-late").join();
        assertTrue(pending.isPresent());
        assertFalse(pending.get().applied());
        storage.markReversalApplied(pending.get().id()).join();
        assertTrue(storage.findPendingReversal("tebex", "tbx-late").join().isEmpty());
    }

    @Test
    void statusAndNoteAreUpdated() {
        long id = storage.insertIfAbsent(transaction("tbx-status")).join().transaction().id();
        storage.updateStatusAndNote(id, "COMPLETED", "all rewards executed").join();
        StoredTransaction reloaded = storage.findById(id).join().orElseThrow();
        assertEquals(TransactionStatus.COMPLETED, reloaded.status());
        assertEquals("all rewards executed", reloaded.note());
    }

    @Test
    void dueOperationsRespectsAvailability() {
        long id = storage.insertIfAbsent(transaction("tbx-due")).join().transaction().id();
        Instant now = Instant.now();
        storage.saveOperations(id, List.of(
                new OperationRecord(0L, id, "r", "r-1", "REWARD", "CONSOLE", "say a", "Notch",
                        OperationState.PENDING, 0, null, now, now.minusSeconds(1)),
                new OperationRecord(0L, id, "r", "r-2", "REWARD", "CONSOLE", "say b", "Notch",
                        OperationState.PENDING, 0, null, now, now.plusSeconds(600)))).join();
        var due = storage.dueOperations(now, 10).join();
        assertEquals(1, due.size());
        assertEquals("r-1", due.getFirst().operationId());
    }

    @Test
    void webhookEventsAreDeduplicated() {
        assertTrue(storage.recordWebhookEvent("tebex", "wh-1", "payment.completed", "received").join());
        assertFalse(storage.recordWebhookEvent("tebex", "wh-1", "payment.completed", "received").join());
    }

    @Test
    void deliveryRecordsAreUpserted() {
        long id = storage.insertIfAbsent(transaction("tbx-delivery")).join().transaction().id();
        storage.upsertDelivery(id, "discord", OperationState.RETRY_PENDING, 1, "timeout").join();
        storage.upsertDelivery(id, "discord", OperationState.COMPLETED, 2, null).join();
        var records = storage.deliveriesFor(id).join();
        assertEquals(1, records.size());
        assertEquals(OperationState.COMPLETED, records.getFirst().state());
        assertEquals(2, records.getFirst().attempts());
    }
}
