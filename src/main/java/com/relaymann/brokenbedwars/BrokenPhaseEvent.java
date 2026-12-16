package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public final class BrokenPhaseEvent {
    private final BrokenBedWarsPlugin plugin;

    public BrokenPhaseEvent(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public BukkitTask schedule(List<Player> participants, MatchProfile profile,
                               java.util.function.BooleanSupplier matchStillActive) {
        int minimum = Math.max(0, Math.min(86_400,
                plugin.getConfig().getInt("broken.announcement-delay-min-seconds", 45)));
        int maximum = Math.max(minimum, Math.min(86_400,
                plugin.getConfig().getInt("broken.announcement-delay-max-seconds", 150)));
        int delaySeconds = minimum == maximum
                ? minimum : ThreadLocalRandom.current().nextInt(minimum, maximum + 1);
        return Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!matchStillActive.getAsBoolean()) return;
            for (Player player : participants) {
                if (!player.isOnline()) continue;
                player.sendMessage("Here I am");
                player.playSound(player.getLocation(), "minecraft:ambient.cave",
                        SoundCategory.AMBIENT, 1.0f, 1.0f);
            }
        }, delaySeconds * 20L);
    }
}
