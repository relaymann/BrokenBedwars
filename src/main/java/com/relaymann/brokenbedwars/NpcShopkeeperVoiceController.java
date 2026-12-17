package com.relaymann.brokenbedwars;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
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

public final class NpcShopkeeperVoiceController {
    private static final double TRIGGER_DISTANCE_SQUARED = 9.0;
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, Session> sessions = new HashMap<>();

    public NpcShopkeeperVoiceController(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      List<Entity> shopkeepers) {
        stop(arena);
        List<String> lines = linesFor(profile.phase());
        if (lines.isEmpty()) return;

        Session session = new Session(arena, participants, shopkeepers, lines);
        sessions.put(arena, session);
        session.task = plugin.getServer().getScheduler().runTaskTimer(
                plugin, () -> tick(session), 5L, 10L);
        tick(session);
    }

    private static List<String> linesFor(AnomalyPhase phase) {
        return switch (phase) {
            case UNUSUAL -> List.of("npc.hello");
            case DISTURBED -> List.of("npc.are_you_there");
            case CORRUPTED -> List.of("npc.can_you_hear_me", "npc.help");
            case BROKEN -> List.of("npc.why_are_you_still_playing");
            case NORMAL -> List.of();
        };
    }

    private void tick(Session session) {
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
            if (distributor == null || !distributor.isPackLoaded(player)) continue;

            Entity nearby = findNearbyShopkeeper(player, session.shopkeepers);
            if (nearby != null) {
                if (session.insideRange.add(playerId)) tryPlay(session, player, nearby);
            } else {
                session.insideRange.remove(playerId);
            }
        }

        for (UUID playerId : new ArrayList<>(session.insideRange)) {
            if (!connected.contains(playerId)) session.insideRange.remove(playerId);
        }
        session.nextAllowedAt.keySet().removeIf(playerId -> !connected.contains(playerId));
        session.lastLine.keySet().retainAll(connected);
    }

    private Entity findNearbyShopkeeper(Player player, List<Entity> shopkeepers) {
        Location playerLocation = player.getLocation();
        for (Entity shopkeeper : new ArrayList<>(shopkeepers)) {
            if (shopkeeper == null || !shopkeeper.isValid() || shopkeeper.isDead()
                    || shopkeeper.getWorld() != player.getWorld()) continue;
            if (shopkeeper.getLocation().distanceSquared(playerLocation)
                    <= TRIGGER_DISTANCE_SQUARED) return shopkeeper;
        }
        return null;
    }

    private void tryPlay(Session session, Player player, Entity shopkeeper) {
        UUID playerId = player.getUniqueId();
        long now = System.currentTimeMillis();
        if (now < session.nextAllowedAt.getOrDefault(playerId, 0L)) return;

        List<String> candidates = new ArrayList<>(session.lines);
        String previous = session.lastLine.get(playerId);
        if (candidates.size() > 1 && previous != null) candidates.remove(previous);
        int start = ThreadLocalRandom.current().nextInt(candidates.size());
        for (int offset = 0; offset < candidates.size(); offset++) {
            String line = candidates.get((start + offset) % candidates.size());
            if (!plugin.getVoiceLineService().playAt(player, shopkeeper.getLocation(), line)) continue;

            long minTicks = boundedCooldown(plugin.getVoiceLineService().getTimingTicks(
                    "npc-approach-min-ticks", 600L));
            long maxTicks = boundedCooldown(plugin.getVoiceLineService().getTimingTicks(
                    "npc-approach-max-ticks", 900L));
            if (maxTicks < minTicks) maxTicks = minTicks;
            long cooldownTicks = ThreadLocalRandom.current().nextLong(minTicks, maxTicks + 1L);
            session.nextAllowedAt.put(playerId, now + cooldownTicks * 50L);
            session.lastLine.put(playerId, line);
            return;
        }
    }

    private static long boundedCooldown(long ticks) {
        return Math.max(20L, Math.min(72000L, ticks));
    }

    public void stop(String arena) {
        Session session = sessions.remove(arena);
        if (session != null) stopSession(session);
    }

    private void stopSession(Session session) {
        if (session.task != null) session.task.cancel();
        session.insideRange.clear();
        session.nextAllowedAt.clear();
        session.lastLine.clear();
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(sessions.keySet())) stop(arena);
    }

    private static final class Session {
        private final String arena;
        private final List<Player> participants;
        private final List<Entity> shopkeepers;
        private final List<String> lines;
        private final Set<UUID> insideRange = new HashSet<>();
        private final Map<UUID, Long> nextAllowedAt = new HashMap<>();
        private final Map<UUID, String> lastLine = new HashMap<>();
        private BukkitTask task;

        private Session(String arena, List<Player> participants, List<Entity> shopkeepers,
                        List<String> lines) {
            this.arena = arena;
            this.participants = participants;
            this.shopkeepers = shopkeepers;
            this.lines = lines;
        }
    }
}
