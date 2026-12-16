package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

public final class MatchAtmosphere {
    private final BrokenBedWarsPlugin plugin;
    private final java.util.Map<String, BukkitTask> torchTasks = new java.util.HashMap<>();
    private final java.util.Map<String, BukkitTask> fogTasks = new java.util.HashMap<>();

    public MatchAtmosphere(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      BooleanSupplier matchStillActive) {
        stop(arena);
        if (profile.phase() == AnomalyPhase.NORMAL || participants.isEmpty()) return;
        long interval = Math.max(40L, plugin.getConfig().getLong("lighting.extinguish-check-interval-ticks", 100L));
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) {
                stop(arena);
                return;
            }
            for (Player player : participants) {
                if (player.isOnline()) tryExtinguishNearbyTorch(player, profile.phase());
            }
        }, 80L, interval);
        torchTasks.put(arena, task);
    }

    private void tryExtinguishNearbyTorch(Player player, AnomalyPhase phase) {
        double chance = switch (phase) {
            case NORMAL -> 0.0;
            case UNUSUAL -> plugin.getConfig().getDouble("lighting.extinguish-chance.unusual", 0.025);
            case DISTURBED -> plugin.getConfig().getDouble("lighting.extinguish-chance.disturbed", 0.05);
            case CORRUPTED -> plugin.getConfig().getDouble("lighting.extinguish-chance.corrupted", 0.085);
            case BROKEN -> plugin.getConfig().getDouble("lighting.extinguish-chance.broken", 0.12);
        };
        if (chance <= 0 || ThreadLocalRandom.current().nextDouble() >= chance) return;

        Location origin = player.getLocation();
        List<Block> candidates = new ArrayList<>();
        for (int x = -10; x <= 10; x++) {
            for (int y = -4; y <= 6; y++) {
                for (int z = -10; z <= 10; z++) {
                    Block block = origin.getWorld().getBlockAt(
                            origin.getBlockX() + x, origin.getBlockY() + y, origin.getBlockZ() + z);
                    if (isTorch(block.getType())) candidates.add(block);
                }
            }
        }
        if (candidates.isEmpty()) return;

        Block block = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        Location effect = block.getLocation().add(0.5, 0.5, 0.5);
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

    public void triggerFog(String arena, List<Player> participants, AnomalyPhase phase) {
        if (fogTasks.containsKey(arena)) return;
        int density = switch (phase) {
            case NORMAL -> 0;
            case UNUSUAL -> 5;
            case DISTURBED -> 8;
            case CORRUPTED -> 12;
            case BROKEN -> 17;
        };
        if (density == 0) return;
        long interval = Math.max(2L, plugin.getConfig().getLong("fog.particle-interval-ticks", 4L));
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            List<Player> online = participants.stream().filter(Player::isOnline).toList();
            if (online.isEmpty()) return;
            ThreadLocalRandom random = ThreadLocalRandom.current();
            for (Player viewer : online) {
                Location center = viewer.getLocation();
                int count = density + random.nextInt(0, Math.max(1, density / 3));
                for (int i = 0; i < count; i++) {
                    double angle = random.nextDouble(0, Math.PI * 2);
                    double radius = Math.sqrt(random.nextDouble()) * 22.0;
                    double height = random.nextDouble(-2.0, 7.0);
                    Location mist = center.clone().add(
                            Math.cos(angle) * radius, height, Math.sin(angle) * radius);
                    viewer.spawnParticle(Particle.WHITE_ASH, mist, 1, 0.18, 0.12, 0.18, 0.002);
                }
            }
        }, 1L, interval);
        fogTasks.put(arena, task);
    }

    public void stop(String arena) {
        BukkitTask torch = torchTasks.remove(arena);
        if (torch != null) torch.cancel();
        BukkitTask fog = fogTasks.remove(arena);
        if (fog != null) fog.cancel();
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(torchTasks.keySet())) stop(arena);
        for (String arena : new ArrayList<>(fogTasks.keySet())) stop(arena);
    }
}
