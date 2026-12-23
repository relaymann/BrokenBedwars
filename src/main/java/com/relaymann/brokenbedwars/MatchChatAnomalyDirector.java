package com.relaymann.brokenbedwars;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

public final class MatchChatAnomalyDirector {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, BukkitTask> serverMessageTasks = new HashMap<>();
    private final Map<String, BukkitTask> offlinePlayerTasks = new HashMap<>();

    public MatchChatAnomalyDirector(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(String arena, MatchProfile profile, List<Player> participants,
                      BooleanSupplier matchStillActive) {
        stop(arena);
        if (!plugin.getConfig().getBoolean("chat-anomalies.enabled", true)
                || profile.phase().ordinal() < AnomalyPhase.DISTURBED.ordinal()) {
            return;
        }

        if (plugin.getConfig().getBoolean("chat-anomalies.server.enabled", true)
                && !plugin.getConfig().getStringList("chat-anomalies.server.messages").isEmpty()) {
            scheduleServerMessage(arena, participants, matchStillActive);
        }
        if (plugin.getConfig().getBoolean("chat-anomalies.offline-players.enabled", true)
                && !plugin.getConfig().getStringList("chat-anomalies.offline-players.messages").isEmpty()) {
            scheduleOfflinePlayerMessage(arena, participants, matchStillActive);
        }
    }

    private void scheduleServerMessage(String arena, List<Player> participants,
                                       BooleanSupplier matchStillActive) {
        long delay = randomTicks("chat-anomalies.server.interval-min-ticks",
                "chat-anomalies.server.interval-max-ticks", 800L, 1500L);
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            serverMessageTasks.remove(arena);
            if (!matchStillActive.getAsBoolean()) return;
            List<String> messages = plugin.getConfig().getStringList("chat-anomalies.server.messages");
            List<Player> recipients = onlineParticipants(participants);
            if (!messages.isEmpty() && !recipients.isEmpty()) {
                String message = messages.get(ThreadLocalRandom.current().nextInt(messages.size()));
                Component formatted = Component.text("[Server] ", NamedTextColor.GRAY)
                        .append(Component.text(message, NamedTextColor.WHITE));
                recipients.forEach(player -> player.sendMessage(formatted));
            }
            if (matchStillActive.getAsBoolean()) scheduleServerMessage(arena, participants, matchStillActive);
        }, delay);
        serverMessageTasks.put(arena, task);
    }

    private void scheduleOfflinePlayerMessage(String arena, List<Player> participants,
                                              BooleanSupplier matchStillActive) {
        long delay = randomTicks("chat-anomalies.offline-players.interval-min-ticks",
                "chat-anomalies.offline-players.interval-max-ticks", 1200L, 2100L);
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            offlinePlayerTasks.remove(arena);
            if (!matchStillActive.getAsBoolean()) return;
            List<String> entries = plugin.getConfig().getStringList(
                    "chat-anomalies.offline-players.messages");
            List<Player> recipients = onlineParticipants(participants);
            if (!entries.isEmpty() && !recipients.isEmpty()) {
                String entry = entries.get(ThreadLocalRandom.current().nextInt(entries.size()));
                String[] parts = entry.split("\\|", 2);
                if (parts.length == 2) {
                    String fakeName = parts[0].trim();
                    String message = parts[1].trim();
                    boolean validName = fakeName.matches("[A-Za-z0-9_]{1,16}");
                    // Never impersonate an account while it is actually connected.
                    if (validName && !message.isEmpty() && Bukkit.getPlayerExact(fakeName) == null) {
                        Component formatted = Component.text("<", NamedTextColor.GRAY)
                                .append(Component.text(fakeName, NamedTextColor.WHITE))
                                .append(Component.text("> " + message, NamedTextColor.WHITE));
                        recipients.forEach(player -> player.sendMessage(formatted));
                    }
                }
            }
            if (matchStillActive.getAsBoolean()) {
                scheduleOfflinePlayerMessage(arena, participants, matchStillActive);
            }
        }, delay);
        offlinePlayerTasks.put(arena, task);
    }

    private static List<Player> onlineParticipants(List<Player> participants) {
        List<Player> online = new ArrayList<>();
        for (Player player : participants) {
            if (player != null && player.isOnline()) online.add(player);
        }
        return online;
    }

    private long randomTicks(String minimumPath, String maximumPath, long defaultMinimum,
                             long defaultMaximum) {
        long minimum = Math.max(20L, plugin.getConfig().getLong(minimumPath, defaultMinimum));
        long maximum = Math.max(minimum,
                plugin.getConfig().getLong(maximumPath, defaultMaximum));
        if (maximum == minimum) return minimum;
        return ThreadLocalRandom.current().nextLong(minimum, maximum + 1L);
    }

    public void stop(String arena) {
        BukkitTask server = serverMessageTasks.remove(arena);
        if (server != null) server.cancel();
        BukkitTask offline = offlinePlayerTasks.remove(arena);
        if (offline != null) offline.cancel();
    }

    public void stopAll() {
        for (String arena : new ArrayList<>(serverMessageTasks.keySet())) stop(arena);
        for (String arena : new ArrayList<>(offlinePlayerTasks.keySet())) stop(arena);
    }
}
