package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.UUID;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Bridges Screaming BedWars without linking against implementation internals.
 * The adapter intentionally uses the stable public API surface so the addon
 * can run with the latest 0.2.x release and newer API generations.
 */
public final class BedWarsLifecycleBridge {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, String> previousStates = new HashMap<>();
    private final Map<String, MatchProfile> activeProfiles = new HashMap<>();
    private final Map<String, BukkitTask> scheduledBrokenEvents = new HashMap<>();
    private final BrokenPhaseEvent brokenPhaseEvent;
    private BukkitTask task;
    private boolean warned;

    public BedWarsLifecycleBridge(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        this.brokenPhaseEvent = new BrokenPhaseEvent(plugin);
    }

    public void start() {
        Plugin bedWars = Bukkit.getPluginManager().getPlugin("BedWars");
        if (bedWars == null || !bedWars.isEnabled()) {
            plugin.getLogger().severe("Screaming BedWars was not found or is not enabled.");
            Bukkit.getPluginManager().disablePlugin(plugin);
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::poll, 20L, 20L);
        plugin.getLogger().info("Connected to Screaming BedWars " + bedWars.getDescription().getVersion()
                + " through its public game API.");
    }

    private void poll() {
        try {
            Plugin bedWars = Bukkit.getPluginManager().getPlugin("BedWars");
            Class<?> apiType = Class.forName(
                    "org.screamingsandals.bedwars.api.BedwarsAPI", true, bedWars.getClass().getClassLoader());
            Object api = apiType.getMethod("getInstance").invoke(null);
            Object gamesValue = apiType.getMethod("getGames").invoke(api);
            if (!(gamesValue instanceof Iterable<?> games)) return;

            Map<String, String> seen = new HashMap<>();
            for (Object game : games) {
                Class<?> gameApi = Class.forName(
                        "org.screamingsandals.bedwars.api.game.Game", true, bedWars.getClass().getClassLoader());
                String id = String.valueOf(gameApi.getMethod("getName").invoke(game));
                String state = String.valueOf(gameApi.getMethod("getStatus").invoke(game));
                seen.put(id, state);
                String previous = previousStates.get(id);

                if ("RUNNING".equals(state) && !"RUNNING".equals(previous)) {
                    MatchProfile profile = plugin.getAnomalyDirector().createMatchProfile(id);
                    activeProfiles.put(id, profile);
                    if (profile.phase() != AnomalyPhase.NORMAL) {
                        plugin.getStorage().addWorldInstability(plugin.getConfig().getDouble("world-instability.anomaly-increase", 0.002));
                        recordPlayerEncounters(game, bedWars.getClass().getClassLoader());
                    }
                    plugin.getLogger().fine("Assigned a hidden anomaly profile to arena " + id + ".");
                } else if (isConcluded(state) && "RUNNING".equals(previous)) {
                    MatchProfile profile = activeProfiles.remove(id);
                    if (profile != null) {
                        plugin.getPostMatchDirector().onMatchConcluded(game, profile);
                    }
                } else if (isIdle(state)) {
                    activeProfiles.remove(id);
                }
            }
            previousStates.clear();
            previousStates.putAll(seen);
        } catch (ReflectiveOperationException | RuntimeException exception) {
            if (!warned) {
                warned = true;
                plugin.getLogger().log(Level.SEVERE,
                        "Could not read the Screaming BedWars public API. Match anomalies are paused until compatibility is restored.",
                        exception);
            }
            if (task != null) task.cancel();
        }
    }

    private List<Player> readConnectedPlayers(Object game, ClassLoader bedWarsLoader) throws ReflectiveOperationException {
        Class<?> gameApi = Class.forName(
                "org.screamingsandals.bedwars.api.game.Game", true, bedWarsLoader);
        Object connected = gameApi.getMethod("getConnectedPlayers").invoke(game);
        if (!(connected instanceof Iterable<?> players)) return;
        for (Object player : players) {
            if (player instanceof org.bukkit.entity.Player bukkitPlayer) {
                plugin.getStorage().recordEncounter(bukkitPlayer.getUniqueId());
            }
        }
    }

    private static boolean isConcluded(String state) {
        return "GAME_END_CELEBRATING".equals(state)
                || "REBUILDING".equals(state)
                || "WAITING".equals(state)
                || "DISABLED".equals(state);
    }

    private static boolean isIdle(String state) {
        return "WAITING".equals(state) || "DISABLED".equals(state);
    }

    public MatchProfile getActiveProfile(String arenaName) {
        return activeProfiles.get(arenaName);
    }

    public void stop() {
        if (task != null) task.cancel();
        activeProfiles.clear();
        previousStates.clear();
    }
}
