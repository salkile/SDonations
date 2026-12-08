package com.salkile.sdonations.reward;

import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.config.RevocationSettings;
import com.salkile.sdonations.config.RewardOperation;
import com.salkile.sdonations.config.RewardRule;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.platform.Players;
import com.salkile.sdonations.storage.OperationRecord;
import com.salkile.sdonations.storage.OperationState;
import com.salkile.sdonations.storage.Storage;
import com.salkile.sdonations.util.Placeholders;
import com.salkile.sdonations.util.SdLog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Applies configured revocations when a purchase is reversed.
 *
 * <p>Behaviour is deliberately provider-driven, not assumed:</p>
 * <ul>
 *   <li>refund / chargeback: revoke when enabled, because the money is gone;</li>
 *   <li>subscription ended: revoke, because the period the customer paid for is over;</li>
 *   <li>subscription cancellation requested: by default <em>nothing</em> is revoked, since the paid
 *       period is still running — the provider sends {@code recurring-payment.ended} afterwards;</li>
 *   <li>when revocation is disabled, the purchase stays and staff is informed through the log.</li>
 * </ul>
 *
 * <p>Revocation operations are stored in the same table as rewards with {@code kind=REVOKE}, so they
 * inherit retry and audit history.</p>
 */
public final class RevocationEngine {

    private final Storage storage;
    private final RewardEngine rewards;
    private final RewardCommandRunner runner;
    private final Players players;
    private final SdLog log;

    public RevocationEngine(Storage storage, RewardEngine rewards, RewardCommandRunner runner, Players players,
                            SdLog log) {
        this.storage = storage;
        this.rewards = rewards;
        this.runner = runner;
        this.players = players;
        this.log = log;
    }

    /**
     * Reverses the rewards of a purchase according to configuration.
     *
     * @return a result describing what was revoked
     */
    public CompletableFuture<Result> reverse(Transaction transaction, TransactionKind kind, Settings snapshot) {
        List<RewardRule> rules = RewardSelector.select(transaction, snapshot);
        List<OperationRecord> operations = new ArrayList<>();
        Instant now = Instant.now();
        boolean anyEnabled = false;
        int skippedRules = 0;

        for (RewardRule rule : rules) {
            RevocationSettings revocation = rule.revocation();
            if (!revocation.appliesTo(kind)) {
                if (revocation.enabled() && kind != TransactionKind.SUBSCRIPTION_CANCELLATION_REQUESTED) {
                    skippedRules++;
                }
                continue;
            }
            anyEnabled = true;
            for (RewardOperation operation : revocation.operations()) {
                String payload = Placeholders.apply(operation.payload(),
                        Placeholders.forTransaction(transaction, snapshot.serverName()));
                operations.add(new OperationRecord(0L, transaction.id(), rule.id() + "-revoke",
                        operation.id() + "-revoke", "REVOKE", operation.type(), payload,
                        transaction.playerName(), OperationState.PENDING, 0, null, now, now));
            }
        }

        if (!anyEnabled) {
            log.info("Reversal {} for transaction {} did not revoke anything (automatic revocation "
                    + "disabled or no rule matched)", kind, transaction.transactionId());
            return CompletableFuture.completedFuture(new Result(false, 0, skippedRules));
        }
        if (operations.isEmpty()) {
            log.warn("Reversal {} for transaction {}: revocation is enabled but no revoke command is "
                    + "configured for the matching rule(s)", kind, transaction.transactionId());
            return CompletableFuture.completedFuture(new Result(false, 0, skippedRules));
        }

        final int skipped = skippedRules;
        return storage.saveOperations(transaction.id(), operations).thenCompose(saved -> {
            List<CompletableFuture<Void>> executions = new ArrayList<>();
            for (OperationRecord operation : saved) {
                executions.add(executeRevocation(operation, transaction, snapshot));
            }
            CompletableFuture<Void> all = CompletableFuture.allOf(executions.toArray(CompletableFuture[]::new));
            return all.exceptionally(error -> null).thenCompose(v -> notify(transaction, kind, snapshot, rules))
                    .thenApply(v -> new Result(true, saved.size(), skipped));
        });
    }

    private CompletableFuture<Void> executeRevocation(OperationRecord operation, Transaction transaction,
                                                      Settings snapshot) {
        long delaySeconds = 0;
        for (RewardRule rule : snapshot.rewardRules()) {
            if (rule.id().equals(operation.ruleId().replace("-revoke", ""))) {
                for (RewardOperation config : rule.revocation().operations()) {
                    if (operation.operationId().equals(config.id() + "-revoke")) {
                        delaySeconds = config.delaySeconds();
                    }
                }
            }
        }
        final long delay = delaySeconds;
        final Instant available = Instant.now().plusSeconds(delay);
        return storage.updateOperation(operation.id(), OperationState.RUNNING, 1, null, Instant.now())
                .thenCompose(v -> {
                    CompletableFuture<Void> execution = "MESSAGE".equalsIgnoreCase(operation.type())
                            ? runner.messagePlayer(operation.playerName(), operation.payload()).thenAccept(sent -> {
                                if (!sent) {
                                    throw new IllegalStateException("player is not online");
                                }
                            })
                            : runner.runConsole(operation.payload());
                    return execution.handle((ignored, error) -> {
                        if (error == null) {
                            storage.updateOperation(operation.id(), OperationState.COMPLETED, 1, null, available);
                            log.info("Revoked reward {} of transaction {} ({})",
                                    operation.operationId(), transaction.transactionId(), operation.type());
                        } else {
                            storage.updateOperation(operation.id(), OperationState.RETRY_PENDING, 1,
                                    error.getMessage(), Instant.now().plusSeconds(30));
                            log.warn("Revocation {} failed for transaction {}: {}",
                                    operation.operationId(), transaction.transactionId(), error.getMessage());
                        }
                        return null;
                    });
                });
    }

    private CompletableFuture<Void> notify(Transaction transaction, TransactionKind kind, Settings snapshot,
                                           List<RewardRule> rules) {
        boolean notifyPlayer = rules.stream().anyMatch(rule -> rule.revocation().notifyPlayer());
        boolean notifyAdmins = rules.stream().anyMatch(rule -> rule.revocation().notifyAdmins());
        CompletableFuture<Void> future = CompletableFuture.completedFuture(null);
        if (notifyPlayer && players.online(transaction.playerName()).isPresent()) {
            Map<String, String> placeholders = Placeholders.forTransaction(transaction, snapshot.serverName());
            String message = Placeholders.apply("<red>Your purchase of <white>{product}</white> was "
                    + "reversed by the store.</red>", placeholders);
            future = future.thenCompose(v -> runner.messagePlayer(transaction.playerName(), message)
                    .thenApply(ignored -> null));
        }
        if (notifyAdmins) {
            String message = "[SDonations] " + kind + " applied to " + transaction.transactionId()
                    + " (" + transaction.playerName() + ", " + transaction.productNames() + ")";
            future = future.thenCompose(v -> runner.runConsole("say " + message).exceptionally(error -> null));
        }
        return future;
    }

    /** Result of a reversal. */
    public record Result(boolean revoked, int operations, int rulesSkipped) {
    }
}
