package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

public final class CircuitEncounter implements Listener {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, Encounter> encounters = new HashMap<>();
    private final Map<String, BukkitTask> spawnTasks = new HashMap<>();
    private final Map<UUID, Encounter> byEntity = new HashMap<>();

    public CircuitEncounter(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      BooleanSupplier matchActive) {
        stop(arena);
        if (profile.phase() == AnomalyPhase.NORMAL
                || !plugin.getConfig().getBoolean("circuit.enabled", true)) return;
        long initial = Math.max(100L, plugin.getConfig().getLong("circuit.initial-delay-ticks", 600L));
        schedule(arena, profile, participants, matchActive, initial);
    }

    private void schedule(String arena, MatchProfile profile, List<Player> participants,
                          BooleanSupplier matchActive, long delay) {
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            spawnTasks.remove(arena);
            Encounter existing = encounters.get(arena);
            if (existing != null && existing.stand != null && existing.stand.isValid()) {
                schedule(arena, profile, participants, matchActive, 400L);
                return;
            }
            if (!matchActive.getAsBoolean()) { stop(arena); return; }
            List<Player> online = participants.stream().filter(p -> p != null && p.isOnline()).toList();
            if (!online.isEmpty() && ThreadLocalRandom.current().nextDouble() < chance(profile.phase())) {
                spawn(arena, online, matchActive);
            }
            long interval = Math.max(400L, plugin.getConfig().getLong("circuit.interval-ticks", 1800L));
            schedule(arena, profile, participants, matchActive, interval);
        }, delay);
        BukkitTask previous = spawnTasks.put(arena, task);
        if (previous != null) previous.cancel();
    }

    private void spawn(String arena, List<Player> players, BooleanSupplier matchActive) {
        Player viewer = players.get(ThreadLocalRandom.current().nextInt(players.size()));
        Vector direction = viewer.getLocation().getDirection().setY(0);
        if (direction.lengthSquared() < 0.01) direction = new Vector(0, 0, 1);
        direction.normalize().multiply(-1);
        Location base = viewer.getLocation().clone().add(direction.multiply(10));
        base.setY(viewer.getLocation().getY());
        if (!base.getWorld().isChunkLoaded(base.getBlockX() >> 4, base.getBlockZ() >> 4)) return;
        for (int dy = 2; dy >= -2; dy--) {
            Location at = base.clone().add(0, dy, 0);
            if (at.getBlock().isPassable() && at.clone().add(0, 1, 0).getBlock().isPassable()
                    && at.clone().add(0, 2, 0).getBlock().isPassable()
                    && at.clone().add(0, -1, 0).getBlock().isSolid()) {
                at.setDirection(viewer.getLocation().toVector().subtract(at.toVector()));
                ArmorStand stand = at.getWorld().spawn(at, ArmorStand.class, entity -> {
                    entity.setInvisible(true);
                    entity.setMarker(false);
                    entity.setGravity(false);
                    entity.setInvulnerable(false);
                    entity.setSilent(true);
                    entity.setPersistent(false);
                    entity.setCollidable(false);
                    entity.setBasePlate(false);
                    entity.setCustomName("BrokenBedWars:Circuit");
                    entity.setCustomNameVisible(false);
                });
                ModelEngineBridge bridge = plugin.getModelEngineBridge();
                if (bridge == null || !bridge.applyModel(stand, "circuit")) {
                    stand.remove();
                    return;
                }
                Encounter encounter = new Encounter(arena, stand, bridge, matchActive, null);
                encounters.put(arena, encounter);
                byEntity.put(stand.getUniqueId(), encounter);
                encounter.expiryTask = Bukkit.getScheduler().runTaskLater(plugin, () -> remove(encounter), 300L);
                return;
            }
        }
    }

    @EventHandler
    public void onCircuitHit(EntityDamageByEntityEvent event) {
        Encounter encounter = byEntity.get(event.getEntity().getUniqueId());
        if (encounter == null || encounter.attacker != null) return;
        if (!(event.getDamager() instanceof Player player) || !player.isOnline()) return;
        event.setCancelled(true);
        encounter.attacker = player;
        if (encounter.expiryTask != null) encounter.expiryTask.cancel();
        encounter.chargeTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            ArmorStand circuit = encounter.stand;
            Player target = encounter.attacker;
            if (!circuit.isValid() || !target.isOnline() || !encounter.matchActive.getAsBoolean()
                    || !target.getWorld().equals(circuit.getWorld())) {
                remove(encounter);
                return;
            }
            Location from = circuit.getLocation();
            Location to = target.getLocation();
            Vector delta = to.toVector().subtract(from.toVector());
            double distance = delta.length();
            if (distance <= 1.65) {
                target.damage(2048.0, circuit);
                remove(encounter);
                return;
            }
            delta.setY(Math.max(-0.12, Math.min(0.12, delta.getY() * 0.08)));
            if (delta.lengthSquared() > 0.0001) {
                Location next = from.clone().add(delta.normalize().multiply(0.48));
                next.setDirection(to.toVector().subtract(next.toVector()));
                circuit.teleport(next);
            }
        }, 1L, 1L);
    }

    private void remove(Encounter encounter) {
        if (encounter == null || encounter.removed) return;
        encounter.removed = true;
        if (encounter.expiryTask != null) encounter.expiryTask.cancel();
        if (encounter.chargeTask != null) encounter.chargeTask.cancel();
        if (encounter.stand != null) {
            byEntity.remove(encounter.stand.getUniqueId());
            if (encounter.stand.isValid()) {
                if (encounter.bridge != null) encounter.bridge.removeModel(encounter.stand, "circuit");
                encounter.stand.remove();
            }
        }
        encounters.remove(encounter.arena, encounter);
    }

    public void stop(String arena) {
        BukkitTask task = spawnTasks.remove(arena);
        if (task != null) task.cancel();
        Encounter encounter = encounters.get(arena);
        if (encounter != null) remove(encounter);
    }

    public void stopAll() {
        for (String arena : List.copyOf(spawnTasks.keySet())) stop(arena);
        for (Encounter encounter : List.copyOf(encounters.values())) remove(encounter);
    }

    private static double chance(AnomalyPhase phase) {
        return switch (phase) {
            case NORMAL -> 0.0;
            case UNUSUAL -> 0.10;
            case DISTURBED -> 0.18;
            case CORRUPTED -> 0.28;
            case BROKEN -> 0.40;
        };
    }

    private static final class Encounter {
        private final String arena;
        private final ArmorStand stand;
        private final ModelEngineBridge bridge;
        private final BooleanSupplier matchActive;
        private Player attacker;
        private BukkitTask expiryTask;
        private BukkitTask chargeTask;
        private boolean removed;

        private Encounter(String arena, ArmorStand stand, ModelEngineBridge bridge,
                          BooleanSupplier matchActive, BukkitTask ignored) {
            this.arena = arena;
            this.stand = stand;
            this.bridge = bridge;
            this.matchActive = matchActive;
        }
    }
}
