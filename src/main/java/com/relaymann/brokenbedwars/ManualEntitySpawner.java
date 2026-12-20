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
    private static final String BROKEN_END_MODEL = "the_broken_end";
    private static final List<String> TYPES = List.of(
            "null", "broken_end", "circuit", "fake_player"
    );

    private final BrokenBedWarsPlugin plugin;
    private final Map<UUID, ArmorStand> spawnedBrokenEnds = new ConcurrentHashMap<>();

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
            sender.sendMessage(ChatColor.YELLOW
                    + "Usage: /bwspawn <null|broken_end|circuit|fake_player> [player]");
            return true;
        }

        String requested = args[0].toLowerCase(Locale.ROOT).replace('-', '_');
        if (!TYPES.contains(requested)) {
            sender.sendMessage(ChatColor.RED
                    + "Unknown entity. Available: null, broken_end, circuit, fake_player.");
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
            sender.sendMessage(ChatColor.RED
                    + "Console usage: /bwspawn <null|broken_end|circuit|fake_player> <player>");
            return true;
        }

        boolean success;
        if ("broken_end".equals(requested)) {
            success = spawnBrokenEnd(target);
        } else {
            BedWarsLifecycleBridge lifecycle = plugin.getLifecycleBridge();
            if (lifecycle == null) {
                sender.sendMessage(ChatColor.RED + "The monster encounter services are unavailable.");
                return true;
            }
            success = switch (requested) {
                case "null" -> lifecycle.spawnManualNull(target);
                case "circuit" -> lifecycle.spawnManualCircuit(target);
                case "fake_player" -> lifecycle.spawnManualFakePlayer(target);
                default -> false;
            };
        }

        if (!success) {
            sender.sendMessage(ChatColor.RED + "Could not spawn " + requested
                    + " near " + target.getName()
                    + ". Check that the target is alive and there is a safe nearby spawn position.");
            return true;
        }

        String detail = switch (requested) {
            case "circuit" -> " Attack its disguised player to reveal Circuit.";
            case "fake_player" -> " It will disappear when approached or when its lifetime expires.";
            case "null" -> " Keep looking at it to trigger its usual stalking behavior.";
            default -> "";
        };
        sender.sendMessage(ChatColor.GREEN + "Spawned " + requested + " near "
                + target.getName() + "." + detail);
        return true;
    }

    private boolean spawnBrokenEnd(Player target) {
        if (!target.isOnline() || target.isDead()) return false;
        Location origin = target.getLocation();
        Vector forward = origin.getDirection().setY(0);
        if (forward.lengthSquared() < 0.001) forward = new Vector(0, 0, 1);
        forward.normalize();
        Location spawn = origin.clone().add(forward.multiply(4.0));
        spawn.setY(origin.getY());
        spawn.setDirection(origin.toVector().subtract(spawn.toVector()));

        if (spawn.getWorld() == null
                || !spawn.getWorld().isChunkLoaded(spawn.getBlockX() >> 4, spawn.getBlockZ() >> 4)
                || !spawn.getBlock().isPassable()
                || !spawn.clone().add(0, 1, 0).getBlock().isPassable()) {
            return false;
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
            entity.setCustomName("BrokenBedWars:broken_end");
            entity.setCustomNameVisible(false);
        });

        ModelEngineBridge bridge = plugin.getModelEngineBridge();
        if (bridge == null || !bridge.applyModel(stand, BROKEN_END_MODEL)) {
            stand.remove();
            return false;
        }

        spawnedBrokenEnds.put(stand.getUniqueId(), stand);
        return true;
    }

    @Override
    public List<String> onTabComplete(Player sender, Command command, String alias, String[] args) {
        return onTabComplete((CommandSender) sender, command, alias, args);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("brokenbedwars.admin")) return List.of();
        if (args.length == 1) return TYPES.stream()
                .filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT).replace('-', '_')))
                .sorted().toList();
        if (args.length == 2) return Bukkit.getOnlinePlayers().stream()
                .map(Player::getName)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT)))
                .sorted().toList();
        return List.of();
    }

    public void stopAll() {
        ModelEngineBridge bridge = plugin.getModelEngineBridge();
        for (ArmorStand stand : new ArrayList<>(spawnedBrokenEnds.values())) {
            if (stand.isValid()) {
                if (bridge != null) bridge.removeModel(stand, BROKEN_END_MODEL);
                stand.remove();
            }
        }
        spawnedBrokenEnds.clear();
    }
}
