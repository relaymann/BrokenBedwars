package com.relaymann.brokenbedwars;

import java.util.UUID;

public record PlayerMatchProfile(
        UUID playerId,
        UUID matchProfileId,
        int priorEncounters,
        int priorDiscoveries,
        long personalSeed
) {
    public static PlayerMatchProfile create(UUID playerId, MatchProfile match,
                                            int priorEncounters, int priorDiscoveries) {
        long seed = match.seed() ^ playerId.getMostSignificantBits() ^ playerId.getLeastSignificantBits();
        return new PlayerMatchProfile(playerId, match.profileId(),
                Math.max(0, priorEncounters), Math.max(0, priorDiscoveries), seed);
    }

    public boolean hasPriorEncounter() {
        return priorEncounters > 0;
    }

    public boolean hasPriorDiscovery() {
        return priorDiscoveries > 0;
    }
}
