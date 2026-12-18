package com.relaymann.brokenbedwars;

import java.util.concurrent.ThreadLocalRandom;

public final class PostMatchDirector {
    private final BrokenBedWarsPlugin plugin;

    public PostMatchDirector(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean shouldTriggerEnding(MatchProfile profile) {
        if (!plugin.getConfig().getBoolean("ending.enabled", true)) return false;

        double maximumWeight = 0.0;
        AnomalyPhase[] phases = AnomalyPhase.values();
        double[] weights = new double[phases.length];
        for (int i = 0; i < phases.length; i++) {
            double weight = plugin.getConfig().getDouble("phases." + phases[i].name().toLowerCase(), 0.0);
            if (!Double.isFinite(weight) || weight <= 0.0) continue;
            weights[i] = weight;
            maximumWeight = Math.max(maximumWeight, weight);
        }
        if (maximumWeight <= 0.0) return false;

        double scaledTotal = 0.0;
        double scaledBroken = 0.0;
        for (int i = 0; i < weights.length; i++) {
            double scaled = weights[i] / maximumWeight;
            scaledTotal += scaled;
            if (phases[i] == AnomalyPhase.BROKEN) scaledBroken = scaled;
        }
        if (scaledBroken <= 0.0 || scaledTotal <= 0.0) return false;

        double relativeRarity = plugin.getConfig().getDouble("ending.relative-rarity", 0.1);
        if (!Double.isFinite(relativeRarity)) relativeRarity = 0.1;
        relativeRarity = Math.max(0.0, Math.min(1.0, relativeRarity));
        double chance = (scaledBroken / scaledTotal) * relativeRarity;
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
        onMatchConcluded(profile, participants, false);
    }

    public void onMatchConcluded(MatchProfile profile, java.util.List<java.util.UUID> participants,
                                 boolean forceEnding) {
        if (forceEnding || shouldTriggerEnding(profile)) {
            plugin.getEndingPresentation().queue(profile, participants);
        }
    }
}
