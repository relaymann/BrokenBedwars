package com.relaymann.brokenbedwars;

import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PhaseMusicController {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, Session> sessions = new HashMap<>();

    public PhaseMusicController(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(String arena, MatchProfile profile, List<Player> participants) {
        stop(arena);
        Track track = trackFor(profile.phase());
        if (track == null || !plugin.getConfig().getBoolean(track.configPath + ".enabled", true)) {
            return;
        }

        double configuredVolume = plugin.getConfig().getDouble(track.configPath + ".volume", 0.55);
        if (!Double.isFinite(configuredVolume)) configuredVolume = 0.55;
        float volume = (float) Math.max(0.0, Math.min(1.0, configuredVolume));
        long loopInterval = Math.max(20L,
                plugin.getConfig().getLong(track.configPath + ".loop-interval-ticks", track.defaultLoopTicks));

        Session session = new Session(arena, participants, track.soundId, volume, loopInterval);
        sessions.put(arena, session);
        session.syncTask = plugin.getServer().getScheduler().runTaskTimer(
                plugin, () -> synchronize(session), 1L, 20L);
        synchronize(session);
    }

    private static Track trackFor(AnomalyPhase phase) {
        return switch (phase) {
            case DISTURBED -> new Track("brokenbedwars:wet_hands", "music.disturbed", 4110L);
            case CORRUPTED -> new Track("brokenbedwars:hoggstrom_corrupted",
                    "music.corrupted", 1771L);
            case BROKEN -> new Track("brokenbedwars:minecraft_corrupted",
                    "music.broken", 5084L);
            case NORMAL, UNUSUAL -> null;
        };
    }

    private void synchronize(Session session) {
        if (sessions.get(session.arena) != session) {
            stopSession(session);
            return;
        }

        Set<UUID> connected = new HashSet<>();
        for (Player player : new ArrayList<>(session.participants)) {
            if (player == null || !player.isOnline()) continue;
            UUID playerId = player.getUniqueId();
            connected.add(playerId);
            if (session.loopTasks.containsKey(playerId)) continue;

            startPlayer(session, player);
        }

        for (UUID playerId : new ArrayList<>(session.loopTasks.keySet())) {
            if (!connected.contains(playerId)) stopPlayer(session, playerId);
        }
    }

    private void startPlayer(Session session, Player player) {
        if (player == null || !player.isOnline()
                || sessions.get(session.arena) != session) return;
        UUID playerId = player.getUniqueId();
        if (session.loopTasks.containsKey(playerId)) return;
        play(player, session.soundId, session.volume);
        BukkitTask loop = plugin.getServer().getScheduler().runTaskTimer(
                plugin, () -> {
                    boolean participant = session.participants.stream().anyMatch(
                            current -> current != null && current.getUniqueId().equals(playerId)
                                    && current.isOnline());
                    if (sessions.get(session.arena) != session
                            || !player.isOnline() || !participant) {
                        stopPlayer(session, playerId);
                        return;
                    }
                    play(player, session.soundId, session.volume);
                }, session.loopInterval, session.loopInterval);
        session.loopTasks.put(playerId, loop);
        session.players.put(playerId, player);
    }

    public void onResourcePackLoaded(Player player) {
        if (player == null || !player.isOnline()) return;
        UUID playerId = player.getUniqueId();
        for (Session session : new ArrayList<>(sessions.values())) {
            boolean participant = session.participants.stream().anyMatch(
                    current -> current != null && current.getUniqueId().equals(playerId));
            if (!participant) continue;
            stopPlayer(session, playerId);
            startPlayer(session, player);
        }
    }

    private static void play(Player player, String soundId, float volume) {
        Location location = player.getLocation();
        player.playSound(location, soundId, SoundCategory.MUSIC, volume, 1.0f);
    }

    private void stopPlayer(Session session, UUID playerId) {
        BukkitTask loop = session.loopTasks.remove(playerId);
        if (loop != null) loop.cancel();
        Player player = session.players.remove(playerId);
        if (player != null && player.isOnline()) {
            player.stopSound(session.soundId, SoundCategory.MUSIC);
        }
    }

    public void stop(String arena) {
        Session session = sessions.remove(arena);
        if (session != null) stopSession(session);
    }

    private void stopSession(Session session) {
        if (session.syncTask != null) session.syncTask.cancel();
        for (UUID playerId : new ArrayList<>(session.loopTasks.keySet())) {
            stopPlayer(session, playerId);
        }
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(sessions.keySet())) stop(arena);
    }

    private record Track(String soundId, String configPath, long defaultLoopTicks) {
    }

    private static final class Session {
        private final String arena;
        private final List<Player> participants;
        private final String soundId;
        private final float volume;
        private final long loopInterval;
        private final Map<UUID, BukkitTask> loopTasks = new HashMap<>();
        private final Map<UUID, Player> players = new HashMap<>();
        private BukkitTask syncTask;

        private Session(String arena, List<Player> participants, String soundId,
                        float volume, long loopInterval) {
            this.arena = arena;
            this.participants = participants;
            this.soundId = soundId;
            this.volume = volume;
            this.loopInterval = loopInterval;
        }
    }
}
