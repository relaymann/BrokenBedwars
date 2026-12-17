package com.relaymann.brokenbedwars;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.List;
import java.util.Map;

public final class BrokenBedWarsCommand implements CommandExecutor, TabCompleter {
    private final BrokenBedWarsPlugin plugin;

    public BrokenBedWarsCommand(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("phase")) {
            Map<String, AnomalyPhase> phases = plugin.getLifecycleBridge().getPhaseOverview();
            if (phases.isEmpty()) {
                sender.sendMessage(ChatColor.GRAY + "No BedWars arenas are currently available.");
                return true;
            }
            sender.sendMessage(ChatColor.DARK_GRAY + "BedWars phases");
            for (Map.Entry<String, AnomalyPhase> entry : phases.entrySet()) {
                boolean active = plugin.getLifecycleBridge().getActiveProfile(entry.getKey()) != null;
                sender.sendMessage(ChatColor.GRAY + entry.getKey() + ChatColor.DARK_GRAY + " — "
                        + (active ? ChatColor.YELLOW + "Current: " : ChatColor.GREEN + "Next: ")
                        + ChatColor.WHITE + entry.getValue().name());
            }
            return true;
        }
        if (!sender.hasPermission("brokenbedwars.admin")) {
            sender.sendMessage(ChatColor.RED + "You do not have permission.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            plugin.reloadConfig();
            plugin.getVoiceLineService().reload();
            sender.sendMessage(ChatColor.GREEN + "Broken BedWars configuration reloaded.");
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("soundtest")) {
            if (!(sender instanceof org.bukkit.entity.Player player)) {
                sender.sendMessage(ChatColor.RED + "This command can only be used by a player.");
                return true;
            }
            boolean played = plugin.getVoiceLineService().play(player, args[1]);
            sender.sendMessage(played ? ChatColor.GREEN + "Voice line played."
                    : ChatColor.RED + "Unknown, unavailable, or cooling down: " + args[1]);
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.DARK_GRAY + "Broken BedWars " + ChatColor.GRAY + "— runtime status");
            sender.sendMessage(ChatColor.GRAY + "Session multiplier: " + ChatColor.WHITE
                    + String.format(java.util.Locale.ROOT, "%.4fx", plugin.getUptimeMultiplier()));
            sender.sendMessage(ChatColor.GRAY + "World instability: " + ChatColor.WHITE
                    + String.format(java.util.Locale.ROOT, "%.4f", plugin.getStorage().getWorldInstability()));
            sender.sendMessage(ChatColor.GRAY + "Active matches: " + ChatColor.WHITE
                    + plugin.getLifecycleBridge().getActiveMatchCount());
            sender.sendMessage(ChatColor.GRAY + "Shared discoveries: " + ChatColor.WHITE
                    + plugin.getStorage().getServerDiscoveryCount());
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
        sender.sendMessage(ChatColor.YELLOW + "Usage: /brokenbedwars [status|reload|soundtest <line>|instability <0-100>]");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("brokenbedwars.admin")) return List.of();
        if (args.length == 1) return List.of("status", "reload", "soundtest", "instability");
        if (args.length == 2 && args[0].equalsIgnoreCase("soundtest")) return List.of(
                "npc.hello", "npc.are_you_there", "npc.can_you_hear_me", "npc.help",
                "npc.why_are_you_still_playing", "phases.disturbed.dont_turn_around",
                "phases.corrupted.its_not_over", "phases.broken.stop",
                "phases.broken.i_can_see_you", "phases.broken.you_shouldnt_be_here");
        if (args.length == 2 && args[0].equalsIgnoreCase("instability")) return List.of("0", "0.1", "1", "5");
        return List.of();
    }
}
