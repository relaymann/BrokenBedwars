package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

public final class MatchAtmosphere implements Listener {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, BukkitTask> torchTasks = new HashMap<>();
    private final Map<String, BukkitTask> lightingFailureTasks = new HashMap<>();
    private final Map<UUID, Map<Location, org.bukkit.block.data.BlockData>> failedLightingBlocks = new HashMap<>();
    private final Map<UUID, BukkitTask> lightingRestoreTasks = new HashMap<>();
    private final Map<UUID, String> lightingFailureArenas = new HashMap<>();
    private final Map<String, BukkitTask> ambientFogTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> personalFogTasks = new HashMap<>();
    private final Map<UUID, String> personalFogArenas = new HashMap<>();
    private final Map<String, BukkitTask> corruptionTasks = new HashMap<>();
    private final Map<String, BukkitTask> restoreTasks = new HashMap<>();
    private final Map<String, Map<UUID, Map<Location, org.bukkit.block.data.BlockData>>> corruptedBlocks = new HashMap<>();
    private record PlayerTimeSnapshot(long time, boolean relative) {}
    private final Map<UUID, PlayerTimeSnapshot> originalPlayerTimes = new HashMap<>();
    private final Map<UUID, String> playerTimeArenas = new HashMap<>();
    private final Map<UUID, BukkitTask> playerTimeRestoreTasks = new HashMap<>();
    private final Map<String, Map<Location, org.bukkit.block.data.BlockData>> extinguishedTorches = new HashMap<>();

    public MatchAtmosphere(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      BooleanSupplier matchStillActive) {
        stop(arena);
        if (profile.phase() == AnomalyPhase.NORMAL) return;
        long corruptionInterval = Math.max(100L, plugin.getConfig().getLong("visual-corruption.interval-ticks", 500L));
        BukkitTask corruptionTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) {
                stop(arena);
                return;
            }
            if (ThreadLocalRandom.current().nextDouble() < corruptionChance(profile.phase())) triggerSkyBlackout(arena, participants);
            if (ThreadLocalRandom.current().nextDouble() < corruptionChance(profile.phase()) * 1.4) {
                triggerBlockCorruption(arena, participants, profile.phase());
            }
        }, corruptionInterval, corruptionInterval);
        corruptionTasks.put(arena, corruptionTask);
        long interval = Math.max(40L, plugin.getConfig().getLong("lighting.extinguish-check-interval-ticks", 100L));
        BukkitTask torchTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) {
                stop(arena);
                return;
            }
            for (Player player : participants) {
                if (player.isOnline()) tryExtinguishNearbyTorch(arena, player, profile.phase());
            }
        }, 80L, interval);
        torchTasks.put(arena, torchTask);

        long lightingInterval = Math.max(100L,
                plugin.getConfig().getLong("lighting.failure-check-interval-ticks", 300L));
        BukkitTask lightingTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) {
                stop(arena);
                return;
            }
            for (Player player : participants) {
                if (player.isOnline()
                        && ThreadLocalRandom.current().nextDouble() < lightingFailureChance(profile.phase())) {
                    triggerLightingFailure(arena, player);
                }
            }
        }, lightingInterval, lightingInterval);
        lightingFailureTasks.put(arena, lightingTask);

        if (profile.phase() == AnomalyPhase.CORRUPTED || profile.phase() == AnomalyPhase.BROKEN) {
            int density = profile.phase() == AnomalyPhase.BROKEN ? 3 : 1;
            long fogInterval = Math.max(8L, plugin.getConfig().getLong("fog.ambient-interval-ticks", 16L));
            BukkitTask fogTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                if (!matchStillActive.getAsBoolean()) {
                    stop(arena);
                    return;
                }
                for (Player player : participants) {
                    if (player.isOnline()) spawnMist(player, density, 15.0);
                }
            }, 20L, fogInterval);
            ambientFogTasks.put(arena, fogTask);
        }
    }

    private double corruptionChance(AnomalyPhase phase) {
        return switch (phase) {
            case NORMAL -> 0.0;
            case UNUSUAL -> 0.12;
            case DISTURBED -> 0.22;
            case CORRUPTED -> 0.38;
            case BROKEN -> 0.55;
        };
    }

    private void triggerSkyBlackout(String arena, List<Player> participants) {
        List<Player> affected = participants.stream().filter(Player::isOnline)
                .filter(player -> !originalPlayerTimes.containsKey(player.getUniqueId())).toList();
        if (affected.isEmpty()) return;
        for (Player player : affected) {
            UUID playerId = player.getUniqueId();
            originalPlayerTimes.put(playerId,
                    new PlayerTimeSnapshot(player.getPlayerTime(), player.isPlayerTimeRelative()));
            playerTimeArenas.put(playerId, arena);
            player.setPlayerTime(18000L, false);
        }
        for (Player player : affected) {
            UUID playerId = player.getUniqueId();
            long delay = ThreadLocalRandom.current().nextLong(60L, 161L);
            BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                playerTimeRestoreTasks.remove(playerId);
                if (!arena.equals(playerTimeArenas.get(playerId))) return;
                PlayerTimeSnapshot original = originalPlayerTimes.remove(playerId);
                playerTimeArenas.remove(playerId);
                if (original != null && player.isOnline()) {
                    player.setPlayerTime(original.time(), original.relative());
                }
            }, delay);
            playerTimeRestoreTasks.put(playerId, task);
        }
    }

    private void triggerBlockCorruption(String arena, List<Player> participants, AnomalyPhase phase) {
        for (Player player : participants) {
            if (!player.isOnline()) continue;
            Map<Location, org.bukkit.block.data.BlockData> originals =
                    corruptedBlocks.computeIfAbsent(arena, ignored -> new HashMap<>())
                            .computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
            if (!originals.isEmpty()) continue;
            Location center = player.getLocation();
            int changed = 0;
            for (int attempt = 0; attempt < 24 && changed < (phase == AnomalyPhase.BROKEN ? 8 : 4); attempt++) {
                int x = center.getBlockX() + ThreadLocalRandom.current().nextInt(-7, 8);
                int y = center.getBlockY() + ThreadLocalRandom.current().nextInt(-3, 4);
                int z = center.getBlockZ() + ThreadLocalRandom.current().nextInt(-7, 8);
                if (y < center.getWorld().getMinHeight() || y >= center.getWorld().getMaxHeight()) continue;
                Location location = new Location(center.getWorld(), x, y, z);
                if (!center.getWorld().isChunkLoaded(x >> 4, z >> 4)) continue;
                Block block = center.getWorld().getBlockAt(x, y, z);
                if (block.getType().isAir() || block.getType().getHardness() < 0) continue;
                originals.put(location, block.getBlockData().clone());
                Material visual = ThreadLocalRandom.current().nextBoolean()
                        ? Material.BLACK_CONCRETE : Material.PURPLE_CONCRETE;
                player.sendBlockChange(location, Bukkit.createBlockData(visual));
                changed++;
            }
        }
        BukkitTask previous = restoreTasks.remove(arena);
        if (previous != null) previous.cancel();
        restoreTasks.put(arena, Bukkit.getScheduler().runTaskLater(plugin,
                () -> restoreCorruptedBlocks(arena), 100L));
    }

    private void restoreCorruptedBlocks(String arena) {
        restoreTasks.remove(arena);
        Map<UUID, Map<Location, org.bukkit.block.data.BlockData>> byPlayer = corruptedBlocks.remove(arena);
        if (byPlayer == null) return;
        for (Map.Entry<UUID, Map<Location, org.bukkit.block.data.BlockData>> entry : byPlayer.entrySet()) {
            Player viewer = Bukkit.getPlayer(entry.getKey());
            if (viewer == null || !viewer.isOnline()) continue;
            for (Map.Entry<Location, org.bukkit.block.data.BlockData> block : entry.getValue().entrySet()) {
                Location location = block.getKey();
                if (!location.getWorld().equals(viewer.getWorld())) continue;
                if (!location.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) continue;
                viewer.sendBlockChange(location, location.getBlock().getBlockData());
            }
        }
    }

    private double lightingFailureChance(AnomalyPhase phase) {
        String key = switch (phase) {
            case NORMAL -> null;
            case UNUSUAL -> "unusual";
            case DISTURBED -> "disturbed";
            case CORRUPTED -> "corrupted";
            case BROKEN -> "broken";
        };
        if (key == null) return 0.0;
        double chance = plugin.getConfig().getDouble("lighting.failure-chance." + key,
                switch (phase) {
                    case UNUSUAL -> 0.03;
                    case DISTURBED -> 0.06;
                    case CORRUPTED -> 0.10;
                    case BROKEN -> 0.16;
                    case NORMAL -> 0.0;
                });
        if (!Double.isFinite(chance)) return 0.0;
        return Math.max(0.0, Math.min(1.0, chance));
    }

    private void triggerLightingFailure(String arena, Player player) {
        UUID playerId = player.getUniqueId();
        if (failedLightingBlocks.containsKey(playerId)) return;

        Location center = player.getLocation();
        var world = center.getWorld();
        Map<Location, org.bukkit.block.data.BlockData> affected = new HashMap<>();
        for (int x = -6; x <= 6; x++) {
            int blockX = center.getBlockX() + x;
            for (int z = -6; z <= 6; z++) {
                int blockZ = center.getBlockZ() + z;
                if (!world.isChunkLoaded(blockX >> 4, blockZ >> 4)) continue;
                for (int y = Math.max(world.getMinHeight(), center.getBlockY() - 3);
                     y <= Math.min(world.getMaxHeight() - 1, center.getBlockY() + 4); y++) {
                    Block block = world.getBlockAt(blockX, y, blockZ);
                    if (!isLightingFixture(block.getType()) || affected.size() >= 18) continue;
                    affected.put(block.getLocation(), block.getBlockData().clone());
                }
            }
        }
        if (affected.isEmpty()) return;

        failedLightingBlocks.put(playerId, affected);
        lightingFailureArenas.put(playerId, arena);
        for (Location location : affected.keySet()) {
            player.sendBlockChange(location, Material.AIR.createBlockData());
        }
        player.playSound(player.getLocation(), "minecraft:block.redstone_torch.burnout", 0.55f, 0.7f);

        long minimum = Math.max(2L, plugin.getConfig().getLong("lighting.failure-duration-min-ticks", 8L));
        long maximum = Math.max(minimum, plugin.getConfig().getLong("lighting.failure-duration-max-ticks", 18L));
        long duration = maximum == minimum ? minimum
                : ThreadLocalRandom.current().nextLong(minimum, maximum + 1L);
        lightingRestoreTasks.put(playerId, Bukkit.getScheduler().runTaskLater(
                plugin, () -> restoreLightingFailure(playerId), duration));
    }

    private static boolean isLightingFixture(Material material) {
        return material == Material.TORCH || material == Material.WALL_TORCH
                || material == Material.SOUL_TORCH || material == Material.SOUL_WALL_TORCH
                || material == Material.LANTERN || material == Material.SOUL_LANTERN
                || material == Material.GLOWSTONE || material == Material.SEA_LANTERN
                || material == Material.SHROOMLIGHT || material == Material.REDSTONE_LAMP
                || material == Material.END_ROD || material == Material.JACK_O_LANTERN;
    }

    private void restoreLightingFailure(UUID playerId) {
        BukkitTask task = lightingRestoreTasks.remove(playerId);
        if (task != null) task.cancel();
        Map<Location, org.bukkit.block.data.BlockData> affected = failedLightingBlocks.remove(playerId);
        lightingFailureArenas.remove(playerId);
        if (affected == null || affected.isEmpty()) return;

        Player viewer = Bukkit.getPlayer(playerId);
        if (viewer == null || !viewer.isOnline()) return;
        for (Location location : affected.keySet()) {
            if (!viewer.getWorld().equals(location.getWorld())) continue;
            if (!location.getWorld().isChunkLoaded(
                    location.getBlockX() >> 4, location.getBlockZ() >> 4)) continue;
            viewer.sendBlockChange(location, location.getBlock().getBlockData());
        }
    }

    @EventHandler
    public void onLightingViewerQuit(PlayerQuitEvent event) {
        restoreLightingFailure(event.getPlayer().getUniqueId());
    }

    private void tryExtinguishNearbyTorch(String arena, Player player, AnomalyPhase phase) {
        double chance = switch (phase) {
            case NORMAL -> 0.0;
            case UNUSUAL -> plugin.getConfig().getDouble("lighting.extinguish-chance.unusual", 0.025);
            case DISTURBED -> plugin.getConfig().getDouble("lighting.extinguish-chance.disturbed", 0.05);
            case CORRUPTED -> plugin.getConfig().getDouble("lighting.extinguish-chance.corrupted", 0.085);
            case BROKEN -> plugin.getConfig().getDouble("lighting.extinguish-chance.broken", 0.12);
        };
        if (!Double.isFinite(chance)) chance = 0.0;
        chance = Math.max(0.0, Math.min(1.0, chance));
        if (chance <= 0.0 || ThreadLocalRandom.current().nextDouble() >= chance) return;

        Location origin = player.getLocation();
        var world = origin.getWorld();
        Block selected = null;
        int torchCount = 0;
        int centerX = origin.getBlockX();
        int centerY = origin.getBlockY();
        int centerZ = origin.getBlockZ();
        int minY = Math.max(world.getMinHeight(), centerY - 4);
        int maxY = Math.min(world.getMaxHeight() - 1, centerY + 6);
        for (int x = -10; x <= 10; x++) {
            int blockX = centerX + x;
            for (int z = -10; z <= 10; z++) {
                int blockZ = centerZ + z;
                if (!world.isChunkLoaded(blockX >> 4, blockZ >> 4)) continue;
                for (int y = minY; y <= maxY; y++) {
                    Block candidate = world.getBlockAt(blockX, y, blockZ);
                    if (!isTorch(candidate.getType())) continue;
                    torchCount++;
                    if (ThreadLocalRandom.current().nextInt(torchCount) == 0) selected = candidate;
                }
            }
        }
        if (selected == null) return;

        Block block = selected;
        Location effect = block.getLocation().add(0.5, 0.5, 0.5);
        extinguishedTorches.computeIfAbsent(arena, ignored -> new HashMap<>())
                .putIfAbsent(block.getLocation(), block.getBlockData().clone());
        block.setType(Material.AIR, false);
        player.playSound(effect, Sound.BLOCK_FIRE_EXTINGUISH, 0.55f, 0.75f);
        player.spawnParticle(Particle.SMOKE, effect, 7, 0.12, 0.18, 0.12, 0.005);
    }

    private static boolean isTorch(Material material) {
        return material == Material.TORCH
                || material == Material.WALL_TORCH
                || material == Material.SOUL_TORCH
                || material == Material.SOUL_WALL_TORCH;
    }

    public void triggerFog(String arena, Player target, AnomalyPhase phase,
                           BooleanSupplier targetStillInMatch) {
        if (!target.isOnline() || personalFogTasks.containsKey(target.getUniqueId())) return;
        int density = switch (phase) {
            case NORMAL, UNUSUAL, DISTURBED -> 0;
            case CORRUPTED -> 1;
            case BROKEN -> 2;
        };
        if (density == 0) return;
        long interval = Math.max(3L, plugin.getConfig().getLong("fog.personal-interval-ticks", 5L));
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!target.isOnline() || !targetStillInMatch.getAsBoolean()) {
                stopPersonalFog(target.getUniqueId());
                return;
            }
            spawnMist(target, density, phase == AnomalyPhase.BROKEN ? 11.0 : 8.0);
        }, 1L, interval);
        personalFogTasks.put(target.getUniqueId(), task);
        personalFogArenas.put(target.getUniqueId(), arena);
    }

    private static void spawnMist(Player viewer, int density, double radius) {
        Location center = viewer.getLocation();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < density; i++) {
            double angle = random.nextDouble(0, Math.PI * 2);
            double distance = Math.sqrt(random.nextDouble()) * radius;
            double height = random.nextDouble(-1.5, 4.0);
            Location mist = center.clone().add(
                    Math.cos(angle) * distance, height, Math.sin(angle) * distance);
            viewer.spawnParticle(Particle.CLOUD, mist, 1, 0.12, 0.08, 0.12, 0.001);
        }
    }

    private void stopPersonalFog(UUID playerId) {
        BukkitTask task = personalFogTasks.remove(playerId);
        if (task != null) task.cancel();
        personalFogArenas.remove(playerId);
    }


    private void restoreExtinguishedTorches(String arena) {
        Map<Location, org.bukkit.block.data.BlockData> torches = extinguishedTorches.remove(arena);
        if (torches == null) return;
        for (Map.Entry<Location, org.bukkit.block.data.BlockData> entry : torches.entrySet()) {
            Location location = entry.getKey();
            var world = location.getWorld();
            if (world == null || !world.isChunkLoaded(
                    location.getBlockX() >> 4, location.getBlockZ() >> 4)) continue;
            Block block = world.getBlockAt(location);
            // Never overwrite a block another plugin or player placed after the torch went out.
            if (!block.getType().isAir()) continue;
            try {
                block.setBlockData(entry.getValue(), true);
            } catch (IllegalArgumentException ignored) {
                // The original torch may no longer have a valid supporting block.
            }
        }
    }

    public void stop(String arena) {
        restoreExtinguishedTorches(arena);
        for (UUID playerId : new ArrayList<>(playerTimeArenas.keySet())) {
            if (!arena.equals(playerTimeArenas.get(playerId))) continue;
            BukkitTask restoreTask = playerTimeRestoreTasks.remove(playerId);
            if (restoreTask != null) restoreTask.cancel();
            PlayerTimeSnapshot original = originalPlayerTimes.remove(playerId);
            playerTimeArenas.remove(playerId);
            Player player = Bukkit.getPlayer(playerId);
            if (original != null && player != null && player.isOnline()) {
                player.setPlayerTime(original.time(), original.relative());
            }
        }
        BukkitTask lighting = lightingFailureTasks.remove(arena);
        if (lighting != null) lighting.cancel();
        for (UUID playerId : new ArrayList<>(lightingFailureArenas.keySet())) {
            if (arena.equals(lightingFailureArenas.get(playerId))) restoreLightingFailure(playerId);
        }
        BukkitTask corruption = corruptionTasks.remove(arena);
        if (corruption != null) corruption.cancel();
        BukkitTask restore = restoreTasks.remove(arena);
        if (restore != null) restore.cancel();
        restoreCorruptedBlocks(arena);
        BukkitTask torch = torchTasks.remove(arena);
        if (torch != null) torch.cancel();
        BukkitTask ambient = ambientFogTasks.remove(arena);
        if (ambient != null) ambient.cancel();
        for (UUID playerId : new ArrayList<>(personalFogArenas.keySet())) {
            if (arena.equals(personalFogArenas.get(playerId))) stopPersonalFog(playerId);
        }
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(lightingFailureTasks.keySet())) stop(arena);
        for (String arena : new ArrayList<>(torchTasks.keySet())) stop(arena);
        for (UUID playerId : new ArrayList<>(failedLightingBlocks.keySet())) restoreLightingFailure(playerId);
        for (String arena : new ArrayList<>(ambientFogTasks.keySet())) stop(arena);
        for (UUID playerId : new ArrayList<>(personalFogTasks.keySet())) stopPersonalFog(playerId);
        for (Map.Entry<UUID, PlayerTimeSnapshot> entry : new ArrayList<>(originalPlayerTimes.entrySet())) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && player.isOnline()) {
                PlayerTimeSnapshot original = entry.getValue();
                player.setPlayerTime(original.time(), original.relative());
            }
        }
        for (BukkitTask task : playerTimeRestoreTasks.values()) task.cancel();
        playerTimeRestoreTasks.clear();
        originalPlayerTimes.clear();
        playerTimeArenas.clear();
        for (String arena : new ArrayList<>(extinguishedTorches.keySet())) restoreExtinguishedTorches(arena);
    }
}
