package com.relaymann.brokenbedwars;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class NullDialogueListener implements Listener {
    private final BrokenBedWarsPlugin plugin;
    private final Map<UUID, Long> lastReplyAt = new HashMap<>();

    public NullDialogueListener(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        String message = PlainTextComponentSerializer.plainText().serialize(event.message())
                .toLowerCase(Locale.ROOT).trim();
        if (message.isEmpty()) return;
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> respond(player, message));
    }

    private void respond(Player player, String message) {
        if (!player.isOnline() || plugin.getLifecycleBridge() == null
                || !plugin.getLifecycleBridge().isPlayerInBrokenMatch(player.getUniqueId())) return;

        long now = System.currentTimeMillis();
        long previous = lastReplyAt.getOrDefault(player.getUniqueId(), 0L);
        if (now - previous < 1500L) return;

        String response = responseFor(message);
        if (response == null) return;

        lastReplyAt.put(player.getUniqueId(), now);
        player.sendMessage(response);
    }

    private static String responseFor(String message) {
        if (containsWord(message, "hello") || containsPhrase(message, "hi null")) {
            return "[REDACTED]";
        }
        if (containsPhrase(message, "are you okay") || containsPhrase(message, "are you ok")
                || containsPhrase(message, "how is your health")
                || containsPhrase(message, "are you healthy")
                || containsPhrase(message, "are you hurt")
                || containsPhrase(message, "are you injured")
                || containsPhrase(message, "are you sick")
                || containsPhrase(message, "are you safe")
                || containsPhrase(message, "are you sane")
                || containsPhrase(message, "is your mind")
                || containsPhrase(message, "your mental state")
                || containsPhrase(message, "your health")
                || containsPhrase(message, "your mind")
                || containsPhrase(message, "how do you feel")) {
            return "No.";
        }
        if (containsWord(message, "null")) {
            return "Help me.";
        }
        return null;
    }

    private static boolean containsWord(String message, String word) {
        return java.util.regex.Pattern.compile("(?<![\\\\p{L}\\\\p{N}_])"
                + java.util.regex.Pattern.quote(word)
                + "(?![\\\\p{L}\\\\p{N}_])").matcher(message).find();
    }

    private static boolean containsPhrase(String message, String phrase) {
        return message.contains(phrase);
    }
}
