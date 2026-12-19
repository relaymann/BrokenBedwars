package com.relaymann.brokenbedwars;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ManualEntitySpawner implements CommandExecutor, TabCompleter {
    private static final Map<String, String> MODELS = Map.of(
            "null", "null",
            "broken_end", "the_broken_end",
            "circuit", "circuit"
    );

    private final BrokenBedWarsPlugin plugin;
    private final Map<UUID, ArmorStand> spawned = new ConcurrentHashMap<>();

    public ManualEntitySpawner(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("brokenbedwars.admin")) {
            sender.sendMessage(ChatColor.RED + "You do not have permission.");
            return true;
        }
        if (args.length < 1 || args.length > 2) {
            sender.sendMessage(ChatColor.YELLOW + "Usage: /bwspawn <null|broken_end|circuit> [player]");
            return true;
        }

        String requested = args[0].toLowerCase(Locale.ROOT);
        String modelId = MODELS.get(requested);
        if (modelId == null) {
            sender.sendMessage(ChatColor.RED + "Unknown entity. Available: null, broken_end, circuit.");
            return true;
        }

        Player target;
        if (args.length == 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(ChatColor.RED + "That player is not online.");
                return true;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            sender.sendMessage(ChatColor.RED + "Console usage: /bwspawn <null|broken_end> <player>");
            return true;
        }

        Location origin = target.getLocation();
        Vector forward = origin.getDirection().setY(0);
        if (forward.lengthSquared() < 0.001) forward = new Vector(0, 0, 1);
        forward.normalize();
        Location spawn = origin.clone().add(forward.multiply(4.0));
        spawn.setY(origin.getY());
        spawn.setDirection(origin.toVector().subtract(spawn.toVector()));

        if (!spawn.getWorld().isChunkLoaded(spawn.getBlockX() >> 4, spawn.getBlockZ() >> 4)
                || !spawn.getBlock().isPassable()
                || !spawn.clone().add(0, 1, 0).getBlock().isPassable()) {
            sender.sendMessage(ChatColor.RED + "There is not enough clear space in front of that player.");
            return true;
        }

        ArmorStand stand = spawn.getWorld().spawn(spawn, ArmorStand.class, entity -> {
            entity.setInvisible(true);
            entity.setMarker(true);
            entity.setGravity(false);
            entity.setInvulnerable(true);
            entity.setSilent(true);
            entity.setPersistent(false);
            entity.setCollidable(false);
            entity.setBasePlate(false);
            entity.setArms(false);
            entity.setCanPickupItems(false);
            entity.setCustomName("BrokenBedWars:" + requested);
            entity.setCustomNameVisible(false);
        });

        ModelEngineBridge bridge = plugin.getModelEngineBridge();
        if (bridge == null || !bridge.applyModel(stand, modelId)) {
            stand.remove();
            sender.sendMessage(ChatColor.RED + "ModelEngine could not create '" + modelId
                    + "'. Check the server log and ModelEngine blueprint registration.");
            return true;
        }

        spawned.put(stand.getUniqueId(), stand);
        sender.sendMessage(ChatColor.GREEN + "Spawned " + requested + " near " + target.getName() + ".");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("brokenbedwars.admin")) return List.of();
        if (args.length == 1) return MODELS.keySet().stream()
                .filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).sorted().toList();
        if (args.length == 2) return Bukkit.getOnlinePlayers().stream()
                .map(Player::getName)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT)))
                .sorted().toList();
        return List.of();
    }

    public void stopAll() {
        ModelEngineBridge bridge = plugin.getModelEngineBridge();
        for (ArmorStand stand : new ArrayList<>(spawned.values())) {
            if (stand.isValid()) {
                if (bridge != null) {
                    for (String modelId : MODELS.values()) bridge.removeModel(stand, modelId);
                }
                stand.remove();
            }
        }
        spawned.clear();
    }
}
