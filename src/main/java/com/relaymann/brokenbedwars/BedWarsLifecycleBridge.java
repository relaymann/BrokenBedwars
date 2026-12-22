package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

public final class BedWarsLifecycleBridge {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, String> previousStates = new HashMap<>();
    private final Map<String, MatchProfile> activeProfiles = new HashMap<>();
    private final Map<String, AnomalyPhase> upcomingPhases = new HashMap<>();
    private final Set<String> forcedEndingMatches = new HashSet<>();
    private final Set<String> endingQueuedMatches = new HashSet<>();
    private Listener bedWarsEndingListener;
    private AnomalyPhase nextMatchPhaseOverride;
    private boolean nextMatchEndingOverride;
    private final Map<String, Map<java.util.UUID, PlayerMatchProfile>> playerProfiles = new HashMap<>();
    private final Map<String, List<Player>> activeParticipants = new HashMap<>();
    private final Map<String, List<Entity>> activeShopkeepers = new HashMap<>();
    private final Map<String, BukkitTask> scheduledBrokenEvents = new HashMap<>();
    private final BrokenPhaseEvent brokenPhaseEvent;
    private final MatchAtmosphere matchAtmosphere;
    private final NullStalker nullStalker;
    private final FalsePlayerApparition falsePlayerApparition;
    private final MatchGlitchDirector matchGlitchDirector;
    private final MatchChatAnomalyDirector matchChatAnomalyDirector;
    private final CircuitEncounter circuitEncounter;
    private final PhaseMusicController phaseMusicController;
    private final PhaseVoiceLineController phaseVoiceLineController;
    private final NpcShopkeeperVoiceController npcShopkeeperVoiceController;
    private BukkitTask task;
    private boolean warned;

    public BedWarsLifecycleBridge(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        this.brokenPhaseEvent = new BrokenPhaseEvent(plugin);
        this.matchAtmosphere = new MatchAtmosphere(plugin);
        this.nullStalker = new NullStalker(plugin, matchAtmosphere);
        this.falsePlayerApparition = new FalsePlayerApparition(plugin);
        this.matchGlitchDirector = new MatchGlitchDirector(plugin);
        this.matchChatAnomalyDirector = new MatchChatAnomalyDirector(plugin);
        this.circuitEncounter = new CircuitEncounter(plugin);
        this.phaseMusicController = new PhaseMusicController(plugin);
        this.phaseVoiceLineController = new PhaseVoiceLineController(plugin);
        this.npcShopkeeperVoiceController = new NpcShopkeeperVoiceController(plugin);
    }

    public void start() {
        Plugin bedWars = Bukkit.getPluginManager().getPlugin("BedWars");
        if (bedWars == null || !bedWars.isEnabled()) {
            plugin.getLogger().severe("Screaming BedWars was not found or is not enabled.");
            Bukkit.getPluginManager().disablePlugin(plugin);
            return;
        }
        registerEndingEventListener(bedWars);
        long interval = Math.max(1L, plugin.getConfig().getLong("integration.poll-interval-ticks", 5L));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::poll, interval, interval);
        plugin.getLogger().info("Connected to Screaming BedWars " + bedWars.getDescription().getVersion()
                + " through its public game API.");
    }

    @SuppressWarnings("unchecked")
    private void registerEndingEventListener(Plugin bedWars) {
        try {
            Class<?> rawEvent = Class.forName(
                    "org.screamingsandals.bedwars.api.events.BedwarsGameEndingEvent", true,
                    bedWars.getClass().getClassLoader());
            Class<? extends Event> eventType = rawEvent.asSubclass(Event.class);
            bedWarsEndingListener = new Listener() { };
            Bukkit.getPluginManager().registerEvent(eventType, bedWarsEndingListener, EventPriority.LOWEST,
                    (listener, event) -> handleBedWarsGameEnding(event, bedWars.getClass().getClassLoader()),
                    plugin, true);
            plugin.getLogger().info("Registered the BedWars game-ending event hook.");
        } catch (ClassNotFoundException exception) {
            plugin.getLogger().warning("This BedWars version does not expose BedwarsGameEndingEvent; "
                    + "the lifecycle poll will be used as the ending fallback.");
        } catch (RuntimeException exception) {
            plugin.getLogger().log(Level.WARNING,
                    "Could not register the BedWars game-ending event hook; using lifecycle polling.", exception);
        }
    }

    private void handleBedWarsGameEnding(Event event, ClassLoader bedWarsLoader) {
        try {
            Object game = event.getClass().getMethod("getGame").invoke(event);
            Class<?> gameApi = Class.forName(
                    "org.screamingsandals.bedwars.api.game.Game", true, bedWarsLoader);
            String arena = String.valueOf(gameApi.getMethod("getName").invoke(game));
            MatchProfile profile = activeProfiles.get(arena);
            if (profile == null || !endingQueuedMatches.add(arena)) return;

            List<Player> players = new ArrayList<>(readConnectedPlayers(game, gameApi));
            if (players.isEmpty()) {
                players.addAll(activeParticipants.getOrDefault(arena, List.of()));
            }
            List<java.util.UUID> participants = players.stream()
                    .filter(player -> player != null && player.isOnline())
                    .map(Player::getUniqueId).distinct().toList();
            boolean forceEnding = forcedEndingMatches.remove(arena);
            if (!"DISABLED".equals(String.valueOf(gameApi.getMethod("getStatus").invoke(game)))) {
                plugin.getPostMatchDirector().onMatchConcluded(profile, participants, forceEnding);
                plugin.getLogger().info("Started the post-match Ending sequence for arena " + arena
                        + " before BedWars returns players to the lobby.");
            }
        } catch (ReflectiveOperationException | RuntimeException exception) {
            plugin.getLogger().log(Level.WARNING,
                    "Could not start the Ending sequence from BedWars' game-ending event.", exception);
        }
    }

    private void poll() {
        try {
            Plugin bedWars = Bukkit.getPluginManager().getPlugin("BedWars");
            if (bedWars == null || !bedWars.isEnabled()) return;
            ClassLoader bedWarsLoader = bedWars.getClass().getClassLoader();
            Class<?> apiType = Class.forName(
                    "org.screamingsandals.bedwars.api.BedwarsAPI", true, bedWarsLoader);
            Class<?> gameApi = Class.forName(
                    "org.screamingsandals.bedwars.api.game.Game", true, bedWarsLoader);
            Object api = apiType.getMethod("getInstance").invoke(null);
            Object gamesValue;
            try {
                gamesValue = apiType.getMethod("getGames").invoke(api);
            } catch (NoSuchMethodException exception) {
                Object gameManager = apiType.getMethod("getGameManager").invoke(api);
                Class<?> managerApi = Class.forName(
                        "org.screamingsandals.bedwars.api.game.GameManager", true, bedWarsLoader);
                gamesValue = managerApi.getMethod("getGames").invoke(gameManager);
            }
            if (!(gamesValue instanceof Iterable<?> games)) return;

            Map<String, String> seen = new HashMap<>();
            for (Object game : games) {
                String id = String.valueOf(gameApi.getMethod("getName").invoke(game));
                String state = String.valueOf(gameApi.getMethod("getStatus").invoke(game));
                seen.put(id, state);
                String previous = previousStates.get(id);

                if ("RUNNING".equals(state) && !"RUNNING".equals(previous)) {
                    AnomalyPhase nextPhase = upcomingPhases.remove(id);
                    if (nextMatchPhaseOverride != null) {
                        nextPhase = nextMatchPhaseOverride;
                        nextMatchPhaseOverride = null;
                    }
                    if (nextMatchEndingOverride) {
                        forcedEndingMatches.add(id);
                        nextMatchEndingOverride = false;
                    }
                    MatchProfile profile = nextPhase == null
                            ? plugin.getAnomalyDirector().createMatchProfile(id)
                            : MatchProfile.create(id, nextPhase);
                    endingQueuedMatches.remove(id);
                    activeProfiles.put(id, profile);
                    List<Player> participants = new ArrayList<>(readConnectedPlayers(game, gameApi));
                    activeParticipants.put(id, participants);
                    matchAtmosphere.start(id, profile, participants, () -> activeProfiles.get(id) == profile);
                    List<Entity> shopkeepers = new ArrayList<>(readShopkeepers(game, gameApi, bedWarsLoader));
                    activeShopkeepers.put(id, shopkeepers);
                    phaseMusicController.start(id, profile, participants);
                    phaseVoiceLineController.start(id, profile, participants);
                    npcShopkeeperVoiceController.start(id, profile, participants, shopkeepers);
                    Map<java.util.UUID, PlayerMatchProfile> individual = new HashMap<>();
                    for (Player player : participants) {
                        individual.put(player.getUniqueId(), PlayerMatchProfile.create(
                                player.getUniqueId(), profile,
                                plugin.getStorage().getEncounterCount(player.getUniqueId()),
                                plugin.getStorage().getPlayerDiscoveryCount(player.getUniqueId())));
                        if (profile.phase() != AnomalyPhase.NORMAL) {
                            plugin.getStorage().recordEncounter(player.getUniqueId());
                        }
                    }
                    playerProfiles.put(id, individual);
                    if (profile.phase() != AnomalyPhase.NORMAL) {
                        plugin.getStorage().addWorldInstability(
                                plugin.getConfig().getDouble("world-instability.anomaly-increase", 0.002));
                    }
                    if (profile.phase() != AnomalyPhase.NORMAL) {
                        nullStalker.start(id, profile, participants, () -> activeProfiles.get(id) == profile);
                        falsePlayerApparition.start(id, profile, participants, () -> activeProfiles.get(id) == profile);
                        circuitEncounter.start(id, profile, participants, () -> activeProfiles.get(id) == profile);
                    }
                    matchGlitchDirector.start(id, profile, participants, () -> activeProfiles.get(id) == profile);
                    matchChatAnomalyDirector.start(id, profile, participants, () -> activeProfiles.get(id) == profile);
                    if (profile.phase() == AnomalyPhase.BROKEN) {
                        scheduledBrokenEvents.put(id, brokenPhaseEvent.schedule(
                                participants, profile, () -> activeProfiles.get(id) == profile));
                    }
                    plugin.getLogger().fine("Assigned a hidden anomaly profile to arena " + id + ".");
                } else if ("RUNNING".equals(state) && "RUNNING".equals(previous)) {
                    List<Player> participants = activeParticipants.get(id);
                    if (participants != null) {
                        participants.clear();
                        participants.addAll(readConnectedPlayers(game, gameApi));
                        List<Entity> shopkeepers = activeShopkeepers.get(id);
                        if (shopkeepers != null) {
                            shopkeepers.clear();
                            shopkeepers.addAll(readShopkeepers(game, gameApi, bedWarsLoader));
                        }
                        Map<java.util.UUID, PlayerMatchProfile> individual = playerProfiles.get(id);
                        MatchProfile profile = activeProfiles.get(id);
                        if (individual != null && profile != null) {
                            for (Player player : participants) {
                                java.util.UUID playerId = player.getUniqueId();
                                individual.computeIfAbsent(playerId, ignored -> {
                                    int priorEncounters = plugin.getStorage().getEncounterCount(playerId);
                                    int priorDiscoveries = plugin.getStorage().getPlayerDiscoveryCount(playerId);
                                    PlayerMatchProfile playerProfile = PlayerMatchProfile.create(
                                            playerId, profile, priorEncounters, priorDiscoveries);
                                    if (profile.phase() != AnomalyPhase.NORMAL) {
                                        plugin.getStorage().recordEncounter(playerId);
                                    }
                                    return playerProfile;
                                });
                            }
                        }
                    }
                } else if (isConcluded(state) && "RUNNING".equals(previous)) {
                    List<Player> endingParticipants = new ArrayList<>(activeParticipants.getOrDefault(id, List.of()));
                    matchGlitchDirector.stopWithParticipants(id, endingParticipants, true);
                    matchChatAnomalyDirector.stop(id);
                    if (plugin.getNullDialogueListener() != null) plugin.getNullDialogueListener().resetMentions(endingParticipants);
                    MatchProfile profile = activeProfiles.remove(id);
                    Map<java.util.UUID, PlayerMatchProfile> individual = playerProfiles.remove(id);
                    activeParticipants.remove(id);
                    activeShopkeepers.remove(id);
                    npcShopkeeperVoiceController.stop(id);
                    phaseMusicController.stop(id);
                    phaseVoiceLineController.stop(id);
                    nullStalker.stop(id);
                    falsePlayerApparition.stop(id);
                    circuitEncounter.stop(id);
                    matchAtmosphere.stop(id);
                    if (plugin.getModelEngineBridge() != null) plugin.getModelEngineBridge().cleanupMatch(id);
                    BukkitTask brokenTask = scheduledBrokenEvents.remove(id);
                    if (brokenTask != null) brokenTask.cancel();
                    boolean forceEnding = forcedEndingMatches.remove(id);
                    boolean endingAlreadyQueued = endingQueuedMatches.remove(id);
                    if (profile != null && !"DISABLED".equals(state) && !endingAlreadyQueued) {
                        List<java.util.UUID> participants = individual == null
                                ? List.of() : List.copyOf(individual.keySet());
                        plugin.getPostMatchDirector().onMatchConcluded(profile, participants, forceEnding);
                    }
                } else if (isIdle(state)) {
                    List<Player> idleParticipants = activeParticipants.getOrDefault(id, List.of());
                    matchGlitchDirector.stopWithParticipants(id, idleParticipants, false);
                    matchChatAnomalyDirector.stop(id);
                    if (plugin.getNullDialogueListener() != null) plugin.getNullDialogueListener().resetMentions(idleParticipants);
                    forcedEndingMatches.remove(id);
                    endingQueuedMatches.remove(id);
                    phaseMusicController.stop(id);
                    phaseVoiceLineController.stop(id);
                    activeProfiles.remove(id);
                    playerProfiles.remove(id);
                    activeParticipants.remove(id);
                    activeShopkeepers.remove(id);
                    npcShopkeeperVoiceController.stop(id);
                    nullStalker.stop(id);
                    falsePlayerApparition.stop(id);
                    circuitEncounter.stop(id);
                    matchAtmosphere.stop(id);
                    if (plugin.getModelEngineBridge() != null) plugin.getModelEngineBridge().cleanupMatch(id);
                    BukkitTask idleBrokenTask = scheduledBrokenEvents.remove(id);
                    if (idleBrokenTask != null) idleBrokenTask.cancel();
                    if ("WAITING".equals(state)) {
                        upcomingPhases.computeIfAbsent(id, ignored -> plugin.getAnomalyDirector().selectPhase());
                    }
                }
            }
            for (String arena : new ArrayList<>(activeProfiles.keySet())) {
                if (seen.containsKey(arena)) continue;
                List<Player> missingArenaParticipants = activeParticipants.getOrDefault(arena, List.of());
                matchGlitchDirector.stopWithParticipants(arena, missingArenaParticipants, false);
                matchChatAnomalyDirector.stop(arena);
                if (plugin.getNullDialogueListener() != null) plugin.getNullDialogueListener().resetMentions(missingArenaParticipants);
                activeProfiles.remove(arena);
                forcedEndingMatches.remove(arena);
                endingQueuedMatches.remove(arena);
                phaseMusicController.stop(arena);
                phaseVoiceLineController.stop(arena);
                playerProfiles.remove(arena);
                activeParticipants.remove(arena);
                activeShopkeepers.remove(arena);
                npcShopkeeperVoiceController.stop(arena);
                nullStalker.stop(arena);
                falsePlayerApparition.stop(arena);
                circuitEncounter.stop(arena);
                matchAtmosphere.stop(arena);
                if (plugin.getModelEngineBridge() != null) plugin.getModelEngineBridge().cleanupMatch(arena);
                BukkitTask brokenTask = scheduledBrokenEvents.remove(arena);
                if (brokenTask != null) brokenTask.cancel();
            }
            for (String arena : new ArrayList<>(scheduledBrokenEvents.keySet())) {
                if (!seen.containsKey(arena)) {
                    BukkitTask brokenTask = scheduledBrokenEvents.remove(arena);
                    if (brokenTask != null) brokenTask.cancel();
                }
            }
            upcomingPhases.keySet().retainAll(seen.keySet());
            previousStates.clear();
            previousStates.putAll(seen);
        } catch (ReflectiveOperationException | RuntimeException exception) {
            if (!warned) {
                warned = true;
                plugin.getLogger().log(Level.SEVERE,
                        "Could not read the Screaming BedWars public API. Match anomalies are paused until compatibility is restored.",
                        exception);
            }
        }
    }

    private List<Entity> readShopkeepers(Object game, Class<?> gameApi, ClassLoader bedWarsLoader) {
        try {
            Object storesValue = gameApi.getMethod("getGameStores").invoke(game);
            if (!(storesValue instanceof Iterable<?> stores)) return List.of();
            Class<?> storeApi = Class.forName(
                    "org.screamingsandals.bedwars.api.game.GameStore", true, bedWarsLoader);
            var getEntity = storeApi.getMethod("getEntity");
            List<Entity> result = new ArrayList<>();
            for (Object store : stores) {
                if (store == null) continue;
                Object entity = getEntity.invoke(store);
                if (entity instanceof Entity shopkeeper && shopkeeper.isValid()) {
                    result.add(shopkeeper);
                }
            }
            return result;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            return List.of();
        }
    }

    private List<Player> readConnectedPlayers(Object game, Class<?> gameApi)
            throws ReflectiveOperationException {
        Object connected = gameApi.getMethod("getConnectedPlayers").invoke(game);
        if (!(connected instanceof Iterable<?> players)) return List.of();
        List<Player> result = new ArrayList<>();
        for (Object player : players) {
            if (player instanceof Player bukkitPlayer) result.add(bukkitPlayer);
        }
        return result;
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


    public boolean spawnManualCircuit(Player target) {
        return target != null && circuitEncounter.spawnManual(target);
    }

    public boolean spawnManualFakePlayer(Player target) {
        return target != null && falsePlayerApparition.spawnManual(target);
    }

    public boolean spawnManualNull(Player target) {
        return target != null && nullStalker.spawnManual(target);
    }

    public void setNextMatchPhase(AnomalyPhase phase) {
        if (phase == null) throw new IllegalArgumentException("phase cannot be null");
        nextMatchPhaseOverride = phase;
        nextMatchEndingOverride = false;
    }

    public void setNextMatchEnding() {
        nextMatchPhaseOverride = null;
        nextMatchEndingOverride = true;
    }

    public void onResourcePackLoaded(Player player) {
        phaseMusicController.onResourcePackLoaded(player);
    }

    public boolean isPlayerInMatchWithNull(java.util.UUID playerId) {
        return matchGlitchDirector.hasNullJoinedFor(playerId);
    }

    public boolean isPlayerInBrokenMatch(java.util.UUID playerId) {
        for (Map.Entry<String, MatchProfile> entry : activeProfiles.entrySet()) {
            if (entry.getValue().phase() != AnomalyPhase.BROKEN) continue;
            List<Player> participants = activeParticipants.get(entry.getKey());
            if (participants != null && participants.stream()
                    .anyMatch(player -> player.getUniqueId().equals(playerId))) return true;
        }
        return false;
    }

    public Map<String, AnomalyPhase> getPhaseOverview() {
        Map<String, AnomalyPhase> result = new java.util.TreeMap<>();
        for (Map.Entry<String, MatchProfile> entry : activeProfiles.entrySet()) {
            result.put(entry.getKey(), entry.getValue().phase());
        }
        for (Map.Entry<String, AnomalyPhase> entry : upcomingPhases.entrySet()) {
            result.putIfAbsent(entry.getKey(), entry.getValue());
        }
        return java.util.Collections.unmodifiableMap(result);
    }

    public int getActiveMatchCount() {
        return activeProfiles.size();
    }

    public MatchProfile getActiveProfile(String arenaName) {
        return activeProfiles.get(arenaName);
    }

    public PlayerMatchProfile getPlayerProfile(String arenaName, java.util.UUID playerId) {
        Map<java.util.UUID, PlayerMatchProfile> profiles = playerProfiles.get(arenaName);
        return profiles == null ? null : profiles.get(playerId);
    }

    public void stop() {
        if (task != null) task.cancel();
        nullStalker.stopAll();
        falsePlayerApparition.stopAll();
        matchGlitchDirector.stopAll();
        matchChatAnomalyDirector.stopAll();
        if (plugin.getNullDialogueListener() != null) {
            for (List<Player> players : activeParticipants.values()) {
                plugin.getNullDialogueListener().resetMentions(players);
            }
        }
        circuitEncounter.stopAll();
        matchAtmosphere.stopAll();
        if (plugin.getModelEngineBridge() != null) plugin.getModelEngineBridge().cleanupAllMatches();
        phaseMusicController.stopAll();
        phaseVoiceLineController.stopAll();
        npcShopkeeperVoiceController.stopAll();
        for (BukkitTask scheduled : scheduledBrokenEvents.values()) scheduled.cancel();
        scheduledBrokenEvents.clear();
        activeProfiles.clear();
        upcomingPhases.clear();
        forcedEndingMatches.clear();
        endingQueuedMatches.clear();
        if (bedWarsEndingListener != null) {
            org.bukkit.event.HandlerList.unregisterAll(bedWarsEndingListener);
            bedWarsEndingListener = null;
        }
        nextMatchPhaseOverride = null;
        nextMatchEndingOverride = false;
        playerProfiles.clear();
        activeParticipants.clear();
        activeShopkeepers.clear();
        previousStates.clear();
    }
}
