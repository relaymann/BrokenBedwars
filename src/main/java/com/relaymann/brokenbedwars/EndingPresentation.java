package com.relaymann.brokenbedwars;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds selected post-match events until the audience and safe arena handoff
 * are resolved. It deliberately does not alter BedWars players or world state.
 */
public final class EndingPresentation {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, PendingEnding> pending = new ConcurrentHashMap<>();

    public EndingPresentation(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void queue(Object game, MatchProfile profile) {
        pending.put(profile.matchId(), new PendingEnding(game, profile));
        plugin.getLogger().fine("Queued The Ending for arena " + profile.matchId() + ".");
    }

    public PendingEnding getPending(String arenaName) {
        return pending.get(arenaName);
    }

    public PendingEnding removePending(String arenaName) {
        return pending.remove(arenaName);
    }

    public record PendingEnding(Object game, MatchProfile profile) { }
}
