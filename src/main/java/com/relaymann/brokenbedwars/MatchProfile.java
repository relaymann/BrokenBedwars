package com.relaymann.brokenbedwars;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable hidden profile assigned to one match. Match adapters should keep
 * this instance for the lifetime of the arena round and never expose its phase.
 */
public record MatchProfile(
        UUID profileId,
        String matchId,
        AnomalyPhase phase,
        long seed,
        Instant createdAt
) {
    public MatchProfile {
        Objects.requireNonNull(profileId, "profileId");
        Objects.requireNonNull(matchId, "matchId");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(createdAt, "createdAt");
        if (matchId.isBlank()) throw new IllegalArgumentException("matchId cannot be blank");
    }

    public static MatchProfile create(String matchId, AnomalyPhase phase) {
        return new MatchProfile(UUID.randomUUID(), matchId, phase,
                UUID.randomUUID().getMostSignificantBits(), Instant.now());
    }

    public boolean isPostMatchOnly() {
        return false;
    }
}
