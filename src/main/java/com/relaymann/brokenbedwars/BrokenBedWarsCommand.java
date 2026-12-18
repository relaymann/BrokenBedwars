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
        if (command.getName().equalsIgnoreCase("setphase")) {
            if (!sender.hasPermission("brokenbedwars.admin")) {
                sender.sendMessage(ChatColor.RED + "You do not have permission.");
                return true;
            }
            if (args.length != 1) {
                sender.sendMessage(ChatColor.YELLOW
                        + "Usage: /setphase <normal|unusual|disturbed|corrupted|broken|ending>");
                return true;
            }

            if (args[0].equalsIgnoreCase("ending")) {
                plugin.getLifecycleBridge().setNextMatchEnding();
                sender.sendMessage(ChatColor.GREEN
                        + "The Ending is forced after the next match. Its anomaly phase will still be selected normally.");
                return true;
            }

            try {
                AnomalyPhase phase = AnomalyPhase.valueOf(args[0].toUpperCase(java.util.Locale.ROOT));
                plugin.getLifecycleBridge().setNextMatchPhase(phase);
                sender.sendMessage(ChatColor.GREEN
                        + "The next match will use the " + phase.name() + " phase.");
            } catch (IllegalArgumentException exception) {
                sender.sendMessage(ChatColor.YELLOW
                        + "Usage: /setphase <normal|unusual|disturbed|corrupted|broken|ending>");
            }
            return true;
        }
        if (!sender.hasPermission("brokenbedwars.admin")) {
            sender.sendMessage(ChatColor.RED + "You do not have permission.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("diagnostics")) {
            DiagnosticRecorder recorder = plugin.getDiagnosticRecorder();
            if (recorder == null) {
                sender.sendMessage(ChatColor.RED + "Diagnostic recorder is unavailable.");
                return true;
            }
            try {
                java.nio.file.Path report = recorder.createReport();
                sender.sendMessage(ChatColor.GREEN + "Diagnostic report created.");
                sender.sendMessage(ChatColor.GRAY + "File: " + ChatColor.WHITE + report.toAbsolutePath());
                sender.sendMessage(ChatColor.GRAY + "Send diagnostics-latest.txt to ChatGPT so the errors can be reviewed.");
            } catch (java.io.IOException | RuntimeException exception) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "Could not create the diagnostic report.", exception);
                sender.sendMessage(ChatColor.RED + "Could not create diagnostics report: " + exception.getMessage());
            }
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            plugin.reloadConfig();
            plugin.getVoiceLineService().reload();
            ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
            if (distributor != null) distributor.forceRefresh();
            sender.sendMessage(ChatColor.GREEN
                    + "Broken BedWars configuration reloaded; resource-pack rebuild and resend requested.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("packstatus")) {
            ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
            if (distributor == null) {
                sender.sendMessage(ChatColor.RED + "Resource-pack distributor is unavailable.");
                return true;
            }
            sender.sendMessage(ChatColor.DARK_GRAY + "Broken BedWars resource-pack status");
            String global = distributor.getGlobalStatus();
            sender.sendMessage(ChatColor.GRAY + "Host publication: "
                    + (global.equals("PUBLISHED") ? ChatColor.GREEN : ChatColor.RED) + global);
            if (distributor.getPublishedUrl() != null) {
                sender.sendMessage(ChatColor.GRAY + "Download URL: " + ChatColor.WHITE
                        + distributor.getPublishedUrl());
            }
            if (sender instanceof org.bukkit.entity.Player player) {
                String status = distributor.getPlayerPackStatus(player);
                boolean loaded = distributor.isPackLoaded(player);
                sender.sendMessage(ChatColor.GRAY + "Your client: "
                        + (loaded ? ChatColor.GREEN + "SUCCESSFULLY_LOADED"
                        : ChatColor.RED + status));
            }
            String failure = distributor.getLastFailure();
            if (failure != null && !failure.isBlank()) {
                sender.sendMessage(ChatColor.RED + "Last publication error: " + failure);
            }
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("packretry")) {
            ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
            if (distributor == null) {
                sender.sendMessage(ChatColor.RED + "Resource-pack distributor is unavailable.");
                return true;
            }
            distributor.forceRefresh();
            sender.sendMessage(ChatColor.YELLOW + "Resource-pack rebuild and upload requested. Check the server console for the result.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("packresend")) {
            if (!(sender instanceof org.bukkit.entity.Player player)) {
                sender.sendMessage(ChatColor.RED + "This command can only be used by a player.");
                return true;
            }
            ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
            boolean sent = distributor != null && distributor.resend(player);
            sender.sendMessage(sent
                    ? ChatColor.GREEN + "The latest Broken BedWars resource pack was requested again."
                    : ChatColor.RED + "No published resource pack is available yet. Use /brokenbedwars packstatus.");
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("soundtest")) {
            if (!(sender instanceof org.bukkit.entity.Player player)) {
                sender.sendMessage(ChatColor.RED + "This command can only be used by a player.");
                return true;
            }

            ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
            if (args[1].equalsIgnoreCase("status")) {
                String status = distributor == null ? "UNAVAILABLE"
                        : distributor.getPlayerPackStatus(player);
                boolean loaded = distributor != null && distributor.isPackLoaded(player);
                sender.sendMessage(ChatColor.GRAY + "Broken BedWars resource pack: "
                        + (loaded ? ChatColor.GREEN + "LOADED" : ChatColor.RED + status));
                sender.sendMessage(ChatColor.GRAY + "Custom voice and music files are "
                        + (loaded ? ChatColor.GREEN + "ready." : ChatColor.RED + "not available to your client yet."));
                return true;
            }

            if (distributor == null || !distributor.isPackLoaded(player)) {
                String status = distributor == null ? "UNAVAILABLE"
                        : distributor.getPlayerPackStatus(player);
                boolean resent = distributor != null && distributor.resend(player);
                sender.sendMessage(ChatColor.RED + "Sound test not sent: your client has not loaded "
                        + "the Broken BedWars resource pack (status: " + status + "). "
                        + (resent ? "A fresh pack request was sent; accept it and run the test again."
                        : "The resource pack has not been published yet. Check the server log."));
                return true;
            }

            String musicSound = switch (args[1].toLowerCase(java.util.Locale.ROOT)) {
                case "music.disturbed" -> "brokenbedwars:wet_hands";
                case "music.corrupted" -> "brokenbedwars:hoggstrom_corrupted";
                case "music.broken" -> "brokenbedwars:minecraft_corrupted";
                default -> null;
            };
            if (musicSound != null) {
                String musicPath = "music." + args[1].substring("music.".length()).toLowerCase(java.util.Locale.ROOT);
                float volume = (float) Math.max(0.0, Math.min(1.0,
                        plugin.getConfig().getDouble(musicPath + ".volume", 0.55)));
                boolean sent = plugin.getVoiceLineService().playCustom(
                        player, musicSound, org.bukkit.SoundCategory.MUSIC, volume, 1.0f);
                sender.sendMessage(sent ? ChatColor.GREEN + "Music test packet sent: " + args[1]
                        : ChatColor.RED + "Music test could not be sent: " + args[1]);
                return true;
            }

            boolean sent = plugin.getVoiceLineService().play(player, args[1]);
            sender.sendMessage(sent ? ChatColor.GREEN + "Voice test packet sent: " + args[1]
                    : ChatColor.RED + "Voice test not sent. Check the sound key or its cooldown: " + args[1]);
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
        sender.sendMessage(ChatColor.YELLOW + "Usage: /brokenbedwars [status|diagnostics|reload|packstatus|packretry|packresend|soundtest <line>|instability <0-100>]");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("brokenbedwars.admin")) return List.of();
        if (command.getName().equalsIgnoreCase("setphase")) {
            if (args.length == 1) return List.of("normal", "unusual", "disturbed", "corrupted", "broken", "ending");
            return List.of();
        }
        if (args.length == 1) return List.of("status", "diagnostics", "reload", "packstatus", "packretry", "packresend", "soundtest", "instability");
        if (args.length == 2 && args[0].equalsIgnoreCase("soundtest")) return List.of(
                "status", "npc.hello", "npc.are_you_there", "npc.can_you_hear_me", "npc.help",
                "npc.why_are_you_still_playing", "phases.disturbed.dont_turn_around",
                "phases.corrupted.its_not_over", "phases.broken.stop",
                "phases.broken.i_can_see_you", "phases.broken.you_shouldnt_be_here",
                "music.disturbed", "music.corrupted", "music.broken");
        if (args.length == 2 && args[0].equalsIgnoreCase("instability")) return List.of("0", "0.1", "1", "5");
        return List.of();
    }
}
