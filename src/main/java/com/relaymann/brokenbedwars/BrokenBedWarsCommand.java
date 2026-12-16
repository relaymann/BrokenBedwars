package com.relaymann.brokenbedwars;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.List;

public final class BrokenBedWarsCommand implements CommandExecutor, TabCompleter {
    private final BrokenBedWarsPlugin plugin;

    public BrokenBedWarsCommand(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("brokenbedwars.admin")) {
            sender.sendMessage(ChatColor.RED + "You do not have permission.");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.DARK_GRAY + "Broken BedWars " + ChatColor.GRAY + "— runtime status");
            sender.sendMessage(ChatColor.GRAY + "Session multiplier: " + ChatColor.WHITE
                    + String.format(java.util.Locale.ROOT, "%.4fx", plugin.getUptimeMultiplier()));
            sender.sendMessage(ChatColor.GRAY + "World instability: " + ChatColor.WHITE
                    + String.format(java.util.Locale.ROOT, "%.4f", plugin.getStorage().getWorldInstability()));
            sender.sendMessage(ChatColor.GRAY + "Next phase sample: " + ChatColor.WHITE
                    + plugin.getAnomalyDirector().selectPhase().name());
            return true;
        }
        if (args[0].equalsIgnoreCase("instability") && args.length == 2) {
            try {
                double value = Double.parseDouble(args[1]);
                if (!Double.isFinite(value) || value < 0 || value > 100) throw new NumberFormatException();
                double current = plugin.getStorage().getWorldInstability();
                plugin.getStorage().setWorldInstability(value);
                sender.sendMessage(ChatColor.GREEN + "World instability set to "
                        + String.format(java.util.Locale.ROOT, "%.4f", value)
                        + " (was " + String.format(java.util.Locale.ROOT, "%.4f", current) + ").");
            } catch (NumberFormatException exception) {
                sender.sendMessage(ChatColor.RED + "Use a finite value from 0 to 100.");
            }
            return true;
        }
        sender.sendMessage(ChatColor.YELLOW + "Usage: /brokenbedwars [status|instability <0-100>]");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("brokenbedwars.admin")) return List.of();
        if (args.length == 1) return List.of("status", "instability");
        if (args.length == 2 && args[0].equalsIgnoreCase("instability")) return List.of("0", "0.1", "1", "5");
        return List.of();
    }
}
