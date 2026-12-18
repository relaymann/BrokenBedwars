package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

public final class BrokenPhaseEvent {
    private final BrokenBedWarsPlugin plugin;

    public BrokenPhaseEvent(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public BukkitTask schedule(List<Player> participants, MatchProfile profile,
                               BooleanSupplier matchStillActive) {
        int minimum = Math.max(5, Math.min(300,
                plugin.getConfig().getInt("broken.event-interval-min-seconds", 25)));
        int maximum = Math.max(minimum, Math.min(600,
                plugin.getConfig().getInt("broken.event-interval-max-seconds", 40)));
        int initialDelay = ThreadLocalRandom.current().nextInt(5, 16) * 20;
        long interval = ThreadLocalRandom.current().nextLong(minimum, maximum + 1) * 20L;

        return Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) return;
            for (Player player : List.copyOf(participants)) {
                if (!player.isOnline()) continue;
                playEvent(player);
            }
        }, initialDelay, interval);
    }

    private void playEvent(Player player) {
        switch (ThreadLocalRandom.current().nextInt(5)) {
            case 0 -> shadowBehind(player);
            case 1 -> distortion(player);
            case 2 -> footsteps(player);
            case 3 -> distantWhisper(player);
            default -> staticSurge(player);
        }
    }

    private void shadowBehind(Player player) {
        Location origin = player.getLocation();
        Vector behind = origin.getDirection().setY(0).normalize().multiply(-4);
        if (behind.lengthSquared() < 0.01) behind = new Vector(0, 0, -4);
        Location effect = origin.clone().add(behind).add(0, 1, 0);
        player.spawnParticle(Particle.SMOKE, effect, 18, 0.45, 0.8, 0.45, 0.015);
        player.spawnParticle(Particle.PORTAL, effect, 10, 0.35, 0.6, 0.35, 0.05);
        player.playSound(effect, Sound.BLOCK_PORTAL_AMBIENT, SoundCategory.AMBIENT, 0.45f, 0.55f);
    }

    private void distortion(Player player) {
        Location center = player.getLocation();
        player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 30, 0, false, false, false));
        for (int i = 0; i < 28; i++) {
            double angle = (Math.PI * 2.0 * i) / 28.0;
            Location point = center.clone().add(Math.cos(angle) * 2.2, 0.15,
                    Math.sin(angle) * 2.2);
            player.spawnParticle(Particle.PORTAL, point, 2, 0.12, 0.25, 0.12, 0.02);
        }
        player.playSound(center, Sound.BLOCK_PORTAL_TRAVEL, SoundCategory.AMBIENT, 0.35f, 0.65f);
    }

    private void footsteps(Player player) {
        Vector behind = player.getLocation().getDirection().setY(0).normalize().multiply(-3);
        if (behind.lengthSquared() < 0.01) behind = new Vector(0, 0, -3);
        Location step = player.getLocation().clone().add(behind);
        step.setY(player.getLocation().getY());
        player.playSound(step, Sound.BLOCK_STONE_STEP, SoundCategory.AMBIENT, 0.9f, 0.65f);
        player.spawnParticle(Particle.SMOKE, step.add(0, 0.05, 0), 5, 0.2, 0.05, 0.2, 0.005);
    }

    private void distantWhisper(Player player) {
        player.playSound(player.getLocation(), "minecraft:ambient.cave",
                SoundCategory.AMBIENT, 0.9f, 0.55f);
        player.spawnParticle(Particle.ASH, player.getLocation().add(0, 1.2, 0),
                24, 1.4, 0.8, 1.4, 0.01);
    }

    private void staticSurge(Player player) {
        Location center = player.getLocation();
        player.spawnParticle(Particle.SMOKE, center.clone().add(0, 1, 0),
                35, 1.1, 0.8, 1.1, 0.025);
        player.spawnParticle(Particle.PORTAL, center.clone().add(0, 1, 0),
                24, 1.0, 0.7, 1.0, 0.08);
        player.playSound(center, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE,
                SoundCategory.AMBIENT, 0.45f, 0.7f);
    }
}
