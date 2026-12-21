package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class EndingPresentation {
    private static final String BROKEN_END_MODEL = "the_broken_end";
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, PendingEnding> pending = new ConcurrentHashMap<>();
    private final List<BukkitTask> activeTasks = new ArrayList<>();
    private final Set<ArmorStand> activeCarriers = new HashSet<>();

    public EndingPresentation(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void queue(Object game, MatchProfile profile) {
        List<UUID> participants = new ArrayList<>();
        try {
            org.bukkit.plugin.Plugin bedWars = Bukkit.getPluginManager().getPlugin("BedWars");
            if (bedWars != null) {
                Class<?> gameApi = Class.forName(
                        "org.screamingsandals.bedwars.api.game.Game", true, bedWars.getClass().getClassLoader());
                Object connected = gameApi.getMethod("getConnectedPlayers").invoke(game);
                if (connected instanceof Iterable<?> players) {
                    for (Object value : players) {
                        if (value instanceof Player player) participants.add(player.getUniqueId());
                    }
                }
            }
        } catch (ReflectiveOperationException exception) {
            plugin.getLogger().warning("Could not snapshot players for the Ending scene.");
        }
        queue(profile, participants);
    }

    public void queue(MatchProfile profile, List<UUID> participants) {
        PendingEnding ending = new PendingEnding(profile.matchId(), profile, List.copyOf(participants));
        pending.put(profile.matchId(), ending);
        while (pending.size() > 64) {
            String oldest = pending.keySet().stream().findFirst().orElse(null);
            if (oldest == null) break;
            pending.remove(oldest);
        }
        startScene(ending);
    }

    private void startScene(PendingEnding ending) {
        for (UUID id : ending.participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) continue;
            runSceneFor(player);
        }
    }

    private void runSceneFor(Player player) {
        Location origin = player.getLocation().clone();
        Vector direction = origin.getDirection().setY(0).normalize();
        if (direction.lengthSquared() < 0.01) direction = new Vector(0, 0, 1);
        Location apparition = origin.clone().add(direction.multiply(18));
        apparition.setY(origin.getY() - 1.0);
        apparition.setDirection(origin.toVector().subtract(apparition.toVector()));

        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 180, 0, false, false, false));
        player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 180, 0, false, false, false));
        player.playSound(player.getLocation(), Sound.AMBIENT_CAVE, 0.7f, 0.55f);

        scheduleTracked(35L, () -> {
            if (!player.isOnline() || !player.getWorld().equals(apparition.getWorld())) return;
            ArmorStand carrier = apparition.getWorld().spawn(apparition, ArmorStand.class, stand -> {
                stand.setInvisible(true);
                stand.setMarker(true);
                stand.setGravity(false);
                stand.setInvulnerable(true);
                stand.setSilent(true);
                stand.setPersistent(false);
                stand.setCollidable(false);
                stand.setBasePlate(false);
                stand.setArms(false);
                stand.setCustomNameVisible(false);
            });
            activeCarriers.add(carrier);
            attachBrokenEndModel(carrier, 0);
            ArmorStand finalCarrier = carrier;
            scheduleTracked(45L, () -> {
                if (!player.isOnline() || !finalCarrier.isValid()) return;
                Location target = player.getEyeLocation();
                Vector look = target.toVector().subtract(finalCarrier.getLocation().toVector());
                Location facing = finalCarrier.getLocation();
                facing.setDirection(look);
                finalCarrier.teleport(facing);
                player.playSound(player.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.65f, 0.65f);
            });

            scheduleTracked(85L, () -> {
                if (finalCarrier.isValid()) {
                    if (plugin.getModelEngineBridge() != null) {
                        plugin.getModelEngineBridge().removeModel(finalCarrier, BROKEN_END_MODEL);
                    }
                    finalCarrier.remove();
                }
                activeCarriers.remove(finalCarrier);
                if (player.isOnline()) {
                    player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.45f, 0.45f);
                    player.playSound(player.getLocation(), Sound.AMBIENT_CAVE, 0.0f, 1.0f);
                }
            });

            scheduleTracked(105L, () -> {
                if (!player.isOnline()) return;
                player.removePotionEffect(PotionEffectType.BLINDNESS);
                player.removePotionEffect(PotionEffectType.DARKNESS);
                player.sendTitle("You win!", "", 5, 45, 10);
            });
        });
    }

    private void attachBrokenEndModel(ArmorStand carrier, int attempt) {
        if (carrier == null || !carrier.isValid()) return;
        ModelEngineBridge bridge = plugin.getModelEngineBridge();
        if (bridge != null && bridge.applyModel(carrier, BROKEN_END_MODEL)) return;
        if (attempt >= 10) {
            plugin.getLogger().severe("The Broken End could not be displayed: ModelEngine did not attach "
                    + "the bundled '" + BROKEN_END_MODEL + "' model after 10 attempts.");
            return;
        }
        scheduleTracked(10L, () -> attachBrokenEndModel(carrier, attempt + 1));
    }

    private void scheduleTracked(long delay, Runnable action) {
        BukkitTask[] reference = new BukkitTask[1];
        reference[0] = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try {
                action.run();
            } finally {
                synchronized (activeTasks) {
                    activeTasks.remove(reference[0]);
                }
            }
        }, delay);
        synchronized (activeTasks) {
            activeTasks.add(reference[0]);
        }
    }

    public PendingEnding getPending(String arenaName) {
        return pending.get(arenaName);
    }

    public PendingEnding removePending(String arenaName) {
        return pending.remove(arenaName);
    }

    public void stop() {
        synchronized (activeTasks) {
            for (BukkitTask task : activeTasks) task.cancel();
            activeTasks.clear();
        }
        for (ArmorStand carrier : new ArrayList<>(activeCarriers)) {
            if (plugin.getModelEngineBridge() != null) {
                plugin.getModelEngineBridge().removeModel(carrier, BROKEN_END_MODEL);
            }
            if (carrier.isValid()) carrier.remove();
        }
        activeCarriers.clear();
        pending.clear();
    }

    public record PendingEnding(String matchId, MatchProfile profile, List<UUID> participants) { }
}