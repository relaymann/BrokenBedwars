package com.relaymann.brokenbedwars;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.npc.NPC;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class FalsePlayerApparition {
    private static final AtomicInteger NEXT_ENTITY_ID = new AtomicInteger(-1_500_000_000);

    private final BrokenBedWarsPlugin plugin;
    private final Map<String, BukkitTask> matchTasks = new java.util.HashMap<>();
    private final Map<String, Apparition> activeApparitions = new java.util.HashMap<>();

    public FalsePlayerApparition(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      BooleanSupplier matchStillActive) {
        stop(arena);
        if (!plugin.getConfig().getBoolean("false-players.enabled", true)
                || profile.phase() == AnomalyPhase.NORMAL) {
            return;
        }

        long minimum = Math.max(1L,
                plugin.getConfig().getLong("false-players.initial-delay-min-ticks", 160L));
        long maximum = Math.max(minimum,
                plugin.getConfig().getLong("false-players.initial-delay-max-ticks", 300L));
        scheduleNext(arena, profile, participants, matchStillActive,
                randomTicks(minimum, maximum));
    }

    private void scheduleNext(String arena, MatchProfile profile, List<Player> participants,
                              BooleanSupplier matchStillActive, long delay) {
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            matchTasks.remove(arena);
            if (!matchStillActive.getAsBoolean()) {
                stop(arena);
                return;
            }

            if (!activeApparitions.containsKey(arena)
                    && ThreadLocalRandom.current().nextDouble() < spawnChance(profile.phase())) {
                spawnForRandomParticipant(arena, profile, participants, matchStillActive);
            }

            long minimum = Math.max(1L,
                    plugin.getConfig().getLong("false-players.interval-min-ticks", 900L));
            long maximum = Math.max(minimum,
                    plugin.getConfig().getLong("false-players.interval-max-ticks", 1500L));
            scheduleNext(arena, profile, participants, matchStillActive,
                    randomTicks(minimum, maximum));
        }, Math.max(1L, delay));
        matchTasks.put(arena, task);
    }

    private void spawnForRandomParticipant(String arena, MatchProfile profile, List<Player> participants,
                                           BooleanSupplier matchStillActive) {
        List<Player> viewers = participants.stream()
                .filter(player -> player != null && player.isOnline())
                .toList();
        if (viewers.isEmpty()) return;

        Player viewer = viewers.get(ThreadLocalRandom.current().nextInt(viewers.size()));
        Player skinSource = chooseSkinSource(viewers);
        if (skinSource == null) return;

        Location location = findSpawnLocation(viewer, profile.phase());
        if (location == null) return;

        List<TextureProperty> textures = skinSource.getPlayerProfile().getProperties().stream()
                .filter(property -> "textures".equals(property.getName()))
                .map(property -> new TextureProperty(
                        property.getName(), property.getValue(), property.getSignature()))
                .toList();

        String fakeName = skinSource.getName();
        UserProfile fakeProfile = new UserProfile(UUID.randomUUID(), fakeName, new ArrayList<>(textures));
        NPC npc = new NPC(fakeProfile, NEXT_ENTITY_ID.getAndIncrement(),
                GameMode.SURVIVAL, Component.text(fakeName), null, null, null);
        npc.setLocation(SpigotConversionUtil.fromBukkitLocation(location));

        Object channel = PacketEvents.getAPI().getPlayerManager().getChannel(viewer);
        if (channel == null) return;

        try {
            npc.spawn(channel);
        } catch (RuntimeException exception) {
            plugin.getLogger().fine("Could not send a false-player apparition to " + viewer.getName()
                    + ": " + exception.getMessage());
            return;
        }

        Apparition apparition = new Apparition(viewer, location, npc, channel);
        activeApparitions.put(arena, apparition);

        long tabRemovalDelay = Math.max(1L,
                plugin.getConfig().getLong("false-players.tab-list-removal-ticks", 20L));
        apparition.tabRemovalTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            removeFromTabList(apparition);
            apparition.tabRemovalTask = null;
        }, tabRemovalDelay);

        long lifetime = Math.max(20L,
                plugin.getConfig().getLong("false-players.lifetime-ticks", 240L));
        apparition.monitorTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            boolean stillParticipant = participants.stream()
                    .filter(player -> player != null)
                    .anyMatch(player -> player.getUniqueId().equals(viewer.getUniqueId()));
            if (apparition.removed || !matchStillActive.getAsBoolean()
                    || !stillParticipant || !viewer.isOnline()
                    || !viewer.getWorld().equals(location.getWorld())) {
                remove(arena, apparition);
                return;
            }

            double vanishDistance = Math.max(1.0,
                    plugin.getConfig().getDouble("false-players.vanish-distance", 7.0));
            if (viewer.getLocation().distanceSquared(location) <= vanishDistance * vanishDistance) {
                remove(arena, apparition);
            }
        }, 2L, 2L);
        apparition.lifetimeTask = Bukkit.getScheduler().runTaskLater(plugin,
                () -> remove(arena, apparition), lifetime);
    }

    private Player chooseSkinSource(List<Player> participants) {
        List<Player> withTextures = new ArrayList<>();
        for (Player player : participants) {
            if (player.getPlayerProfile().getProperties().stream()
                    .anyMatch(property -> "textures".equals(property.getName()))) {
                withTextures.add(player);
            }
        }
        List<Player> candidates = withTextures.isEmpty() ? participants : withTextures;
        return candidates.isEmpty() ? null
                : candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }

    private Location findSpawnLocation(Player viewer, AnomalyPhase phase) {
        Location origin = viewer.getLocation();
        Vector forward = viewer.getEyeLocation().getDirection().setY(0);
        if (forward.lengthSquared() < 0.001) {
            forward = new Vector(0, 0, 1);
        } else {
            forward.normalize();
        }

        double angle = Math.toRadians(ThreadLocalRandom.current().nextDouble(-24.0, 24.0));
        Vector direction = forward.clone().rotateAroundY(angle).normalize();
        double distance = switch (phase) {
            case UNUSUAL -> randomDistance(26.0, 35.0);
            case DISTURBED -> randomDistance(21.0, 30.0);
            case CORRUPTED -> randomDistance(15.0, 24.0);
            case BROKEN -> randomDistance(11.0, 19.0);
            case NORMAL -> 0.0;
        };
        if (distance <= 0.0) return null;

        Location base = origin.clone().add(direction.multiply(distance));
        base.setY(origin.getY());
        if (!base.getWorld().isChunkLoaded(base.getBlockX() >> 4, base.getBlockZ() >> 4)) {
            return null;
        }

        for (int offset = 2; offset >= -2; offset--) {
            Location candidate = base.clone().add(0, offset, 0);
            Block feet = candidate.getBlock();
            Block head = candidate.clone().add(0, 1, 0).getBlock();
            Block floor = candidate.clone().add(0, -1, 0).getBlock();
            if (feet.isPassable() && head.isPassable() && !feet.isLiquid() && floor.isSolid()) {
                candidate.setDirection(origin.toVector().subtract(candidate.toVector()));
                return candidate;
            }
        }
        return null;
    }

    private static double spawnChance(AnomalyPhase phase) {
        return switch (phase) {
            case NORMAL -> 0.0;
            case UNUSUAL -> 0.42;
            case DISTURBED -> 0.58;
            case CORRUPTED -> 0.72;
            case BROKEN -> 0.86;
        };
    }

    private static double randomDistance(double minimum, double maximum) {
        return ThreadLocalRandom.current().nextDouble(minimum, maximum);
    }

    private static long randomTicks(long minimum, long maximum) {
        return minimum == maximum ? minimum
                : ThreadLocalRandom.current().nextLong(minimum, maximum + 1L);
    }

    private void removeFromTabList(Apparition apparition) {
        if (apparition.tabRemoved) return;
        try {
            PacketEvents.getAPI().getProtocolManager().sendPacket(
                    apparition.channel,
                    new WrapperPlayServerPlayerInfoRemove(apparition.npc.getProfile().getUUID()));
            apparition.tabRemoved = true;
        } catch (RuntimeException exception) {
            plugin.getLogger().fine("Could not remove a false player from the tab list: "
                    + exception.getMessage());
        }
    }

    private void remove(String arena, Apparition apparition) {
        if (apparition.removed) return;
        apparition.removed = true;
        if (apparition.monitorTask != null) apparition.monitorTask.cancel();
        if (apparition.lifetimeTask != null) apparition.lifetimeTask.cancel();
        if (apparition.tabRemovalTask != null) apparition.tabRemovalTask.cancel();

        try {
            if (apparition.viewer.isOnline()) {
                apparition.npc.despawn(apparition.channel);
                if (!apparition.tabRemoved) {
                    PacketEvents.getAPI().getProtocolManager().sendPacket(
                            apparition.channel,
                            new WrapperPlayServerPlayerInfoRemove(apparition.npc.getProfile().getUUID()));
                    apparition.tabRemoved = true;
                }
            }
        } catch (RuntimeException exception) {
            plugin.getLogger().fine("Could not clean up a false-player apparition: "
                    + exception.getMessage());
        }

        activeApparitions.remove(arena, apparition);
    }

    public void stop(String arena) {
        BukkitTask task = matchTasks.remove(arena);
        if (task != null) task.cancel();
        Apparition apparition = activeApparitions.get(arena);
        if (apparition != null) remove(arena, apparition);
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(matchTasks.keySet())) {
            stop(arena);
        }
        for (String arena : new ArrayList<>(activeApparitions.keySet())) {
            stop(arena);
        }
    }

    private static final class Apparition {
        private final Player viewer;
        private final Location location;
        private final NPC npc;
        private final Object channel;
        private BukkitTask tabRemovalTask;
        private BukkitTask monitorTask;
        private BukkitTask lifetimeTask;
        private boolean tabRemoved;
        private boolean removed;

        private Apparition(Player viewer, Location location, NPC npc, Object channel) {
            this.viewer = viewer;
            this.location = location;
            this.npc = npc;
            this.channel = channel;
        }
    }
}
