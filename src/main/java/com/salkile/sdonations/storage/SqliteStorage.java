package com.salkile.sdonations.storage;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import com.salkile.sdonations.config.StorageSettings;
import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SQLite storage backend.
 *
 * <p>Design notes:</p>
 * <ul>
 *   <li>A single dedicated thread owns the JDBC connection. SQLite serializes writes anyway; one
 *       connection with WAL enabled avoids {@code SQLITE_BUSY} storms and keeps the code simple.
 *       Callers get futures and never block the server thread.</li>
 *   <li>Every statement is prepared; no SQL is built from user input.</li>
 *   <li>Schema changes go through {@link #migrate()} with an explicit {@code user_version}, so an
 *       existing 0.1.0 database upgrades in place without data loss.</li>
 * </ul>
 */
public final class SqliteStorage implements Storage {

    /** Current schema version. Bump when adding a migration step. */
    public static final int SCHEMA_VERSION = 6;

    private final StorageSettings settings;
    private final SdLog log;
    private final File databaseFile;
    private final ExecutorService executor;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private Connection connection;

    public SqliteStorage(StorageSettings settings, File dataFolder, SdLog log) {
        this.settings = settings;
        this.log = log;
        this.databaseFile = new File(dataFolder, settings.fileName());
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "SDonations-DB");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public void initialize() throws Exception {
        File parent = databaseFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IllegalStateException("Cannot create data folder " + parent);
        }
        connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA synchronous=NORMAL");
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=" + Math.max(1000, settings.busyTimeoutMs()));
        }
        migrate();
    }

    /* ------------------------------------------------------------------ schema */

    private void migrate() throws SQLException {
        int version = readUserVersion();
        if (version > SCHEMA_VERSION) {
            throw new SQLException("Database schema v" + version + " is newer than this plugin (v"
                    + SCHEMA_VERSION + "). Refusing to start to avoid data loss.");
        }
        if (version == SCHEMA_VERSION) {
            return;
        }
        log.info("Migrating SDonations database from schema v" + version + " to v" + SCHEMA_VERSION + "…");
        connection.setAutoCommit(false);
        try {
            // v1: transactions
            if (version < 1) {
                exec("""
                        CREATE TABLE IF NOT EXISTS transactions (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            provider TEXT NOT NULL,
                            transaction_id TEXT NOT NULL,
                            kind TEXT NOT NULL,
                            status TEXT NOT NULL,
                            player_name TEXT,
                            player_uuid TEXT,
                            amount TEXT NOT NULL DEFAULT '0',
                            currency TEXT,
                            products_json TEXT NOT NULL DEFAULT '[]',
                            created_at TEXT NOT NULL,
                            updated_at TEXT NOT NULL,
                            event_id TEXT,
                            note TEXT,
                            subscription_reference TEXT,
                            UNIQUE (provider, transaction_id)
                        )""");
                exec("CREATE INDEX IF NOT EXISTS idx_transactions_status ON transactions(status)");
                exec("CREATE INDEX IF NOT EXISTS idx_transactions_created ON transactions(created_at)");
                exec("CREATE INDEX IF NOT EXISTS idx_transactions_player ON transactions(player_name)");
            }
            // v2: reward operations
            if (version < 2) {
                exec("""
                        CREATE TABLE IF NOT EXISTS reward_operations (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            transaction_row_id INTEGER NOT NULL,
                            rule_id TEXT NOT NULL,
                            operation_id TEXT NOT NULL,
                            op_kind TEXT NOT NULL,
                            op_type TEXT NOT NULL,
                            payload TEXT NOT NULL,
                            player_name TEXT,
                            state TEXT NOT NULL,
                            attempts INTEGER NOT NULL DEFAULT 0,
                            last_error TEXT,
                            updated_at TEXT NOT NULL,
                            available_at TEXT NOT NULL,
                            UNIQUE (transaction_row_id, operation_id, op_kind),
                            FOREIGN KEY (transaction_row_id) REFERENCES transactions(id) ON DELETE CASCADE
                        )""");
                exec("CREATE INDEX IF NOT EXISTS idx_operations_state ON reward_operations(state)");
                exec("CREATE INDEX IF NOT EXISTS idx_operations_available ON reward_operations(available_at)");
            }
            // v3: webhook event deduplication
            if (version < 3) {
                exec("""
                        CREATE TABLE IF NOT EXISTS webhook_events (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            provider TEXT NOT NULL,
                            event_id TEXT NOT NULL,
                            event_type TEXT,
                            received_at TEXT NOT NULL,
                            outcome TEXT,
                            UNIQUE (provider, event_id)
                        )""");
            }
            // v4: reversal history (refunds may precede purchases)
            if (version < 4) {
                exec("""
                        CREATE TABLE IF NOT EXISTS reversals (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            provider TEXT NOT NULL,
                            transaction_id TEXT NOT NULL,
                            kind TEXT NOT NULL,
                            raw_summary TEXT,
                            occurred_at TEXT NOT NULL,
                            applied INTEGER NOT NULL DEFAULT 0,
                            received_at TEXT NOT NULL
                        )""");
                exec("CREATE INDEX IF NOT EXISTS idx_reversals_lookup ON reversals(provider, transaction_id)");
                exec("CREATE INDEX IF NOT EXISTS idx_reversals_applied ON reversals(applied)");
            }
            // v5: player-scoped operation lookup (offline reward delivery on join)
            if (version < 5) {
                exec("CREATE INDEX IF NOT EXISTS idx_operations_player ON reward_operations(player_name)");
            }
            // v6: side delivery history (Discord) + metadata
            if (version < 6) {
                exec("""
                        CREATE TABLE IF NOT EXISTS deliveries (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            transaction_row_id INTEGER NOT NULL,
                            channel TEXT NOT NULL,
                            state TEXT NOT NULL,
                            attempts INTEGER NOT NULL DEFAULT 0,
                            last_error TEXT,
                            updated_at TEXT NOT NULL,
                            UNIQUE (transaction_row_id, channel),
                            FOREIGN KEY (transaction_row_id) REFERENCES transactions(id) ON DELETE CASCADE
                        )""");
                exec("CREATE INDEX IF NOT EXISTS idx_deliveries_state ON deliveries(state)");
                exec("""
                        CREATE TABLE IF NOT EXISTS metadata (
                            key TEXT PRIMARY KEY,
                            value TEXT
                        )""");
            }
            connection.commit();
            writeUserVersion(SCHEMA_VERSION);
            log.info("Database schema is now v" + SCHEMA_VERSION + ".");
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    private int readUserVersion() throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("PRAGMA user_version")) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        }
    }

    private void writeUserVersion(int version) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA user_version=" + version);
        }
    }

    private void exec(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /* -------------------------------------------------------------- async core */

    /** Work that is allowed to throw checked exceptions (JDBC does). */
    @FunctionalInterface
    private interface SqlWork<T> {
        T run() throws Exception;
    }

    private <T> CompletableFuture<T> async(SqlWork<T> supplier) {
        CompletableFuture<T> future = new CompletableFuture<>();
        if (closed.get()) {
            future.completeExceptionally(new IllegalStateException("storage is closed"));
            return future;
        }
        executor.execute(() -> {
            try {
                future.complete(supplier.run());
            } catch (Throwable t) {
                log.error("Database operation failed: " + t.getMessage(), t);
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    /* -------------------------------------------------------------- transactions */

    @Override
    public CompletableFuture<InsertResult> insertIfAbsent(StoredTransaction transaction) {
        return async(() -> {
            try {
                Optional<StoredTransaction> existing = findByKeySync(transaction.provider(), transaction.transactionId());
                if (existing.isPresent()) {
                    return new InsertResult(existing.get(), false);
                }
                String sql = """
                        INSERT INTO transactions (provider, transaction_id, kind, status, player_name, player_uuid,
                            amount, currency, products_json, created_at, updated_at, event_id, note, subscription_reference)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
                try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                    statement.setString(1, transaction.provider());
                    statement.setString(2, transaction.transactionId());
                    statement.setString(3, transaction.kind().name());
                    statement.setString(4, transaction.status().name());
                    statement.setString(5, transaction.playerName());
                    statement.setString(6, transaction.playerUuid());
                    statement.setString(7, transaction.amount() == null ? "0" : transaction.amount().toPlainString());
                    statement.setString(8, transaction.currency());
                    statement.setString(9, productsToJson(transaction.products()));
                    statement.setString(10, transaction.createdAt().toString());
                    statement.setString(11, transaction.updatedAt().toString());
                    statement.setString(12, transaction.eventId());
                    statement.setString(13, transaction.note());
                    statement.setString(14, transaction.subscriptionReference());
                    statement.executeUpdate();
                    try (ResultSet keys = statement.getGeneratedKeys()) {
                        long id = keys.next() ? keys.getLong(1) : 0L;
                        StoredTransaction stored = new StoredTransaction(id, transaction.provider(),
                                transaction.transactionId(), transaction.kind(), transaction.status(),
                                transaction.playerName(), transaction.playerUuid(), transaction.amount(),
                                transaction.currency(), transaction.products(), transaction.createdAt(),
                                transaction.updatedAt(), transaction.eventId(), transaction.note(),
                                transaction.subscriptionReference());
                        return new InsertResult(stored, true);
                    }
                }
            } catch (SQLException e) {
                // Unique constraint race: another thread inserted it first.
                Optional<StoredTransaction> existing = findByKeySync(transaction.provider(), transaction.transactionId());
                if (existing.isPresent()) {
                    return new InsertResult(existing.get(), false);
                }
                throw e;
            }
        });
    }

    @Override
    public CompletableFuture<Optional<StoredTransaction>> findByKey(String provider, String transactionId) {
        return async(() -> findByKeySync(provider, transactionId));
    }

    private Optional<StoredTransaction> findByKeySync(String provider, String transactionId) throws SQLException {
        String sql = "SELECT * FROM transactions WHERE provider = ? AND transaction_id = ? LIMIT 1";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, provider);
            statement.setString(2, transactionId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? Optional.of(readTransaction(resultSet)) : Optional.empty();
            }
        }
    }

    @Override
    public CompletableFuture<Optional<StoredTransaction>> findById(long id) {
        return async(() -> {
            try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM transactions WHERE id = ?")) {
                statement.setLong(1, id);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next() ? Optional.of(readTransaction(resultSet)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public CompletableFuture<List<StoredTransaction>> query(TransactionQuery query) {
        return async(() -> {
            StringBuilder sql = new StringBuilder("SELECT * FROM transactions WHERE 1=1");
            List<Object> parameters = new ArrayList<>();
            if (query.provider() != null && !query.provider().isBlank()) {
                sql.append(" AND provider = ?");
                parameters.add(query.provider());
            }
            if (query.status() != null && !query.status().isBlank()) {
                sql.append(" AND status = ?");
                parameters.add(query.status().toUpperCase(java.util.Locale.ROOT));
            }
            if (query.player() != null && !query.player().isBlank()) {
                sql.append(" AND (LOWER(player_name) = ? OR player_uuid = ?)");
                parameters.add(query.player().toLowerCase(java.util.Locale.ROOT));
                parameters.add(query.player());
            }
            sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
            parameters.add(Math.max(1, Math.min(500, query.limit())));
            parameters.add(Math.max(0, query.offset()));
            try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {
                for (int i = 0; i < parameters.size(); i++) {
                    statement.setObject(i + 1, parameters.get(i));
                }
                List<StoredTransaction> result = new java.util.ArrayList<>();
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        result.add(readTransaction(resultSet));
                    }
                }
                return result;
            }
        });
    }

    @Override
    public CompletableFuture<Long> count() {
        return async(() -> scalar("SELECT COUNT(*) FROM transactions"));
    }

    @Override
    public CompletableFuture<Long> countByStatus(String status) {
        return async(() -> {
            try (PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM transactions WHERE status = ?")) {
                statement.setString(1, status.toUpperCase(java.util.Locale.ROOT));
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next() ? resultSet.getLong(1) : 0L;
                }
            }
        });
    }

    @Override
    public CompletableFuture<Void> updateStatus(long id, String status, String note) {
        return updateStatusAndNote(id, status, note);
    }

    @Override
    public CompletableFuture<Void> updateStatusAndNote(long id, String status, String note) {
        return async(() -> {
            String sql = "UPDATE transactions SET status = ?, note = COALESCE(?, note), updated_at = ? WHERE id = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, status);
                statement.setString(2, note);
                statement.setString(3, Instant.now().toString());
                statement.setLong(4, id);
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> updateTransaction(StoredTransaction transaction) {
        return async(() -> {
            String sql = """
                    UPDATE transactions SET kind = ?, status = ?, player_name = ?, player_uuid = ?, amount = ?,
                        currency = ?, products_json = ?, created_at = ?, updated_at = ?, event_id = ?, note = ?,
                        subscription_reference = ? WHERE id = ?""";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, transaction.kind().name());
                statement.setString(2, transaction.status().name());
                statement.setString(3, transaction.playerName());
                statement.setString(4, transaction.playerUuid());
                statement.setString(5, transaction.amount() == null ? "0" : transaction.amount().toPlainString());
                statement.setString(6, transaction.currency());
                statement.setString(7, productsToJson(transaction.products()));
                statement.setString(8, transaction.createdAt().toString());
                statement.setString(9, Instant.now().toString());
                statement.setString(10, transaction.eventId());
                statement.setString(11, transaction.note());
                statement.setString(12, transaction.subscriptionReference());
                statement.setLong(13, transaction.id());
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Boolean> recordWebhookEvent(String provider, String eventId, String eventType, String outcome) {
        return async(() -> {
            if (eventId == null || eventId.isBlank()) {
                return true;
            }
            String sql = """
                    INSERT OR IGNORE INTO webhook_events (provider, event_id, event_type, received_at, outcome)
                    VALUES (?, ?, ?, ?, ?)""";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, provider);
                statement.setString(2, eventId);
                statement.setString(3, eventType);
                statement.setString(4, Instant.now().toString());
                statement.setString(5, outcome);
                return statement.executeUpdate() > 0;
            }
        });
    }

    @Override
    public CompletableFuture<List<OperationRecord>> operationsForPlayer(String playerName, String playerUuid) {
        return async(() -> {
            String sql = """
                    SELECT * FROM reward_operations
                    WHERE state = 'DEFERRED_OFFLINE'
                    AND (LOWER(player_name) = ? OR (? IS NOT NULL AND player_name = ?))
                    ORDER BY id""";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                String name = playerName == null ? "" : playerName.toLowerCase(java.util.Locale.ROOT);
                statement.setString(1, name);
                statement.setString(2, playerUuid);
                statement.setString(3, playerName);
                List<OperationRecord> result = new ArrayList<>();
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        result.add(readOperation(rs));
                    }
                }
                return result;
            }
        });
    }

    private long scalar(String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getLong(1) : 0L;
        }
    }

    private StoredTransaction readTransaction(ResultSet rs) throws SQLException {
        return new StoredTransaction(
                rs.getLong("id"),
                rs.getString("provider"),
                rs.getString("transaction_id"),
                parseEnum(TransactionKind.class, rs.getString("kind"), TransactionKind.PURCHASE),
                parseEnum(TransactionStatus.class, rs.getString("status"), TransactionStatus.RECEIVED),
                rs.getString("player_name"),
                rs.getString("player_uuid"),
                parseDecimal(rs.getString("amount")),
                rs.getString("currency"),
                productsFromJson(rs.getString("products_json")),
                parseInstant(rs.getString("created_at")),
                parseInstant(rs.getString("updated_at")),
                rs.getString("event_id"),
                rs.getString("note"),
                rs.getString("subscription_reference")
        );
    }

    /* ---------------------------------------------------------------- reversals */

    @Override
    public CompletableFuture<Boolean> recordReversal(String provider, String transactionId, String kind,
                                                     String rawSummary, Instant occurredAt) {
        return async(() -> {
            String sql = """
                    INSERT INTO reversals (provider, transaction_id, kind, raw_summary, occurred_at, applied, received_at)
                    VALUES (?, ?, ?, ?, ?, 0, ?)""";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, provider);
                statement.setString(2, transactionId);
                statement.setString(3, kind);
                statement.setString(4, rawSummary);
                statement.setString(5, (occurredAt == null ? Instant.now() : occurredAt).toString());
                statement.setString(6, Instant.now().toString());
                statement.executeUpdate();
                return true;
            }
        });
    }

    @Override
    public CompletableFuture<Optional<ReversalRecord>> findPendingReversal(String provider, String transactionId) {
        return async(() -> {
            String sql = "SELECT * FROM reversals WHERE provider = ? AND transaction_id = ? AND applied = 0 ORDER BY id LIMIT 1";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, provider);
                statement.setString(2, transactionId);
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next() ? Optional.of(readReversal(rs)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public CompletableFuture<List<ReversalRecord>> unappliedReversals() {
        return async(() -> {
            List<ReversalRecord> result = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT * FROM reversals WHERE applied = 0 ORDER BY id");
                 ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.add(readReversal(rs));
                }
            }
            return result;
        });
    }

    @Override
    public CompletableFuture<Void> markReversalApplied(long reversalId) {
        return async(() -> {
            try (PreparedStatement statement = connection.prepareStatement("UPDATE reversals SET applied = 1 WHERE id = ?")) {
                statement.setLong(1, reversalId);
                statement.executeUpdate();
            }
            return null;
        });
    }

    private ReversalRecord readReversal(ResultSet rs) throws SQLException {
        return new ReversalRecord(rs.getLong("id"), rs.getString("provider"), rs.getString("transaction_id"),
                rs.getString("kind"), rs.getString("raw_summary"), parseInstant(rs.getString("occurred_at")),
                rs.getInt("applied") != 0);
    }

    /* --------------------------------------------------------------- operations */

    @Override
    public CompletableFuture<List<OperationRecord>> saveOperations(long transactionId, List<OperationRecord> operations) {
        return async(() -> {
            List<OperationRecord> saved = new ArrayList<>();
            String sql = """
                    INSERT OR IGNORE INTO reward_operations (transaction_row_id, rule_id, operation_id, op_kind,
                        op_type, payload, player_name, state, attempts, last_error, updated_at, available_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
            for (OperationRecord operation : operations) {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setLong(1, transactionId);
                    statement.setString(2, operation.ruleId());
                    statement.setString(3, operation.operationId());
                    statement.setString(4, operation.kind());
                    statement.setString(5, operation.type());
                    statement.setString(6, operation.payload());
                    statement.setString(7, operation.playerName());
                    statement.setString(8, operation.state().name());
                    statement.setInt(9, operation.attempts());
                    statement.setString(10, operation.lastError());
                    statement.setString(11, operation.updatedAt().toString());
                    statement.setString(12, operation.availableAt().toString());
                    statement.executeUpdate();
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT * FROM reward_operations WHERE transaction_row_id = ? ORDER BY id")) {
                statement.setLong(1, transactionId);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        saved.add(readOperation(rs));
                    }
                }
            }
            return saved;
        });
    }

    @Override
    public CompletableFuture<List<OperationRecord>> operationsFor(long transactionId) {
        return async(() -> {
            List<OperationRecord> result = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT * FROM reward_operations WHERE transaction_row_id = ? ORDER BY id")) {
                statement.setLong(1, transactionId);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        result.add(readOperation(rs));
                    }
                }
            }
            return result;
        });
    }

    @Override
    public CompletableFuture<List<OperationRecord>> operationsInState(List<OperationState> states, int limit) {
        return async(() -> {
            if (states.isEmpty()) {
                return List.of();
            }
            String placeholders = String.join(",", java.util.Collections.nCopies(states.size(), "?"));
            String sql = "SELECT * FROM reward_operations WHERE state IN (" + placeholders + ") ORDER BY id LIMIT ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < states.size(); i++) {
                    statement.setString(i + 1, states.get(i).name());
                }
                statement.setInt(states.size() + 1, Math.max(1, limit));
                List<OperationRecord> result = new ArrayList<>();
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        result.add(readOperation(rs));
                    }
                }
                return result;
            }
        });
    }

    @Override
    public CompletableFuture<List<OperationRecord>> dueOperations(Instant now, int limit) {
        return async(() -> {
            String sql = """
                    SELECT * FROM reward_operations
                    WHERE state IN ('PENDING', 'RETRY_PENDING')
                    AND available_at <= ?
                    ORDER BY id LIMIT ?""";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, now.toString());
                statement.setInt(2, Math.max(1, limit));
                List<OperationRecord> result = new ArrayList<>();
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        result.add(readOperation(rs));
                    }
                }
                return result;
            }
        });
    }

    @Override
    public CompletableFuture<Void> updateOperation(long id, OperationState state, int attempts, String lastError,
                                                  Instant availableAt) {
        return async(() -> {
            String sql = "UPDATE reward_operations SET state = ?, attempts = ?, last_error = ?, updated_at = ?, available_at = ? WHERE id = ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, state.name());
                statement.setInt(2, attempts);
                statement.setString(3, lastError);
                statement.setString(4, Instant.now().toString());
                statement.setString(5, (availableAt == null ? Instant.now() : availableAt).toString());
                statement.setLong(6, id);
                statement.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Long> countOperationsInState(String state) {
        return async(() -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT COUNT(*) FROM reward_operations WHERE state = ?")) {
                statement.setString(1, state);
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }
        });
    }

    private OperationRecord readOperation(ResultSet rs) throws SQLException {
        return new OperationRecord(rs.getLong("id"), rs.getLong("transaction_row_id"), rs.getString("rule_id"),
                rs.getString("operation_id"), rs.getString("op_kind"), rs.getString("op_type"),
                rs.getString("payload"), rs.getString("player_name"),
                parseEnum(OperationState.class, rs.getString("state"), OperationState.PENDING),
                rs.getInt("attempts"), rs.getString("last_error"), parseInstant(rs.getString("updated_at")),
                parseInstant(rs.getString("available_at")));
    }

    /* --------------------------------------------------------------- deliveries */

    @Override
    public CompletableFuture<DeliveryRecord> upsertDelivery(long transactionId, String channel, OperationState state,
                                                            int attempts, String lastError) {
        return async(() -> {
            String sql = """
                    INSERT INTO deliveries (transaction_row_id, channel, state, attempts, last_error, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (transaction_row_id, channel) DO UPDATE SET
                        state = excluded.state, attempts = excluded.attempts,
                        last_error = excluded.last_error, updated_at = excluded.updated_at""";
            Instant now = Instant.now();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, transactionId);
                statement.setString(2, channel);
                statement.setString(3, state.name());
                statement.setInt(4, attempts);
                statement.setString(5, lastError);
                statement.setString(6, now.toString());
                statement.executeUpdate();
            }
            return new DeliveryRecord(transactionId, channel, state, attempts, lastError, now);
        });
    }

    @Override
    public CompletableFuture<List<DeliveryRecord>> deliveriesFor(long transactionId) {
        return async(() -> {
            List<DeliveryRecord> result = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT * FROM deliveries WHERE transaction_row_id = ? ORDER BY id")) {
                statement.setLong(1, transactionId);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        result.add(new DeliveryRecord(rs.getLong("transaction_row_id"), rs.getString("channel"),
                                parseEnum(OperationState.class, rs.getString("state"), OperationState.PENDING),
                                rs.getInt("attempts"), rs.getString("last_error"),
                                parseInstant(rs.getString("updated_at"))));
                    }
                }
            }
            return result;
        });
    }

    @Override
    public CompletableFuture<List<DeliveryRecord>> pendingDeliveries(String channel, int limit) {
        return async(() -> {
            List<DeliveryRecord> result = new ArrayList<>();
            String sql = """
                    SELECT * FROM deliveries WHERE channel = ? AND state IN ('PENDING', 'RETRY_PENDING')
                    ORDER BY id LIMIT ?""";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, channel);
                statement.setInt(2, Math.max(1, limit));
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        result.add(new DeliveryRecord(rs.getLong("transaction_row_id"), rs.getString("channel"),
                                parseEnum(OperationState.class, rs.getString("state"), OperationState.PENDING),
                                rs.getInt("attempts"), rs.getString("last_error"),
                                parseInstant(rs.getString("updated_at"))));
                    }
                }
            }
            return result;
        });
    }

    /* ------------------------------------------------------------ maintenance */

    @Override
    public CompletableFuture<Integer> purgeOlderThan(Instant cutoff) {
        return async(() -> {
            int removed = 0;
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM transactions WHERE created_at < ? AND status IN ('COMPLETED','REFUNDED','CANCELLED','REVOKED','REJECTED')")) {
                statement.setString(1, cutoff.toString());
                removed = statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM webhook_events WHERE received_at < ?")) {
                statement.setString(1, cutoff.toString());
                statement.executeUpdate();
            }
            return removed;
        });
    }

    /* ---------------------------------------------------------------- helpers */

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, E fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static BigDecimal parseDecimal(String raw) {
        try {
            return raw == null ? BigDecimal.ZERO : new BigDecimal(raw);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static Instant parseInstant(String raw) {
        return Json.parseInstant(raw).orElse(Instant.now());
    }

    private static String productsToJson(List<Product> products) {
        JsonArray array = new JsonArray();
        for (Product product : products) {
            JsonObject object = new JsonObject();
            object.addProperty("id", product.id());
            object.addProperty("name", product.name());
            object.addProperty("quantity", product.quantity());
            if (product.price() != null) {
                object.addProperty("price", product.price().toPlainString());
            }
            array.add(object);
        }
        return Json.compact(array);
    }

    private static List<Product> productsFromJson(String raw) {
        Optional<JsonObject> ignored = Optional.empty();
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            JsonElement element = com.google.gson.JsonParser.parseString(raw);
            if (!element.isJsonArray()) {
                return List.of();
            }
            List<Product> products = new ArrayList<>();
            for (JsonElement child : element.getAsJsonArray()) {
                if (!child.isJsonObject()) {
                    continue;
                }
                JsonObject object = child.getAsJsonObject();
                products.add(new Product(
                        object.has("id") ? object.get("id").getAsString() : "unknown",
                        object.has("name") ? object.get("name").getAsString() : "Unknown",
                        object.has("quantity") ? object.get("quantity").getAsInt() : 1,
                        object.has("price") ? new BigDecimal(object.get("price").getAsString()) : null
                ));
            }
            return List.copyOf(products);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            if (connection != null && !connection.isClosed()) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                }
                connection.close();
            }
        } catch (SQLException e) {
            log.warn("Could not close the database cleanly: " + e.getMessage());
        }
    }
}
