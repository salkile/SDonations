package com.salkile.sdonations.storage;

/** Filter for history queries. */
public record TransactionQuery(String provider, String status, String player, int limit, int offset) {

    public static TransactionQuery recent(int limit) {
        return new TransactionQuery(null, null, null, limit, 0);
    }
}
