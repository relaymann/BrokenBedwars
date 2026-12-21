package com.relaymann.brokenbedwars;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.npc.NPC;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class MatchGlitchDirector implements Listener {
    private static final AtomicInteger NEXT_ENTITY_ID = new AtomicInteger(1_600_000_000);
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, BukkitTask> eventTasks = new HashMap<>();
    private final Map<String, BukkitTask> nullJoinTasks = new HashMap<>();
    private final Map<String, List<NullViewer>> nullPlayers = new HashMap<>();
    private final Map<UUID, InventorySnapshot> hiddenInventories = new HashMap<>();
    private final Map<UUID, BukkitTask> inventoryRestoreTasks = new HashMap<>();
    private final Map<UUID, ScoreboardSnapshot> distortedBoards = new HashMap<>();
    private final Map<UUID, BukkitTask> scoreboardRestoreTasks = new HashMap<>();

    public MatchGlitchDirector(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      BooleanSupplier matchStillActive) {
        stop(arena, false);
        if (profile.phase().ordinal() >= AnomalyPhase.CORRUPTED.ordinal()) {
            double joinChance = profile.phase() == AnomalyPhase.BROKEN
                    ? 1.0
                    : plugin.getConfig().getDouble("null.match-join-chance-corrupted", 0.75);
            if (ThreadLocalRandom.current().nextDouble() < joinChance) {
                long delay = randomTicks(100L, 240L);
                nullJoinTasks.put(arena, Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    nullJoinTasks.remove(arena);
                    if (matchStillActive.getAsBoolean() && !nullPlayers.containsKey(arena)) {
                        makeNullJoin(arena, participants, matchStillActive);
                    }
                }, delay));
            }
        }
        if (profile.phase().ordinal() < AnomalyPhase.DISTURBED.ordinal()) return;
        scheduleNext(arena, profile, participants, matchStillActive,
                randomTicks(300L, 600L));
    }

    private void scheduleNext(String arena, MatchProfile profile, List<Player> participants,
                              BooleanSupplier matchStillActive, long delay) {
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            eventTasks.remove(arena);
            if (!matchStillActive.getAsBoolean()) return;
            List<Player> online = participants.stream()
                    .filter(player -> player != null && player.isOnline() && !player.isDead())
                    .toList();
            if (!online.isEmpty()) {
                Player target = online.get(ThreadLocalRandom.current().nextInt(online.size()));
                if (profile.phase() == AnomalyPhase.BROKEN
                        && ThreadLocalRandom.current().nextDouble() < 0.42) {
                    for (Player participant : online) distortScoreboard(participant);
                } else {
                    fakeElimination(target, online);
                }
            }
            if (matchStillActive.getAsBoolean()) {
                scheduleNext(arena, profile, participants, matchStillActive,
                        randomTicks(500L, 900L));
            }
        }, Math.max(1L, delay));
        eventTasks.put(arena, task);
    }

    private void fakeElimination(Player target, List<Player> participants) {
        if (!target.isOnline() || hiddenInventories.containsKey(target.getUniqueId())) return;
        InventorySnapshot snapshot = new InventorySnapshot(
                cloneItems(target.getInventory().getContents()),
                cloneItems(target.getInventory().getArmorContents()),
                cloneItems(target.getInventory().getExtraContents()));
        hiddenInventories.put(target.getUniqueId(), snapshot);
        target.getInventory().clear();
        target.getInventory().setArmorContents(new ItemStack[target.getInventory().getArmorContents().length]);
        target.getInventory().setExtraContents(new ItemStack[target.getInventory().getExtraContents().length]);
        target.updateInventory();

        Component message = Component.text(target.getName() + " was eliminated.", NamedTextColor.RED);
        for (Player participant : participants) {
            if (participant != null && participant.isOnline()) participant.sendMessage(message);
        }

        long duration = Math.max(20L, plugin.getConfig().getLong("glitches.fake-elimination-duration-ticks", 50L));
        inventoryRestoreTasks.put(target.getUniqueId(), Bukkit.getScheduler().runTaskLater(plugin,
                () -> restoreInventory(target.getUniqueId()), duration));
    }

    private void restoreInventory(UUID playerId) {
        inventoryRestoreTasks.remove(playerId);
        InventorySnapshot snapshot = hiddenInventories.get(playerId);
        Player player = Bukkit.getPlayer(playerId);
        if (snapshot == null || player == null || !player.isOnline()) return;
        hiddenInventories.remove(playerId);
        player.getInventory().setContents(cloneItems(snapshot.contents()));
        player.getInventory().setArmorContents(cloneItems(snapshot.armor()));
        player.getInventory().setExtraContents(cloneItems(snapshot.extra()));
        player.updateInventory();
    }

    private void distortScoreboard(Player player) {
        UUID playerId = player.getUniqueId();
        if (!player.isOnline() || distortedBoards.containsKey(playerId)) return;
        Scoreboard original = player.getScoreboard();
        Scoreboard fake = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective objective = fake.registerNewObjective("bb_glitch", Criteria.DUMMY,
                Component.text("HERE I AM", NamedTextColor.DARK_RED));
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        Team team = fake.registerNewTeam("bb_glitch");
        team.displayName(Component.text("HERE I AM", NamedTextColor.DARK_RED));
        team.addEntry("HERE I AM");
        objective.getScore("Players: 99").setScore(6);
        objective.getScore("Beds: 0").setScore(5);
        objective.getScore("HERE I AM").setScore(4);
        objective.getScore("Time: 00:00").setScore(3);
        objective.getScore(" ").setScore(2);
        distortedBoards.put(playerId, new ScoreboardSnapshot(original));
        player.setScoreboard(fake);
        long duration = Math.max(40L, plugin.getConfig().getLong("glitches.wrong-scoreboard-duration-ticks", 100L));
        scoreboardRestoreTasks.put(playerId, Bukkit.getScheduler().runTaskLater(plugin,
                () -> restoreScoreboard(playerId), duration));
    }


    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        restoreInventory(event.getPlayer());
        restoreScoreboard(event.getPlayer());
        UUID playerId = event.getPlayer().getUniqueId();
        for (List<NullViewer> viewers : nullPlayers.values()) {
            viewers.removeIf(viewer -> viewer.viewerId().equals(playerId));
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        restoreInventory(event.getPlayer());
    }

    @EventHandler
    public void onItemPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && hiddenInventories.containsKey(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onItemDrop(PlayerDropItemEvent event) {
        if (hiddenInventories.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    private void restoreInventory(Player player) {
        UUID playerId = player.getUniqueId();
        BukkitTask task = inventoryRestoreTasks.remove(playerId);
        if (task != null) task.cancel();
        InventorySnapshot snapshot = hiddenInventories.remove(playerId);
        if (snapshot == null) return;
        player.getInventory().setContents(cloneItems(snapshot.contents()));
        player.getInventory().setArmorContents(cloneItems(snapshot.armor()));
        player.getInventory().setExtraContents(cloneItems(snapshot.extra()));
        player.updateInventory();
    }

    private void restoreScoreboard(UUID playerId) {
        scoreboardRestoreTasks.remove(playerId);
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) restoreScoreboard(player);
    }

    private void restoreScoreboard(Player player) {
        UUID playerId = player.getUniqueId();
        BukkitTask task = scoreboardRestoreTasks.remove(playerId);
        if (task != null) task.cancel();
        ScoreboardSnapshot snapshot = distortedBoards.remove(playerId);
        if (snapshot != null) player.setScoreboard(snapshot.scoreboard());
    }

    private void makeNullJoin(String arena, List<Player> participants, BooleanSupplier matchStillActive) {
        List<Player> viewers = participants.stream()
                .filter(player -> player != null && player.isOnline())
                .toList();
        if (viewers.isEmpty() || !matchStillActive.getAsBoolean()) return;
        Player anchor = viewers.get(0);
        Location location = anchor.getLocation().clone();
        var direction = anchor.getLocation().getDirection().setY(0);
        if (direction.lengthSquared() < 0.001) direction.setZ(1);
        direction.normalize().multiply(6.0);
        location.add(direction);
        location.setPitch(0.0f);

        List<NullViewer> spawned = new ArrayList<>();
        for (Player viewer : viewers) {
            try {
                Object channel = PacketEvents.getAPI().getPlayerManager().getChannel(viewer);
                if (channel == null) continue;
                UUID profileId = UUID.randomUUID();
                UserProfile profile = new UserProfile(profileId, "Null", new ArrayList<>());
                NPC npc = new NPC(profile, NEXT_ENTITY_ID.getAndIncrement(),
                        GameMode.SURVIVAL, Component.text("Null"), null, null, null);
                npc.setLocation(SpigotConversionUtil.fromBukkitLocation(location));
                npc.spawn(channel);
                spawned.add(new NullViewer(viewer.getUniqueId(), npc, channel));
            } catch (RuntimeException exception) {
                plugin.getLogger().fine("Could not show Null's fake join to " + viewer.getName()
                        + ": " + exception.getMessage());
            }
        }
        if (spawned.isEmpty()) return;
        nullPlayers.put(arena, spawned);
        for (Player viewer : viewers) {
            viewer.sendMessage(Component.text("Null joined the game", NamedTextColor.YELLOW));
        }
    }

    private void removeNull(String arena, List<Player> participants, boolean announce) {
        List<NullViewer> spawned = nullPlayers.remove(arena);
        if (spawned == null || spawned.isEmpty()) return;
        if (announce) {
            for (Player player : participants) {
                if (player != null && player.isOnline()) {
                    player.sendMessage(Component.text("Null left the game", NamedTextColor.YELLOW));
                }
            }
        }
        for (NullViewer entry : spawned) {
            try {
                Player viewer = Bukkit.getPlayer(entry.viewerId());
                if (viewer != null && viewer.isOnline()) {
                    entry.npc().despawn(entry.channel());
                    PacketEvents.getAPI().getProtocolManager().sendPacket(entry.channel(),
                            new WrapperPlayServerPlayerInfoRemove(entry.npc().getProfile().getUUID()));
                }
            } catch (RuntimeException exception) {
                plugin.getLogger().fine("Could not clean up Null's fake player entry: " + exception.getMessage());
            }
        }
    }

    public boolean hasNullJoinedFor(UUID playerId) {
        for (List<NullViewer> viewers : nullPlayers.values()) {
            for (NullViewer viewer : viewers) {
                if (viewer.viewerId().equals(playerId)) return true;
            }
        }
        return false;
    }

    public void stop(String arena, boolean announceNullLeft) {
        BukkitTask event = eventTasks.remove(arena);
        if (event != null) event.cancel();
        BukkitTask join = nullJoinTasks.remove(arena);
        if (join != null) join.cancel();
        removeNull(arena, List.of(), false);
        // Participants are supplied by stopWithParticipants for normal match completion.
    }

    public void stopWithParticipants(String arena, List<Player> participants, boolean announceNullLeft) {
        for (Player player : participants) {
            if (player == null) continue;
            restoreInventory(player);
            restoreScoreboard(player);
        }
        BukkitTask event = eventTasks.remove(arena);
        if (event != null) event.cancel();
        BukkitTask join = nullJoinTasks.remove(arena);
        if (join != null) join.cancel();
        removeNull(arena, participants, announceNullLeft);
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(eventTasks.keySet())) stop(arena, false);
        for (String arena : new ArrayList<>(nullJoinTasks.keySet())) stop(arena, false);
        for (String arena : new ArrayList<>(nullPlayers.keySet())) stop(arena, false);
        for (UUID playerId : new ArrayList<>(hiddenInventories.keySet())) restoreInventory(playerId);
        for (UUID playerId : new ArrayList<>(distortedBoards.keySet())) restoreScoreboard(playerId);
        nullPlayers.clear();
    }

    private static ItemStack[] cloneItems(ItemStack[] items) {
        if (items == null) return new ItemStack[0];
        ItemStack[] copy = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) copy[i] = items[i] == null ? null : items[i].clone();
        return copy;
    }

    private static long randomTicks(long minimum, long maximum) {
        return ThreadLocalRandom.current().nextLong(minimum, maximum + 1L);
    }

    private record InventorySnapshot(ItemStack[] contents, ItemStack[] armor, ItemStack[] extra) { }
    private record ScoreboardSnapshot(Scoreboard scoreboard) { }
    private record NullViewer(UUID viewerId, NPC npc, Object channel) { }
}
