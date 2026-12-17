package com.relaymann.brokenbedwars;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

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
        try (InputStream input = plugin.getResource("sound-lines.yml")) {
            if (input != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(input, StandardCharsets.UTF_8));
                sounds.setDefaults(defaults);
                sounds.options().copyDefaults(true);
                sounds.save(file);
            }
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not merge default voice-line settings: "
                    + exception.getMessage());
        }
        lastPlayed.clear();
    }

    public boolean play(Player player, String lineKey) {
        return playAt(player, player == null ? null : player.getLocation(), lineKey);
    }

    public boolean playAt(Player player, Location soundLocation, String lineKey) {
        ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
        if (player == null || !player.isOnline() || soundLocation == null
                || soundLocation.getWorld() == null || distributor == null
                || !distributor.isPackLoaded(player)) return false;
        String sound = getString("lines", lineKey, null);
        if (sound == null || sound.isBlank()) return false;

        long defaultCooldown = sounds.getLong("default-cooldown-ms", 15000L);
        long cooldownMillis = Math.max(0L, getLong("cooldowns", lineKey, defaultCooldown));
        String cooldownKey = player.getUniqueId() + ":" + lineKey;
        long now = System.currentTimeMillis();
        long previous = lastPlayed.getOrDefault(cooldownKey, 0L);
        if (now - previous < cooldownMillis) return false;

        float volume = (float) getDouble("volume", lineKey, 0.8);
        float pitch = (float) getDouble("pitch", lineKey, 1.0);
        if (!Float.isFinite(volume)) volume = 0.8f;
        if (!Float.isFinite(pitch)) pitch = 1.0f;
        try {
            player.playSound(soundLocation, sound, SoundCategory.VOICE,
                    Math.max(0.0f, Math.min(4.0f, volume)),
                    Math.max(0.5f, Math.min(2.0f, pitch)));
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Invalid sound configured for line '" + lineKey + "': " + sound);
            return false;
        }
        lastPlayed.put(cooldownKey, now);
        return true;
    }

    public boolean playCustom(Player player, String soundId, SoundCategory category,
                              float volume, float pitch) {
        if (player == null || !player.isOnline() || soundId == null || category == null) return false;
        ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
        if (distributor == null || !distributor.isPackLoaded(player)) return false;
        NamespacedKey key = NamespacedKey.fromString(soundId);
        if (key == null) {
            plugin.getLogger().warning("Invalid custom sound identifier: " + soundId);
            return false;
        }
        float safeVolume = Float.isFinite(volume) ? Math.max(0.0f, Math.min(4.0f, volume)) : 0.8f;
        float safePitch = Float.isFinite(pitch) ? Math.max(0.5f, Math.min(2.0f, pitch)) : 1.0f;
        player.playSound(player.getLocation(), key.toString(), category, safeVolume, safePitch);
        return true;
    }

    private Object getValue(String sectionName, String key) {
        ConfigurationSection section = sounds.getConfigurationSection(sectionName);
        if (section != null) {
            Map<String, Object> directValues = section.getValues(false);
            if (directValues.containsKey(key)) return directValues.get(key);
        }
        return sounds.get(sectionName + "." + key);
    }

    private String getString(String section, String key, String fallback) {
        Object value = getValue(section, key);
        return value instanceof String text ? text : fallback;
    }

    private long getLong(String section, String key, long fallback) {
        Object value = getValue(section, key);
        return value instanceof Number number ? number.longValue() : fallback;
    }

    private double getDouble(String section, String key, double fallback) {
        Object value = getValue(section, key);
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    public long getTimingTicks(String key, long fallback) {
        return getLong("timing", key, fallback);
    }

    public void forget(UUID playerId) {
        String prefix = playerId + ":";
        lastPlayed.keySet().removeIf(key -> key.startsWith(prefix));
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
