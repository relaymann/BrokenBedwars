package com.relaymann.brokenbedwars;

import org.bukkit.SoundCategory;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Data-driven playback for user-provided voice recordings. Sound identifiers
 * are declared in sound-lines.yml and resolved by the player's resource pack.
 */
public final class VoiceLineService {
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, Long> lastPlayed = new HashMap<>();
    private YamlConfiguration sounds;

    public VoiceLineService(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "sound-lines.yml");
        if (!file.exists()) plugin.saveResource("sound-lines.yml", false);
        sounds = YamlConfiguration.loadConfiguration(file);
        lastPlayed.clear();
    }

    public boolean play(Player player, String lineKey) {
        if (player == null || !player.isOnline()) return false;
        String sound = sounds.getString("lines." + lineKey);
        if (sound == null || sound.isBlank()) return false;

        long cooldownMillis = Math.max(0L,
                sounds.getLong("cooldowns." + lineKey, sounds.getLong("default-cooldown-ms", 15000L)));
        String cooldownKey = player.getUniqueId() + ":" + lineKey;
        long now = System.currentTimeMillis();
        long previous = lastPlayed.getOrDefault(cooldownKey, 0L);
        if (now - previous < cooldownMillis) return false;

        float volume = (float) sounds.getDouble("volume." + lineKey, 0.8);
        float pitch = (float) sounds.getDouble("pitch." + lineKey, 1.0);
        player.playSound(player.getLocation(), sound, SoundCategory.VOICE,
                Math.max(0.0f, Math.min(4.0f, volume)),
                Math.max(0.5f, Math.min(2.0f, pitch)));
        lastPlayed.put(cooldownKey, now);
        return true;
    }

    public void playToNearby(Player source, String lineKey, double radius) {
        if (source == null || !source.isOnline() || radius <= 0.0) return;
        double squaredRadius = radius * radius;
        for (Player listener : source.getWorld().getPlayers()) {
            if (listener.getLocation().distanceSquared(source.getLocation()) <= squaredRadius) {
                play(listener, lineKey);
            }
        }
    }
}
