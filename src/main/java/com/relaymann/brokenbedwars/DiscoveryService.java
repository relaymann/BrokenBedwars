package com.relaymann.brokenbedwars;

import org.bukkit.entity.Player;

public final class DiscoveryService {
    private final BrokenBedWarsPlugin plugin;

    public DiscoveryService(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean record(Player player, String discoveryKey) {
        if (player == null || discoveryKey == null || discoveryKey.isBlank()) return false;
        boolean personalNew = plugin.getStorage().recordPlayerDiscovery(player.getUniqueId(), discoveryKey);
        boolean serverNew = plugin.getStorage().recordServerDiscovery(discoveryKey);
        if (personalNew) {
            plugin.getStorage().addWorldInstability(
                    plugin.getConfig().getDouble("world-instability.discovery-increase", 0.01));
        }
        return personalNew || serverNew;
    }
}
