package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class NullStalker {
    private static final String MODEL_ID = "brokenbedwars:null";
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, BukkitTask> matchTasks = new HashMap<>();
    private final Map<String, List<ArmorStand>> apparitions = new HashMap<>();

    public NullStalker(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      java.util.function.BooleanSupplier matchStillActive) {
        if (profile.phase() == AnomalyPhase.NORMAL || participants.isEmpty()) return;
        stop(arena);
        long interval = Math.max(200L, plugin.getConfig().getLong("null.stalk-interval-ticks", 600L));
        long initialDelay = ThreadLocalRandom.current().nextLong(100L, 301L);
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) {
                stop(arena);
                return;
            }
            List<Player> online = participants.stream().filter(Player::isOnline).toList();
            if (online.isEmpty()) return;
            Player target = online.get(ThreadLocalRandom.current().nextInt(online.size()));
            showDistantFigure(arena, target, profile.phase());
        }, initialDelay, interval + ThreadLocalRandom.current().nextLong(-100L, 101L));
        matchTasks.put(arena, task);
    }

    private void showDistantFigure(String arena, Player target, AnomalyPhase phase) {
        if (!target.isOnline()) return;
        Location eye = target.getEyeLocation();
        Vector forward = eye.getDirection().setY(0).normalize();
        if (forward.lengthSquared() < 0.01) forward = new Vector(0, 0, 1);
        double distance = switch (phase) {
            case NORMAL -> 0;
            case UNUSUAL -> randomDistance(34, 44);
            case DISTURBED -> randomDistance(24, 33);
            case CORRUPTED -> randomDistance(15, 23);
            case BROKEN -> randomDistance(10, 17);
        };
        if (distance <= 0) return;
        Vector behind = forward.clone().multiply(-distance);
        Location location = target.getLocation().clone().add(behind);
        location.setY(target.getLocation().getY() - 1.0);
        location.setDirection(target.getLocation().toVector().subtract(location.toVector()));

        ArmorStand figure = location.getWorld().spawn(location, ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setMarker(true);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setPersistent(false);
            stand.setCollidable(false);
            stand.setBasePlate(false);
            stand.setArms(false);
        });
        boolean attached = plugin.getModelEngineBridge() != null
                && plugin.getModelEngineBridge().applyModel(figure, MODEL_ID);
        if (!attached) {
            figure.remove();
            return;
        }
        apparitions.computeIfAbsent(arena, ignored -> new ArrayList<>()).add(figure);
        long lifetime = phase == AnomalyPhase.UNUSUAL ? 80L : phase == AnomalyPhase.DISTURBED ? 100L : 120L;
        BukkitTask vanish = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!figure.isValid()) return;
            if (plugin.getModelEngineBridge() != null) {
                plugin.getModelEngineBridge().removeModel(figure, MODEL_ID);
            }
            figure.remove();
            List<ArmorStand> active = apparitions.get(arena);
            if (active != null) active.remove(figure);
        }, lifetime);
    }

    private static double randomDistance(int min, int max) {
        return ThreadLocalRandom.current().nextDouble(min, max + 1.0);
    }

    public void stop(String arena) {
        BukkitTask task = matchTasks.remove(arena);
        if (task != null) task.cancel();
        List<ArmorStand> active = apparitions.remove(arena);
        if (active != null) {
            for (ArmorStand figure : active) {
                if (figure.isValid()) {
                    if (plugin.getModelEngineBridge() != null) {
                        plugin.getModelEngineBridge().removeModel(figure, MODEL_ID);
                    }
                    figure.remove();
                }
            }
        }
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(matchTasks.keySet())) stop(arena);
        for (String arena : new ArrayList<>(apparitions.keySet())) stop(arena);
    }
}
