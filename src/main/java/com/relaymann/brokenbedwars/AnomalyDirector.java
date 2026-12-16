package com.relaymann.brokenbedwars;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public final class AnomalyDirector {
    private final BrokenBedWarsPlugin plugin;

    public AnomalyDirector(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public MatchProfile createMatchProfile(String matchId) {
        return MatchProfile.create(matchId, selectPhase());
    }

    public AnomalyPhase selectPhase() {
        Map<AnomalyPhase, Double> weights = new EnumMap<>(AnomalyPhase.class);
        double uptime = plugin.getUptimeMultiplier();
        double instability = plugin.getStorage().getWorldInstability();
        double historyFactor = 1.0 + (instability / (instability + 1.0)) * 0.5;
        double maximumWeight = 0.0;

        for (AnomalyPhase phase : AnomalyPhase.values()) {
            double base = plugin.getConfig().getDouble("phases." + phase.name().toLowerCase(), 0.0);
            if (!Double.isFinite(base) || base <= 0.0) continue;
            double adjusted = phase == AnomalyPhase.NORMAL ? base
                    : base * uptime * historyFactor;
            if (Double.isFinite(adjusted) && adjusted > 0.0) {
                weights.put(phase, adjusted);
                maximumWeight = Math.max(maximumWeight, adjusted);
            }
        }

        if (maximumWeight <= 0.0) return AnomalyPhase.NORMAL;
        double scale = maximumWeight;
        double total = weights.values().stream().mapToDouble(weight -> weight / scale).sum();
        if (!Double.isFinite(total) || total <= 0.0) return AnomalyPhase.NORMAL;
        double selected = ThreadLocalRandom.current().nextDouble(total);
        for (Map.Entry<AnomalyPhase, Double> entry : weights.entrySet()) {
            selected -= entry.getValue() / scale;
            if (selected <= 0.0) return entry.getKey();
        }
        return AnomalyPhase.NORMAL;
    }
}
