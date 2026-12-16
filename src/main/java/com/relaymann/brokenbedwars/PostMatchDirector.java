package com.relaymann.brokenbedwars;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Separates the post-match anomaly roll from match-start phase selection.
 * The actual player presentation is intentionally delegated to the audience
 * and presentation layers so it cannot interfere with BedWars result handling.
 */
public final class PostMatchDirector {
    private final BrokenBedWarsPlugin plugin;

    public PostMatchDirector(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean shouldTriggerEnding(MatchProfile profile) {
        if (!plugin.getConfig().getBoolean("ending.enabled", true)) return false;

        double normal = plugin.getConfig().getDouble("phases.normal", 0.0);
        double unusual = plugin.getConfig().getDouble("phases.unusual", 0.0);
        double disturbed = plugin.getConfig().getDouble("phases.disturbed", 0.0);
        double corrupted = plugin.getConfig().getDouble("phases.corrupted", 0.0);
        double broken = plugin.getConfig().getDouble("phases.broken", 0.0);
        double total = normal + unusual + disturbed + corrupted + broken;
        if (total <= 0.0 || broken <= 0.0) return false;

        double relativeRarity = plugin.getConfig().getDouble("ending.relative-rarity", 0.1);
        double chance = Math.max(0.0, Math.min(1.0, (broken / total) * relativeRarity));
        double uptime = plugin.getUptimeMultiplier();
        double instability = plugin.getStorage().getWorldInstability();
        double historyFactor = 1.0 + (instability / (instability + 1.0)) * 0.5;
        chance = Math.min(1.0, chance * uptime * historyFactor);

        return ThreadLocalRandom.current().nextDouble() < chance;
    }

    public void onMatchConcluded(Object game, MatchProfile profile) {
        if (shouldTriggerEnding(profile)) {
            plugin.getEndingPresentation().queue(game, profile);
        }
    }

    public void onMatchConcluded(MatchProfile profile, java.util.List<java.util.UUID> participants) {
        if (shouldTriggerEnding(profile)) {
            plugin.getEndingPresentation().queue(profile, participants);
        }
    }
}
