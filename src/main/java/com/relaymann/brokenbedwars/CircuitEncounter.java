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
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.FluidCollisionMode;
import org.bukkit.util.RayTraceResult;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

public final class CircuitEncounter implements Listener {
    private static final int SPAWN_POSITION_ATTEMPTS = 24;
    private static final long TICKS_PER_SECOND = 20L;

    private final BrokenBedWarsPlugin plugin;
    private final Map<String, Encounter> encounters = new HashMap<>();
    private final Map<String, BukkitTask> spawnTasks = new HashMap<>();
    private final Set<String> firstSpawnCompleted = new HashSet<>();
    private final Set<String> warnedNoSafeSpawn = new HashSet<>();
    private final Map<UUID, Encounter> byHostId = new HashMap<>();
    private final Map<UUID, Encounter> byHitboxId = new HashMap<>();

    public CircuitEncounter(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        // Do not intercept or cancel inbound attack packets. The disguise uses a backing
        // server entity with the same ID; Minecraft's normal entity lookup must process the
        // attack so Bukkit can fire EntityDamageByEntityEvent for that real hitbox.
    }

    public boolean spawnManual(Player viewer) {
        if (viewer == null || !viewer.isOnline() || viewer.isDead()
                || viewer.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            return false;
        }
        String manualId = "manual-circuit:" + UUID.randomUUID();
        Location manualLocation = findManualSpawnLocation(viewer);
        if (manualLocation == null) {
            plugin.getLogger().warning("Manual Circuit spawn failed for " + viewer.getName()
                    + ": no clear position was found within 4 blocks.");
            return false;
        }
        return spawn(manualId, List.of(viewer), viewer::isOnline, manualLocation);
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      BooleanSupplier matchActive) {
        stop(arena);
        migrateDefaultConfigValues();
        if ((profile.phase() != AnomalyPhase.DISTURBED
                && profile.phase() != AnomalyPhase.CORRUPTED
                && profile.phase() != AnomalyPhase.BROKEN)
                || !plugin.getConfig().getBoolean("circuit.enabled", true)) return;

        long initial = Math.max(40L,
                plugin.getConfig().getLong("circuit.initial-delay-ticks", 100L));
        schedule(arena, profile, participants, matchActive, initial);
    }

    private void schedule(String arena, MatchProfile profile, List<Player> participants,
                          BooleanSupplier matchActive, long delay) {
        schedule(arena, profile, participants, matchActive, delay, false);
    }

    private void schedule(String arena, MatchProfile profile, List<Player> participants,
                          BooleanSupplier matchActive, long delay, boolean attemptWindowOpen) {
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            spawnTasks.remove(arena);
            if (!matchActive.getAsBoolean()) {
                stop(arena);
                return;
            }

            Encounter existing = encounters.get(arena);
            if (existing != null && !existing.removed) {
                // Poll only to notice when the current disguise/encounter ends.
                schedule(arena, profile, participants, matchActive, activeCheckDelay(), false);
                return;
            }

            // A completed encounter must be followed by its configured interval. Previously,
            // the active-check poll fell straight through into another spawn as soon as the
            // encounter was removed, effectively ignoring interval-ticks and jitter.
            if (firstSpawnCompleted.contains(arena) && !attemptWindowOpen) {
                schedule(arena, profile, participants, matchActive, nextSpawnDelay(), true);
                return;
            }

            List<Player> online = participants.stream()
                    .filter(player -> player != null && player.isOnline() && !player.isDead()
                            && player.getGameMode() != org.bukkit.GameMode.SPECTATOR)
                    .toList();

            boolean firstAttempt = !firstSpawnCompleted.contains(arena);
            boolean shouldAttempt = firstAttempt
                    || ThreadLocalRandom.current().nextDouble() < spawnChance(profile.phase());
            boolean spawned = !online.isEmpty() && shouldAttempt
                    && spawn(arena, online, matchActive);
            if (spawned) firstSpawnCompleted.add(arena);

            long retryDelay = Math.max(20L,
                    plugin.getConfig().getLong("circuit.failed-spawn-retry-ticks", 40L));
            long nextDelay;
            boolean nextAttemptWindowOpen;
            if (spawned) {
                // Check for the next spawn only while this encounter is active.
                nextDelay = activeCheckDelay();
                nextAttemptWindowOpen = false;
            } else if (online.isEmpty() || shouldAttempt) {
                // Keep the attempt window open after an actual spawn failure.
                nextDelay = retryDelay;
                nextAttemptWindowOpen = attemptWindowOpen;
            } else {
                nextDelay = nextSpawnDelay();
                nextAttemptWindowOpen = true;
            }
            schedule(arena, profile, participants, matchActive, nextDelay, nextAttemptWindowOpen);
        }, Math.max(1L, delay));

        BukkitTask previous = spawnTasks.put(arena, task);
        if (previous != null) previous.cancel();
    }


    private void migrateDefaultConfigValues() {
        boolean changed = false;
        changed |= migrateLong("circuit.initial-delay-ticks", 40L, 200L, 100L);
        changed |= migrateLong("circuit.failed-spawn-retry-ticks", 40L, 100L);
        changed |= migrateLong("circuit.interval-ticks", 200L, 900L, 600L);
        changed |= migrateLong("circuit.interval-jitter-ticks", 40L, 200L, 100L);
        changed |= migrateLong("circuit.disguise-lifetime-ticks", 300L, 700L, 800L);
        if (changed) plugin.saveConfig();
    }

    private boolean migrateLong(String path, long newDefault, long... previousDefaults) {
        if (!plugin.getConfig().contains(path)) return false;
        long current = plugin.getConfig().getLong(path);
        for (long previousDefault : previousDefaults) {
            if (current == previousDefault) {
                plugin.getConfig().set(path, newDefault);
                return true;
            }
        }
        return false;
    }

    private boolean migrateDouble(String path, double newDefault, double... previousDefaults) {
        if (!plugin.getConfig().contains(path)) return false;
        double current = plugin.getConfig().getDouble(path);
        for (double previousDefault : previousDefaults) {
            if (Math.abs(current - previousDefault) <= 0.000001) {
                plugin.getConfig().set(path, newDefault);
                return true;
            }
        }
        return false;
    }

    private long activeCheckDelay() {
        return Math.max(5L, plugin.getConfig().getLong("circuit.active-check-interval-ticks", 20L));
    }

    private long nextSpawnDelay() {
        long interval = Math.max(20L,
                plugin.getConfig().getLong("circuit.interval-ticks", 200L));
        long jitter = Math.max(0L,
                plugin.getConfig().getLong("circuit.interval-jitter-ticks", 40L));
        if (jitter == 0L) return interval;
        long minimum = Math.max(20L, interval - jitter);
        long maximum = Math.max(minimum, interval + jitter);
        return ThreadLocalRandom.current().nextLong(minimum, maximum + 1L);
    }

    private boolean spawn(String arena, List<Player> participants, BooleanSupplier matchActive) {
        return spawn(arena, participants, matchActive, null);
    }

    private boolean spawn(String arena, List<Player> participants, BooleanSupplier matchActive,
                          Location preferredLocation) {
        List<Player> viewers = new ArrayList<>(participants);
        java.util.Collections.shuffle(viewers);
        for (Player viewer : viewers) {
            if (!viewer.isOnline() || viewer.isDead()
                    || viewer.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            Location disguiseLocation = preferredLocation == null
                    ? findSpawnLocation(viewer) : preferredLocation.clone();
            if (disguiseLocation == null || disguiseLocation.getWorld() == null
                    || !disguiseLocation.getWorld().equals(viewer.getWorld())
                    || !disguiseLocation.getWorld().isChunkLoaded(
                    disguiseLocation.getBlockX() >> 4, disguiseLocation.getBlockZ() >> 4)) continue;

            Object channel;
            try {
                if (PacketEvents.getAPI() == null || PacketEvents.getAPI().getPlayerManager() == null) {
                    plugin.getLogger().warning("Circuit cannot spawn because PacketEvents is not initialized.");
                    continue;
                }
                channel = PacketEvents.getAPI().getPlayerManager().getChannel(viewer);
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("Circuit could not access the PacketEvents channel for "
                        + viewer.getName() + ": " + exception.getMessage());
                continue;
            }
            if (channel == null) {
                plugin.getLogger().warning("Circuit could not access the PacketEvents channel for "
                        + viewer.getName() + "; the player connection is not ready.");
                continue;
            }

            NPC npc = null;
            Zombie hitbox = null;
            boolean spawnSent = false;
            try {
                // Keep a real server entity registered under the same entity ID as the
                // client-side player disguise. Bukkit can therefore receive a normal
                // EntityDamageByEntityEvent even if packet-based hit detection misses it.
                hitbox = disguiseLocation.getWorld().spawn(disguiseLocation, Zombie.class, zombie -> {
                    zombie.setInvisible(true);
                    zombie.setSilent(true);
                    zombie.setInvulnerable(false);
                    zombie.setPersistent(false);
                    zombie.setRemoveWhenFarAway(false);
                    zombie.setCanPickupItems(false);
                    zombie.setCollidable(false);
                    zombie.setAI(false);
                    zombie.setAware(false);
                    zombie.setGravity(false);
                    zombie.setCustomNameVisible(false);
                });
                viewer.hideEntity(plugin, hitbox);

                Player skinSource = chooseSkinSource(participants, viewer);
                List<TextureProperty> textures = skinSource.getPlayerProfile().getProperties().stream()
                        .filter(property -> "textures".equals(property.getName()))
                        .map(property -> new TextureProperty(
                                property.getName(), property.getValue(), property.getSignature()))
                        .toList();

                String copiedName = skinSource.getName();
                UserProfile profile = new UserProfile(UUID.randomUUID(), copiedName, new ArrayList<>(textures));
                npc = new NPC(profile, hitbox.getEntityId(),
                        GameMode.SURVIVAL, Component.text(copiedName), null, null, null);
                npc.setLocation(SpigotConversionUtil.fromBukkitLocation(disguiseLocation));
                copyEquipment(skinSource, npc);

                // Mark before writing packets so a partial send is also cleaned up on failure.
                spawnSent = true;
                npc.spawn(channel);
                npc.updateEquipment();
            } catch (RuntimeException exception) {
                if (spawnSent && npc != null) {
                    try {
                        npc.despawn(channel);
                        PacketEvents.getAPI().getProtocolManager().sendPacket(
                                channel, new WrapperPlayServerPlayerInfoRemove(npc.getProfile().getUUID()));
                    } catch (RuntimeException cleanupException) {
                        plugin.getLogger().fine("Could not clean up a partial Circuit disguise: "
                                + cleanupException.getMessage());
                    }
                }
                removeHiddenHitbox(viewer, hitbox);
                plugin.getLogger().warning("Circuit could not create its player disguise for "
                        + viewer.getName() + ": " + exception.getMessage());
                continue;
            }
            if (npc == null || hitbox == null) {
                removeHiddenHitbox(viewer, hitbox);
                continue;
            }

            Encounter encounter = new Encounter(arena, viewer, disguiseLocation, npc, hitbox, matchActive);
            encounter.channels.put(viewer.getUniqueId(), channel);
            encounters.put(arena, encounter);
            byHitboxId.put(hitbox.getUniqueId(), encounter);
            warnedNoSafeSpawn.remove(arena);

            long tabDelay = Math.max(1L,
                    plugin.getConfig().getLong("circuit.tab-list-removal-ticks", 20L));
            encounter.tabTask = Bukkit.getScheduler().runTaskLater(plugin,
                    () -> removeDisguiseFromTab(encounter), tabDelay);

            long lifetime = Math.max(100L,
                    plugin.getConfig().getLong("circuit.disguise-lifetime-ticks", 800L));
            encounter.monitorTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                if (encounter.removed || encounter.revealed || !matchActive.getAsBoolean()
                        || !viewer.isOnline() || viewer.isDead()
                        || !viewer.getWorld().equals(disguiseLocation.getWorld())
                        || participants.stream().noneMatch(player ->
                        player != null && player.getUniqueId().equals(viewer.getUniqueId()))) {
                    remove(encounter);
                    return;
                }
                encounter.disguiseTicks += 5L;

                // A sustained, unobstructed crosshair lock reveals Circuit just like an attack.
                if (isLookingAtDisguise(viewer, encounter.hitbox)) {
                    encounter.lookTicks += 5L;
                    long lookDuration = Math.max(1L,
                            plugin.getConfig().getLong("circuit.look-trigger-duration-ticks", 100L));
                    if (encounter.lookTicks > lookDuration) {
                        reveal(encounter, viewer.getUniqueId());
                        return;
                    }
                } else {
                    encounter.lookTicks = 0L;
                }

                if (encounter.disguiseTicks >= lifetime) remove(encounter);
            }, 5L, 5L);
            return true;
        }
        return false;
    }

    private Player chooseSkinSource(List<Player> participants, Player viewer) {
        List<Player> candidates = participants.stream()
                .filter(player -> player != null && player.isOnline()
                        && !player.getUniqueId().equals(viewer.getUniqueId()))
                .toList();
        if (candidates.isEmpty()) candidates = List.of(viewer);

        List<Player> withSkin = candidates.stream()
                .filter(player -> player.getPlayerProfile().getProperties().stream()
                        .anyMatch(property -> "textures".equals(property.getName())))
                .toList();
        List<Player> pool = withSkin.isEmpty() ? candidates : withSkin;
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    private void copyEquipment(Player source, NPC npc) {
        var inventory = source.getInventory();
        setEquipment(npc, EquipmentSlot.HELMET, inventory.getHelmet());
        setEquipment(npc, EquipmentSlot.CHESTPLATE, inventory.getChestplate());
        setEquipment(npc, EquipmentSlot.LEGGINGS, inventory.getLeggings());
        setEquipment(npc, EquipmentSlot.BOOTS, inventory.getBoots());
        setEquipment(npc, EquipmentSlot.MAIN_HAND, inventory.getItemInMainHand());
        setEquipment(npc, EquipmentSlot.OFF_HAND, inventory.getItemInOffHand());
    }

    private void setEquipment(NPC npc, EquipmentSlot slot, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return;
        var packetItem = SpigotConversionUtil.fromBukkitItemStack(item.clone());
        switch (slot) {
            case HELMET -> npc.setHelmet(packetItem);
            case CHESTPLATE -> npc.setChestplate(packetItem);
            case LEGGINGS -> npc.setLeggings(packetItem);
            case BOOTS -> npc.setBoots(packetItem);
            case MAIN_HAND -> npc.setMainHand(packetItem);
            case OFF_HAND -> npc.setOffHand(packetItem);
        }
    }

    private Location findManualSpawnLocation(Player viewer) {
        Location origin = viewer.getLocation();
        var world = origin.getWorld();
        if (world == null) return null;

        Vector forward = origin.getDirection().setY(0.0);
        if (forward.lengthSquared() < 0.001) forward = new Vector(0.0, 0.0, 1.0);
        else forward.normalize();

        // Manual testing should work even on small, flat BedWars islands. Search
        // around the player rather than requiring a distant ring and a solid floor.
        for (double distance : new double[]{2.5, 2.0, 1.5, 3.0, 1.0}) {
            for (int attempt = 0; attempt < 24; attempt++) {
                double angle = Math.toRadians(attempt * 15.0);
                Vector direction = forward.clone().rotateAroundY(angle).normalize();
                Location base = origin.clone().add(direction.multiply(distance));
                base.setY(origin.getY());
                if (!world.getWorldBorder().isInside(base)
                        || !world.isChunkLoaded(base.getBlockX() >> 4, base.getBlockZ() >> 4)) continue;

                for (int offset : new int[]{0, 1, -1, 2, -2}) {
                    Location candidate = base.clone().add(0, offset, 0);
                    if (candidate.getBlockY() <= world.getMinHeight()
                            || candidate.getBlockY() + 2 >= world.getMaxHeight()) continue;
                    Block feet = candidate.getBlock();
                    Block body = candidate.clone().add(0, 1, 0).getBlock();
                    Block head = candidate.clone().add(0, 2, 0).getBlock();
                    if (feet.isPassable() && body.isPassable() && head.isPassable()
                            && !feet.isLiquid() && !body.isLiquid() && !head.isLiquid()) {
                        candidate.setDirection(origin.toVector().subtract(candidate.toVector()));
                        return candidate;
                    }
                }
            }
        }

        // Last resort: use the air column immediately above the player if it is clear.
        Location above = origin.clone().add(0, 2, 0);
        if (above.getBlockY() + 2 < world.getMaxHeight()
                && above.getBlock().isPassable()
                && above.clone().add(0, 1, 0).getBlock().isPassable()
                && above.clone().add(0, 2, 0).getBlock().isPassable()) {
            above.setDirection(origin.toVector().subtract(above.toVector()));
            return above;
        }
        return null;
    }

    private Location findSpawnLocation(Player viewer) {
        Location origin = viewer.getLocation();
        var world = origin.getWorld();
        if (world == null) return null;

        Vector forward = viewer.getEyeLocation().getDirection().setY(0.0);
        if (forward.lengthSquared() < 0.001) {
            forward = new Vector(0.0, 0.0, 1.0);
        } else {
            forward.normalize();
        }

        // Search several progressively closer rings so Circuit can spawn on compact BedWars islands.
        double[] distances = {10.0, 8.0, 6.0, 4.5, 3.25};
        double startAngle = ThreadLocalRandom.current().nextDouble(0.0, 360.0);
        for (double distance : distances) {
            for (int attempt = 0; attempt < SPAWN_POSITION_ATTEMPTS; attempt++) {
                double angle = Math.toRadians(startAngle + attempt * (360.0 / SPAWN_POSITION_ATTEMPTS));
                Vector direction = forward.clone().rotateAroundY(angle).normalize();
                Location base = origin.clone().add(direction.multiply(distance));
                base.setY(origin.getY());

                if (!world.getWorldBorder().isInside(base)
                        || !world.isChunkLoaded(base.getBlockX() >> 4, base.getBlockZ() >> 4)) {
                    continue;
                }

                for (int offset = 3; offset >= -6; offset--) {
                    Location candidate = base.clone().add(0.0, offset, 0.0);
                    if (candidate.getBlockY() <= world.getMinHeight()
                            || candidate.getBlockY() + 2 >= world.getMaxHeight()
                            || !world.getWorldBorder().isInside(candidate)) {
                        continue;
                    }

                    Block feet = candidate.getBlock();
                    Block body = candidate.clone().add(0, 1, 0).getBlock();
                    Block head = candidate.clone().add(0, 2, 0).getBlock();
                    Block floor = candidate.clone().add(0, -1, 0).getBlock();
                    if (feet.isPassable() && body.isPassable() && head.isPassable()
                            && !feet.isLiquid() && !body.isLiquid() && !head.isLiquid()
                            && floor.getType().isSolid()) {
                        candidate.setDirection(origin.toVector().subtract(candidate.toVector()));
                        return candidate;
                    }
                }
            }
        }
        // BedWars islands are often too cramped for the strict three-block,
        // solid-floor search above. The disguised player is backed by a hidden,
        // no-gravity hitbox, so a short-range clear-air position is also valid.
        double[] fallbackDistances = {3.0, 2.25, 1.5};
        for (double distance : fallbackDistances) {
            for (int attempt = 0; attempt < SPAWN_POSITION_ATTEMPTS; attempt++) {
                double angle = Math.toRadians(startAngle + attempt * (360.0 / SPAWN_POSITION_ATTEMPTS));
                Vector direction = forward.clone().rotateAroundY(angle).normalize();
                Location base = origin.clone().add(direction.multiply(distance));
                base.setY(origin.getY());
                if (!world.getWorldBorder().isInside(base)
                        || !world.isChunkLoaded(base.getBlockX() >> 4, base.getBlockZ() >> 4)) {
                    continue;
                }
                for (int offset : new int[]{1, 0, -1, 2, -2}) {
                    Location candidate = base.clone().add(0.0, offset, 0.0);
                    if (candidate.getBlockY() <= world.getMinHeight()
                            || candidate.getBlockY() + 2 >= world.getMaxHeight()
                            || !world.getWorldBorder().isInside(candidate)) {
                        continue;
                    }
                    Block feet = candidate.getBlock();
                    Block body = candidate.clone().add(0, 1, 0).getBlock();
                    Block head = candidate.clone().add(0, 2, 0).getBlock();
                    if (feet.isPassable() && body.isPassable() && head.isPassable()
                            && !feet.isLiquid() && !body.isLiquid() && !head.isLiquid()) {
                        candidate.setDirection(origin.toVector().subtract(candidate.toVector()));
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    private boolean isLookingAtDisguise(Player viewer, Zombie hitbox) {
        if (viewer == null || !viewer.isOnline() || hitbox == null || !hitbox.isValid()
                || !viewer.getWorld().equals(hitbox.getWorld())) return false;

        Location eye = viewer.getEyeLocation();
        Vector direction = eye.getDirection();
        if (direction.lengthSquared() < 0.0001) return false;
        direction.normalize();

        double maxDistance = plugin.getConfig().getDouble("circuit.look-trigger-distance", 32.0);
        if (!Double.isFinite(maxDistance)) maxDistance = 32.0;
        maxDistance = Math.max(1.0, Math.min(64.0, maxDistance));

        // Trace the real, viewer-hidden hitbox. Other entities and solid blocks occlude it,
        // so looking in its general direction or through a wall does not count as eye contact.
        RayTraceResult entityHit = viewer.getWorld().rayTraceEntities(
                eye, direction, maxDistance, 0.15,
                entity -> !entity.getUniqueId().equals(viewer.getUniqueId()));
        if (entityHit == null || entityHit.getHitEntity() == null
                || !entityHit.getHitEntity().getUniqueId().equals(hitbox.getUniqueId())
                || entityHit.getHitPosition() == null) {
            return false;
        }

        double hitDistance = eye.toVector().distance(entityHit.getHitPosition());
        if (!Double.isFinite(hitDistance) || hitDistance <= 0.0) return false;
        RayTraceResult blockHit = viewer.getWorld().rayTraceBlocks(
                eye, direction, hitDistance, FluidCollisionMode.NEVER, true);
        return blockHit == null;
    }

    private void reveal(Encounter encounter, UUID attackerId) {
        if (encounter.removed || encounter.revealed
                || !encounter.viewer.getUniqueId().equals(attackerId)
                || !encounter.matchActive.getAsBoolean()) return;
        Player attacker = Bukkit.getPlayer(attackerId);
        if (attacker == null || !attacker.isOnline() || attacker.isDead()
                || !attacker.getWorld().equals(encounter.disguiseLocation.getWorld())) {
            remove(encounter);
            return;
        }

        encounter.revealed = true;
        despawnDisguise(encounter);
        removeHiddenHitbox(encounter);
        if (encounter.monitorTask != null) encounter.monitorTask.cancel();
        if (encounter.tabTask != null) encounter.tabTask.cancel();

        Location revealLocation = encounter.disguiseLocation.clone();
        Zombie circuit = revealLocation.getWorld().spawn(revealLocation, Zombie.class, zombie -> {
            zombie.setInvisible(true);
            zombie.setSilent(true);
            zombie.setInvulnerable(true);
            zombie.setPersistent(false);
            zombie.setRemoveWhenFarAway(false);
            zombie.setCanPickupItems(false);
            zombie.setCollidable(false);
            zombie.setAI(false);
            zombie.setAware(false);
            zombie.setGravity(true);
            zombie.setCustomName("BrokenBedWars:Circuit");
            zombie.setCustomNameVisible(false);
        });

        ModelEngineBridge bridge = plugin.getModelEngineBridge();
        boolean modelApplied = false;
        if (bridge != null) {
            try {
                modelApplied = bridge.applyModel(circuit, "circuit");
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("Circuit's ModelEngine model failed to load after reveal: "
                        + exception.getMessage());
            }
        }

        if (modelApplied) {
            circuit.setInvisible(true);
        } else {
            // Never discard a revealed encounter just because ModelEngine failed.
            // Keep a visible vanilla zombie as a functional fallback so Circuit still chases the attacker.
            circuit.setInvisible(false);
            circuit.setSilent(false);
            plugin.getLogger().warning("Circuit's model was unavailable after reveal; using the visible fallback entity.");
        }

        encounter.host = circuit;
        encounter.bridge = bridge;
        encounter.attacker = attacker;
        encounter.state = CircuitState.INTRO;
        encounter.stateTicks = Math.max(20, plugin.getConfig().getInt("circuit.fast-intro-ticks", 60));
        byHostId.put(circuit.getUniqueId(), encounter);
        encounter.chargeTask = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> tickCircuit(encounter), 1L, 1L);
    }

    private void tickCircuit(Encounter encounter) {
        Zombie circuit = encounter.host;
        Player attacker = encounter.attacker;
        if (encounter.removed || circuit == null || !circuit.isValid()
                || attacker == null || !attacker.isOnline() || attacker.isDead()
                || !encounter.matchActive.getAsBoolean()
                || !attacker.getWorld().equals(circuit.getWorld())) {
            remove(encounter);
            return;
        }

        circuit.setFireTicks(0);
        Location current = circuit.getLocation();
        Location target = attacker.getLocation();
        Vector toward = target.toVector().subtract(current.toVector());
        double distanceSquared = toward.lengthSquared();
        if (!encounter.killing && distanceSquared <= 1.8 * 1.8
                && circuit.hasLineOfSight(attacker)) {
            killAttacker(encounter);
            return;
        }

        float yaw = (float) Math.toDegrees(Math.atan2(-toward.getX(), toward.getZ()));
        circuit.setRotation(yaw, 0.0F);

        if (encounter.state == CircuitState.INTRO) {
            circuit.setVelocity(new Vector(0.0, circuit.getVelocity().getY(), 0.0));
            if (--encounter.stateTicks <= 0) {
                encounter.state = CircuitState.CHASE;
            }
            return;
        }

        steerCircuit(encounter, toward, distanceSquared);
    }

    private void steerCircuit(Encounter encounter, Vector toward, double distanceSquared) {
        Zombie circuit = encounter.host;
        Location current = circuit.getLocation();
        Vector predicted = toward.clone().add(encounter.attacker.getVelocity().multiply(3.0));
        Vector horizontal = predicted.setY(0.0);
        if (horizontal.lengthSquared() < 0.0001) return;
        horizontal.normalize();

        double speed = plugin.getConfig().getDouble("circuit.chase-speed", 0.48);
        if (!Double.isFinite(speed)) speed = 0.48;
        speed = Math.max(0.25, Math.min(0.85, speed));
        boolean inWater = circuit.getLocation().getBlock().isLiquid()
                || circuit.getEyeLocation().getBlock().isLiquid();
        if (inWater) {
            double multiplier = plugin.getConfig().getDouble("circuit.swim-speed-multiplier", 1.35);
            if (!Double.isFinite(multiplier)) multiplier = 1.35;
            speed = Math.min(0.95, speed * Math.max(1.0, Math.min(2.0, multiplier)));
        }

        Vector route = chooseRoute(circuit, horizontal);
        Block ahead = circuit.getLocation().clone().add(route.clone().multiply(1.1)).getBlock();
        Block aboveAhead = ahead.getLocation().add(0, 1, 0).getBlock();
        double vertical = circuit.getVelocity().getY();
        if (inWater) {
            vertical = toward.getY() > 0.7 ? 0.24 : 0.08;
        } else if ((!ahead.isPassable() || !aboveAhead.isPassable())
                && circuit.isOnGround()) {
            double jump = plugin.getConfig().getDouble("circuit.climb-jump-velocity", 0.58);
            vertical = Double.isFinite(jump) ? Math.max(0.4, Math.min(0.9, jump)) : 0.58;
        }

        circuit.setVelocity(new Vector(route.getX() * speed, vertical, route.getZ() * speed));
    }

    private Vector chooseRoute(Zombie circuit, Vector desired) {
        if (routeIsClear(circuit, desired)) return desired;
        double[] turns = {Math.toRadians(35), Math.toRadians(-35),
                Math.toRadians(70), Math.toRadians(-70),
                Math.toRadians(110), Math.toRadians(-110), Math.PI};
        for (double turn : turns) {
            Vector candidate = desired.clone().rotateAroundY(turn);
            if (routeIsClear(circuit, candidate)) return candidate;
        }
        return desired;
    }

    private boolean routeIsClear(Zombie circuit, Vector direction) {
        Location base = circuit.getLocation();
        for (double step : new double[]{0.8, 1.5, 2.2}) {
            Location probe = base.clone().add(direction.clone().multiply(step));
            Block feet = probe.getBlock();
            Block head = probe.clone().add(0, 1, 0).getBlock();
            Block top = probe.clone().add(0, 2, 0).getBlock();
            boolean ordinaryClearance = feet.isPassable() && head.isPassable() && top.isPassable();
            boolean oneBlockClimb = !feet.isPassable() && head.isPassable() && top.isPassable()
                    && circuit.isOnGround();
            if (!ordinaryClearance && !oneBlockClimb) return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCircuitDamage(EntityDamageByEntityEvent event) {
        Encounter disguisedCircuit = byHitboxId.get(event.getEntity().getUniqueId());
        if (disguisedCircuit != null) {
            event.setCancelled(true);
            if (event.getDamager() instanceof Player attacker
                    && attacker.getUniqueId().equals(disguisedCircuit.viewer.getUniqueId())) {
                reveal(disguisedCircuit, attacker.getUniqueId());
            }
            return;
        }

        Encounter damagedCircuit = byHostId.get(event.getEntity().getUniqueId());
        if (damagedCircuit != null) {
            event.setCancelled(true);
            return;
        }

        Encounter attackingCircuit = byHostId.get(event.getDamager().getUniqueId());
        if (attackingCircuit != null && event.getEntity() instanceof Player player
                && attackingCircuit.attacker != null
                && player.getUniqueId().equals(attackingCircuit.attacker.getUniqueId())) {
            event.setDamage(2048.0);
            if (!attackingCircuit.killing) {
                attackingCircuit.killing = true;
                scheduleKillCleanup(attackingCircuit);
            }
        }
    }

    private void killAttacker(Encounter encounter) {
        if (encounter.killing || encounter.removed || encounter.host == null
                || encounter.attacker == null) return;
        encounter.killing = true;
        Player attacker = encounter.attacker;
        if (attacker.isOnline() && !attacker.isDead()) {
            attacker.damage(2048.0, encounter.host);
        }
        scheduleKillCleanup(encounter);
    }

    private void scheduleKillCleanup(Encounter encounter) {
        Player attacker = encounter.attacker;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (encounter.matchActive.getAsBoolean() && attacker != null
                    && attacker.isOnline() && !attacker.isDead() && attacker.getHealth() > 0.0) {
                attacker.setHealth(0.0);
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> remove(encounter), 2L);
        }, 1L);
    }

    private void removeDisguiseFromTab(Encounter encounter) {
        if (encounter.tabRemoved || encounter.npc == null) return;
        for (Object channel : encounter.channels.values()) {
            try {
                PacketEvents.getAPI().getProtocolManager().sendPacket(
                        channel, new WrapperPlayServerPlayerInfoRemove(encounter.npc.getProfile().getUUID()));
            } catch (RuntimeException exception) {
                plugin.getLogger().fine("Could not hide Circuit's disguise from the tab list: "
                        + exception.getMessage());
            }
        }
        encounter.tabRemoved = true;
    }

    private void despawnDisguise(Encounter encounter) {
        if (encounter.npc == null) return;
        for (Object channel : new ArrayList<>(encounter.channels.values())) {
            try {
                PacketEvents.getAPI().getProtocolManager().sendPacket(
                        channel, new WrapperPlayServerPlayerInfoRemove(encounter.npc.getProfile().getUUID()));
                encounter.npc.despawn(channel);
            } catch (RuntimeException exception) {
                plugin.getLogger().fine("Could not remove Circuit's disguise: " + exception.getMessage());
            }
        }
        encounter.channels.clear();
    }

    private void removeHiddenHitbox(Encounter encounter) {
        if (encounter == null || encounter.hitbox == null) return;
        byHitboxId.remove(encounter.hitbox.getUniqueId(), encounter);
        removeHiddenHitbox(encounter.viewer, encounter.hitbox);
    }

    private void removeHiddenHitbox(Player viewer, Zombie hitbox) {
        if (hitbox == null) return;
        if (hitbox.isValid()) hitbox.remove();
        if (viewer != null && viewer.isOnline()) {
            try {
                // Clear Bukkit's per-plugin hide state after the backing entity is gone.
                viewer.showEntity(plugin, hitbox);
            } catch (RuntimeException exception) {
                plugin.getLogger().fine("Could not clear Circuit's hidden hitbox visibility state: "
                        + exception.getMessage());
            }
        }
    }

    private void remove(Encounter encounter) {
        if (encounter == null || encounter.removed) return;
        encounter.removed = true;
        if (encounter.monitorTask != null) encounter.monitorTask.cancel();
        if (encounter.tabTask != null) encounter.tabTask.cancel();
        if (encounter.chargeTask != null) encounter.chargeTask.cancel();

        if (encounter.npc != null) despawnDisguise(encounter);
        removeHiddenHitbox(encounter);
        if (encounter.host != null) {
            byHostId.remove(encounter.host.getUniqueId(), encounter);
            if (encounter.host.isValid()) {
                if (encounter.bridge != null) encounter.bridge.removeModel(encounter.host, "circuit");
                encounter.host.remove();
            }
        }
        encounters.remove(encounter.arena, encounter);
    }

    public void stop(String arena) {
        BukkitTask task = spawnTasks.remove(arena);
        if (task != null) task.cancel();
        firstSpawnCompleted.remove(arena);
        warnedNoSafeSpawn.remove(arena);
        Encounter encounter = encounters.get(arena);
        if (encounter != null) remove(encounter);
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(spawnTasks.keySet())) stop(arena);
        for (Encounter encounter : new ArrayList<>(encounters.values())) remove(encounter);
        firstSpawnCompleted.clear();
        byHitboxId.clear();
    }

    private double spawnChance(AnomalyPhase phase) {
        return switch (phase) {
            case NORMAL, UNUSUAL -> 0.0;
            case DISTURBED, CORRUPTED, BROKEN -> 1.0;
        };
    }

    private enum CircuitState { INTRO, CHASE }

    private enum EquipmentSlot { HELMET, CHESTPLATE, LEGGINGS, BOOTS, MAIN_HAND, OFF_HAND }

    private static final class Encounter {
        private final String arena;
        private final Player viewer;
        private final Location disguiseLocation;
        private final NPC npc;
        private final Zombie hitbox;
        private final BooleanSupplier matchActive;
        private final Map<UUID, Object> channels = new HashMap<>();
        private Zombie host;
        private ModelEngineBridge bridge;
        private BukkitTask monitorTask;
        private BukkitTask tabTask;
        private BukkitTask chargeTask;
        private long disguiseTicks;
        private long lookTicks;
        private Player attacker;
        private boolean tabRemoved;
        private boolean revealed;
        private boolean killing;
        private boolean removed;
        private CircuitState state = CircuitState.INTRO;
        private int stateTicks;

        private Encounter(String arena, Player viewer, Location disguiseLocation, NPC npc,
                          Zombie hitbox, BooleanSupplier matchActive) {
            this.arena = arena;
            this.viewer = viewer;
            this.disguiseLocation = disguiseLocation;
            this.npc = npc;
            this.hitbox = hitbox;
            this.matchActive = matchActive;
        }
    }
}
