package com.relaymann.brokenbedwars;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

public final class NullDialogueListener implements Listener {
    private static final Pattern WORD_SEPARATOR = Pattern.compile("[^\\p{L}\\p{N}_]+");
    private static final String[] CONDITION_WORDS = {
            "okay", "ok", "alright", "well", "health", "healthy", "hurt", "injured",
            "sick", "safe", "sane", "mental", "mind", "feel", "alive", "sanity",
            "insane", "crazy", "remember", "memory", "pain", "broken", "wrong",
            "scared", "afraid", "fear", "thought", "think", "head", "voice",
            "hearing", "sleep", "dream", "lost", "control", "self", "unwell",
            "disturbed", "traumatized", "trauma", "suicidal", "suffering"
    };

    private final BrokenBedWarsPlugin plugin;
    private final Map<UUID, Long> lastReplyAt = new HashMap<>();
    private final Map<UUID, Integer> nullMentionCounts = new HashMap<>();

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

    
    @EventHandler(priority = EventPriority.LOWEST)
    public void onShoutCommand(PlayerCommandPreprocessEvent event) {
        String raw = event.getMessage().trim();
        String[] parts = raw.split("\\s+", 2);
        if (parts.length < 2) return;
        String command = parts[0].substring(1).toLowerCase(Locale.ROOT);
        if (!command.equals("shout") && !command.endsWith(":shout")) return;
        String message = parts[1].toLowerCase(Locale.ROOT).trim();
        if (message.isEmpty()) return;
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> respond(player, message));
    }

    private void respond(Player player, String message) {
        if (!player.isOnline()) return;
        UUID playerId = player.getUniqueId();
        if (plugin.getLifecycleBridge() == null
                || !plugin.getLifecycleBridge().isPlayerInMatchWithNull(playerId)) {
            nullMentionCounts.remove(playerId);
            return;
        }

        String response = responseFor(playerId, message);
        if (response == null) return;

        long now = System.currentTimeMillis();
        long previous = lastReplyAt.getOrDefault(player.getUniqueId(), 0L);
        if (now - previous < 1500L) return;

        lastReplyAt.put(player.getUniqueId(), now);
        player.sendMessage(response);

        if (containsWord(message, "null")) {
            int mentions = nullMentionCounts.getOrDefault(playerId, 0);
            String voiceLine = switch (Math.min(mentions, 5)) {
                case 3 -> "you_shouldnt_remember";
                case 4 -> "its_listening";
                case 5 -> "you_know_too_much";
                default -> null;
            };
            if (voiceLine != null) {
                plugin.getVoiceLineService().play(player, "null." + voiceLine);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        lastReplyAt.remove(playerId);
        nullMentionCounts.remove(playerId);
        plugin.getVoiceLineService().forget(playerId);
    }

    public void resetMentions(Iterable<Player> participants) {
        for (Player player : participants) {
            if (player == null) continue;
            UUID playerId = player.getUniqueId();
            nullMentionCounts.remove(playerId);
            lastReplyAt.remove(playerId);
        }
    }

    private String responseFor(UUID playerId, String message) {
        if (containsPhrase(message, "fuck you")) return "Watch your tongue.";
        if (containsWord(message, "xxram2diexx")) return "...";
        if (containsWord(message, "0nullvoid0")
                || containsWord(message, "mobismissingid")) {
            return "Stop digging in what you shouldn't know.";
        }
        if (containsWord(message, "null")) {
            int mentions = nullMentionCounts.merge(playerId, 1, Integer::sum);
            return switch (Math.min(mentions, 5)) {
                case 1 -> "...";
                case 2 -> "Why do you keep saying my name?";
                case 3 -> "I can hear you.";
                case 4 -> "Stop saying my name.";
                default -> "You already know I'm here.";
            };
        }
        if (containsWord(message, "hello")) return "[REDACTED]";
        if (containsAnyWord(message, CONDITION_WORDS)
                || containsPhrase(message, "how are you")
                || containsPhrase(message, "what happened to you")
                || containsPhrase(message, "what is wrong with you")
                || containsPhrase(message, "are you okay")
                || containsPhrase(message, "are you ok")
                || containsPhrase(message, "are you alright")
                || containsPhrase(message, "are you all right")) {
            return "No.";
        }
        return null;
    }

    private static boolean containsWord(String message, String word) {
        for (String token : WORD_SEPARATOR.split(message)) {
            if (token.equals(word)) return true;
        }
        return false;
    }

    private static boolean containsAnyWord(String message, String... words) {
        for (String word : words) {
            if (containsWord(message, word)) return true;
        }
        return false;
    }

    private static boolean containsPhrase(String message, String phrase) {
        return message.contains(phrase);
    }
}
