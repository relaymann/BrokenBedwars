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
    private static final String MODEL_ID = "null";
    private final BrokenBedWarsPlugin plugin;
    private final MatchAtmosphere atmosphere;
    private final Map<String, BukkitTask> matchTasks = new HashMap<>();
    private final Map<String, List<Apparition>> apparitions = new HashMap<>();

    public NullStalker(BrokenBedWarsPlugin plugin, MatchAtmosphere atmosphere) {
        this.plugin = plugin;
        this.atmosphere = atmosphere;
    }

    public boolean spawnManual(Player target) {
        if (target == null || !target.isOnline() || target.isDead()
                || target.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            return false;
        }
        String manualId = "manual-null:" + UUID.randomUUID();
        return showDistantFigure(manualId, target, AnomalyPhase.BROKEN,
                List.of(target), target::isOnline, false, false);
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      java.util.function.BooleanSupplier matchStillActive) {
        if (profile.phase() == AnomalyPhase.NORMAL) return;
        stop(arena);
        long interval = Math.max(200L, plugin.getConfig().getLong("null.stalk-interval-ticks", 600L));
        long initialDelay = ThreadLocalRandom.current().nextLong(100L, 301L);
        long cadence = Math.max(100L, interval + ThreadLocalRandom.current().nextLong(-100L, 101L));
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) {
                stop(arena);
                return;
            }
            List<Player> online = participants.stream()
                    .filter(Player::isOnline)
                    .filter(player -> !hasApparition(arena, player.getUniqueId()))
                    .toList();
            if (online.isEmpty()) return;
            Player target = online.get(ThreadLocalRandom.current().nextInt(online.size()));
            showDistantFigure(arena, target, profile.phase(), participants, matchStillActive);
        }, initialDelay, cadence);
        matchTasks.put(arena, task);
    }

    private boolean hasApparition(String arena, UUID playerId) {
        List<Apparition> active = apparitions.get(arena);
        return active != null && active.stream().anyMatch(apparition ->
                apparition.targetId.equals(playerId) && apparition.figure.isValid());
    }

    private boolean showDistantFigure(String arena, Player target, AnomalyPhase phase,
                                      List<Player> participants,
                                      java.util.function.BooleanSupplier matchStillActive) {
        return showDistantFigure(arena, target, phase, participants, matchStillActive, true, true);
    }

    private boolean showDistantFigure(String arena, Player target, AnomalyPhase phase,
                                      List<Player> participants,
                                      java.util.function.BooleanSupplier matchStillActive,
                                      boolean trackInMatch, boolean triggerFog) {
        if (!target.isOnline()) return false;

        Vector forward = target.getEyeLocation().getDirection().setY(0).normalize();
        if (forward.lengthSquared() < 0.01) forward = new Vector(0, 0, 1);
        double distance = switch (phase) {
            case NORMAL -> 0;
            case UNUSUAL -> randomDistance(34, 44);
            case DISTURBED -> randomDistance(24, 33);
            case CORRUPTED -> randomDistance(15, 23);
            case BROKEN -> randomDistance(10, 17);
        };
        if (distance <= 0) return false;

        Location location = target.getLocation().clone()
                .add(forward.clone().multiply(-distance));
        location.setY(target.getLocation().getY());
        if (!hasClearSpace(location)) {
            boolean found = false;
            for (int offset = 1; offset <= 3; offset++) {
                Location candidate = location.clone().add(0, offset, 0);
                if (hasClearSpace(candidate)) {
                    location = candidate;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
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
            stand.setCanPickupItems(false);
        });

        ModelEngineBridge bridge = plugin.getModelEngineBridge();
        boolean attached = bridge != null && (trackInMatch
                ? bridge.applyModelForMatch(arena, figure, MODEL_ID)
                : bridge.applyModel(figure, MODEL_ID));
        if (!attached) {
            figure.remove();
            return false;
        }

        long lifetime = switch (phase) {
            case UNUSUAL -> 100L;
            case DISTURBED -> 140L;
            case CORRUPTED -> 180L;
            case BROKEN -> 220L;
            case NORMAL -> 0L;
        };
        Apparition apparition = new Apparition(target.getUniqueId(), figure);
        apparitions.computeIfAbsent(arena, ignored -> new ArrayList<>()).add(apparition);
        apparition.vanishTask = Bukkit.getScheduler().runTaskLater(plugin,
                () -> removeApparition(arena, apparition), lifetime);
        apparition.gazeTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            boolean stillParticipant = participants.stream()
                    .anyMatch(participant -> participant.getUniqueId().equals(target.getUniqueId()));
            if (!matchStillActive.getAsBoolean() || !stillParticipant || !figure.isValid()
                    || !target.isOnline() || !target.getWorld().equals(figure.getWorld())) {
                removeApparition(arena, apparition);
                return;
            }
            if (isStaringAt(target, figure)) {
                apparition.gazeTicks += 2;
                int reactionTicks = Math.max(20,
                        plugin.getConfig().getInt("null.stare-reaction-ticks", 60));
                if (apparition.gazeTicks >= reactionTicks && !apparition.reacted) {
                    apparition.reacted = true;
                    Location reactionLocation = figure.getLocation().clone();
                    reactionLocation.setDirection(target.getEyeLocation().toVector()
                            .subtract(reactionLocation.toVector()));
                    figure.teleport(reactionLocation);

                    String response = switch (phase) {
                        case UNUSUAL -> plugin.getConfig().getString("null.stare-responses.unusual", "...");
                        case DISTURBED -> plugin.getConfig().getString("null.stare-responses.disturbed", "Stop looking.");
                        case CORRUPTED -> plugin.getConfig().getString("null.stare-responses.corrupted", "I can see you.");
                        case BROKEN -> plugin.getConfig().getString("null.stare-responses.broken", "You shouldn't be here.");
                        case NORMAL -> "...";
                    };
                    target.sendMessage("Null: " + response);
                    String voiceLine = switch (phase) {
                        case UNUSUAL -> "why_are_you_staring";
                        case DISTURBED -> "i_know_youre_there";
                        case CORRUPTED -> ThreadLocalRandom.current().nextBoolean()
                                ? "i_know_youre_there" : "i_told_you_to_leave";
                        case BROKEN -> switch (ThreadLocalRandom.current().nextInt(3)) {
                            case 0 -> "please_dont_leave_me_here";
                            case 1 -> "i_told_you_to_leave";
                            default -> "i_know_youre_there";
                        };
                        case NORMAL -> null;
                    };
                    if (voiceLine != null) {
                        plugin.getVoiceLineService().play(target, "null." + voiceLine);
                    }
                    target.playSound(target.getLocation(), "minecraft:entity.enderman.stare", 0.85f, 0.65f);
                    target.playSound(target.getLocation(), "minecraft:ambient.cave", 1.0f, 0.65f);
                    if (triggerFog) {
                        atmosphere.triggerFog(arena, target, phase, () -> matchStillActive.getAsBoolean()
                                && participants.stream().anyMatch(participant ->
                                participant.getUniqueId().equals(target.getUniqueId())));
                    }
                    if (apparition.vanishTask != null) apparition.vanishTask.cancel();
                    long vanishDelay = Math.max(1L,
                            plugin.getConfig().getLong("null.stare-reaction-vanish-delay-ticks", 8L));
                    apparition.vanishTask = Bukkit.getScheduler().runTaskLater(plugin,
                            () -> removeApparition(arena, apparition), vanishDelay);
                }
            } else {
                apparition.gazeTicks = 0;
            }
        }, 2L, 2L);
        return true;
    }

    private static boolean hasClearSpace(Location location) {
        return location.getBlock().isPassable()
                && location.clone().add(0, 1, 0).getBlock().isPassable();
    }

    private static boolean isStaringAt(Player player, ArmorStand figure) {
        Location eye = player.getEyeLocation();
        Location face = figure.getLocation().add(0.0, 3.0, 0.0);
        Vector toward = face.toVector().subtract(eye.toVector());
        double distanceSquared = toward.lengthSquared();
        if (distanceSquared < 1.0 || distanceSquared > 64.0 * 64.0) return false;
        Vector direction = eye.getDirection().normalize();
        double alignment = direction.dot(toward.normalize());
        return alignment >= 0.992 && player.hasLineOfSight(figure);
    }

    private void removeApparition(String arena, Apparition apparition) {
        if (apparition.removed) return;
        apparition.removed = true;
        if (apparition.vanishTask != null) apparition.vanishTask.cancel();
        if (apparition.gazeTask != null) apparition.gazeTask.cancel();
        ArmorStand figure = apparition.figure;
        if (figure.isValid()) {
            if (plugin.getModelEngineBridge() != null) {
                plugin.getModelEngineBridge().removeModel(figure, MODEL_ID);
            }
            figure.remove();
        }
        List<Apparition> active = apparitions.get(arena);
        if (active != null) {
            active.remove(apparition);
            if (active.isEmpty()) apparitions.remove(arena);
        }
    }

    private static double randomDistance(int min, int max) {
        return ThreadLocalRandom.current().nextDouble(min, max + 1.0);
    }

    public void stop(String arena) {
        BukkitTask task = matchTasks.remove(arena);
        if (task != null) task.cancel();
        List<Apparition> active = apparitions.remove(arena);
        if (active != null) {
            for (Apparition apparition : new ArrayList<>(active)) {
                apparition.removed = true;
                if (apparition.vanishTask != null) apparition.vanishTask.cancel();
                if (apparition.gazeTask != null) apparition.gazeTask.cancel();
                ArmorStand figure = apparition.figure;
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

    private static final class Apparition {
        private final UUID targetId;
        private final ArmorStand figure;
        private BukkitTask vanishTask;
        private BukkitTask gazeTask;
        private boolean removed;
        private boolean reacted;
        private int gazeTicks;

        private Apparition(UUID targetId, ArmorStand figure) {
            this.targetId = targetId;
            this.figure = figure;
        }
    }
}
