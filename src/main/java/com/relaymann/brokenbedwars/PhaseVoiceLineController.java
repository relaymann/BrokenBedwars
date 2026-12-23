package com.relaymann.brokenbedwars;

import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class PhaseVoiceLineController {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, Session> sessions = new HashMap<>();

    public PhaseVoiceLineController(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(String arena, MatchProfile profile, List<Player> participants) {
        stop(arena);
        List<String> lines = linesFor(profile.phase());
        if (lines.isEmpty()) return;

        Session session = new Session(arena, participants, lines);
        sessions.put(arena, session);
        session.syncTask = plugin.getServer().getScheduler().runTaskTimer(
                plugin, () -> synchronize(session), 1L, 20L);
        synchronize(session);
    }

    private static List<String> linesFor(AnomalyPhase phase) {
        return switch (phase) {
            case UNUSUAL -> List.of("misc.can_anyone_hear_me");
            case DISTURBED -> List.of(
                    "phases.disturbed.dont_turn_around",
                    "misc.im_still_here",
                    "misc.can_anyone_hear_me");
            case CORRUPTED -> List.of(
                    "phases.corrupted.its_not_over",
                    "misc.dont_trust_the_server",
                    "misc.thats_not_there_alone");
            case BROKEN -> List.of(
                    "phases.broken.stop",
                    "phases.broken.i_can_see_you",
                    "phases.broken.you_shouldnt_be_here",
                    "misc.im_still_here",
                    "misc.dont_trust_the_server",
                    "misc.thats_not_there_alone",
                    "misc.can_anyone_hear_me");
            case NORMAL -> List.of();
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
            ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
            if (distributor == null || !distributor.isPackLoaded(player)) {
                stopPlayer(session, playerId);
                continue;
            }
            if (!session.lineTasks.containsKey(playerId)) {
                schedule(session, player, randomDelay(true));
            }
        }

        for (UUID playerId : new ArrayList<>(session.lineTasks.keySet())) {
            if (!connected.contains(playerId)) stopPlayer(session, playerId);
        }
    }

    private void schedule(Session session, Player player, long delay) {
        if (sessions.get(session.arena) != session || player == null || !player.isOnline()) return;
        UUID playerId = player.getUniqueId();
        if (session.lineTasks.containsKey(playerId)) return;

        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            session.lineTasks.remove(playerId);
            ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
            if (sessions.get(session.arena) != session || !player.isOnline()
                    || !isParticipant(session, playerId) || distributor == null
                    || !distributor.isPackLoaded(player)) return;

            String line = chooseLine(session, playerId);
            plugin.getVoiceLineService().play(player, line);
            schedule(session, player, randomDelay(false));
        }, delay);
        session.lineTasks.put(playerId, task);
    }

    private static String chooseLine(Session session, UUID playerId) {
        if (session.lines.size() == 1) return session.lines.getFirst();
        String previous = session.lastLines.get(playerId);
        String selected = session.lines.get(ThreadLocalRandom.current().nextInt(session.lines.size()));
        if (selected.equals(previous)) {
            int current = session.lines.indexOf(selected);
            selected = session.lines.get((current + 1) % session.lines.size());
        }
        session.lastLines.put(playerId, selected);
        return selected;
    }

    private long randomDelay(boolean initial) {
        long minimum = boundedDelay(plugin.getVoiceLineService().getTimingTicks(
                initial ? "initial-delay-min-ticks" : "repeat-delay-min-ticks",
                initial ? 900L : 1800L));
        long maximum = boundedDelay(plugin.getVoiceLineService().getTimingTicks(
                initial ? "initial-delay-max-ticks" : "repeat-delay-max-ticks",
                initial ? 1800L : 3000L));
        if (maximum < minimum) maximum = minimum;
        return ThreadLocalRandom.current().nextLong(minimum, maximum + 1L);
    }

    private static long boundedDelay(long ticks) {
        return Math.max(20L, Math.min(72000L, ticks));
    }

    private static boolean isParticipant(Session session, UUID playerId) {
        return session.participants.stream().anyMatch(player -> player != null
                && player.isOnline() && player.getUniqueId().equals(playerId));
    }

    private void stopPlayer(Session session, UUID playerId) {
        BukkitTask task = session.lineTasks.remove(playerId);
        if (task != null) task.cancel();
        session.lastLines.remove(playerId);
    }

    public void stop(String arena) {
        Session session = sessions.remove(arena);
        if (session != null) stopSession(session);
    }

    private void stopSession(Session session) {
        if (session.syncTask != null) session.syncTask.cancel();
        for (UUID playerId : new ArrayList<>(session.lineTasks.keySet())) {
            stopPlayer(session, playerId);
        }
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(sessions.keySet())) stop(arena);
    }

    private static final class Session {
        private final String arena;
        private final List<Player> participants;
        private final List<String> lines;
        private final Map<UUID, BukkitTask> lineTasks = new HashMap<>();
        private final Map<UUID, String> lastLines = new HashMap<>();
        private BukkitTask syncTask;

        private Session(String arena, List<Player> participants, List<String> lines) {
            this.arena = arena;
            this.participants = participants;
            this.lines = lines;
        }
    }
}
