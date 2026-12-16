package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class EndingPresentation {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, PendingEnding> pending = new ConcurrentHashMap<>();

    public EndingPresentation(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void queue(Object game, MatchProfile profile) {
        List<UUID> participants = new ArrayList<>();
        try {
            Plugin bedWars = Bukkit.getPluginManager().getPlugin("BedWars");
            if (bedWars != null) {
                Class<?> gameApi = Class.forName(
                        "org.screamingsandals.bedwars.api.game.Game", true, bedWars.getClass().getClassLoader());
                Object connected = gameApi.getMethod("getConnectedPlayers").invoke(game);
                if (connected instanceof Iterable<?> players) {
                    for (Object value : players) {
                        if (value instanceof Player player) participants.add(player.getUniqueId());
                    }
                }
            }
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().warning("Could not snapshot players for a selected post-match event.");
        }
        queue(profile, participants);
    }

    public void queue(MatchProfile profile, List<UUID> participants) {
        pending.put(profile.matchId(), new PendingEnding(profile.matchId(), profile, List.copyOf(participants)));
        while (pending.size() > 64) {
            String oldest = pending.keySet().stream().findFirst().orElse(null);
            if (oldest == null) break;
            pending.remove(oldest);
        }
    }

    public PendingEnding getPending(String arenaName) {
        return pending.get(arenaName);
    }

    public PendingEnding removePending(String arenaName) {
        return pending.remove(arenaName);
    }

    public record PendingEnding(String matchId, MatchProfile profile, List<UUID> participants) { }
}
