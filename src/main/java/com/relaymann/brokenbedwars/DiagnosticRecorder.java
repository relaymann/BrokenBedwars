package com.relaymann.brokenbedwars;

import com.ticxo.modelengine.api.ModelEngineAPI;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public final class DiagnosticRecorder extends Handler {
    private static final int MAX_ENTRIES = 200;
    private final BrokenBedWarsPlugin plugin;
    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private final Logger rootLogger;

    public DiagnosticRecorder(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        this.rootLogger = Logger.getLogger("");
        setLevel(Level.WARNING);
        rootLogger.addHandler(this);
    }

    @Override
    public synchronized void publish(LogRecord record) {
        if (record == null || !isLoggable(record)) return;
        String loggerName = record.getLoggerName() == null ? "unknown" : record.getLoggerName();
        StringBuilder line = new StringBuilder()
                .append(Instant.ofEpochMilli(record.getMillis()))
                .append(" [").append(record.getLevel().getName()).append("] ")
                .append(loggerName).append(": ")
                .append(new java.util.logging.SimpleFormatter().formatMessage(record));
        if (record.getThrown() != null) {
            StringWriter trace = new StringWriter();
            record.getThrown().printStackTrace(new PrintWriter(trace));
            line.append(System.lineSeparator()).append(trace);
        }
        entries.addLast(line.toString());
        while (entries.size() > MAX_ENTRIES) entries.removeFirst();
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
        rootLogger.removeHandler(this);
    }

    public synchronized Path createReport() throws IOException {
        Path report = plugin.getDataFolder().toPath().resolve("diagnostics-latest.txt");
        List<String> lines = new ArrayList<>();
        lines.add("BROKEN BEDWARS DIAGNOSTIC REPORT");
        lines.add("Generated: " + Instant.now());
        lines.add("Plugin: " + plugin.getDescription().getFullName());
        lines.add("Server: " + Bukkit.getVersion());
        lines.add("Bukkit: " + Bukkit.getBukkitVersion());
        lines.add("Java: " + System.getProperty("java.version"));
        lines.add("OS: " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")");
        lines.add("");
        lines.add("DEPENDENCIES");
        addPlugin(lines, "BedWars");
        addPlugin(lines, "packetevents");
        addPlugin(lines, "ModelEngine");
        lines.add("");
        lines.add("MODELENGINE");
        Plugin modelEngine = Bukkit.getPluginManager().getPlugin("ModelEngine");
        if (modelEngine == null || !modelEngine.isEnabled()) {
            lines.add("STATUS: ERROR - ModelEngine is missing or disabled.");
        } else {
            Path blueprints = modelEngine.getDataFolder().toPath().resolve("blueprints");
            lines.add("Blueprint directory: " + blueprints.toAbsolutePath());
            for (String modelId : List.of("null", "the_broken_end", "circuit")) {
                Path file = blueprints.resolve(modelId + ".bbmodel");
                lines.add(modelId + " file: " + (Files.isRegularFile(file)
                        ? "PRESENT (" + safeSize(file) + " bytes)" : "MISSING"));
                try {
                    lines.add(modelId + " registry: "
                            + (ModelEngineAPI.getBlueprint(modelId) == null ? "NOT REGISTERED" : "REGISTERED"));
                } catch (Throwable throwable) {
                    lines.add(modelId + " registry: ERROR - " + throwable);
                }
            }
        }
        lines.add("");
        lines.add("BEDWARS RUNTIME");
        lines.add("Lifecycle bridge: " + (plugin.getLifecycleBridge() == null ? "UNAVAILABLE" : "ACTIVE"));
        lines.add("Active matches: " + (plugin.getLifecycleBridge() == null
                ? "UNKNOWN" : plugin.getLifecycleBridge().getActiveMatchCount()));
        if (plugin.getLifecycleBridge() != null) {
            plugin.getLifecycleBridge().getPhaseOverview().forEach((arena, phase) ->
                    lines.add("Arena " + arena + ": " + phase));
        }
        lines.add("");
        lines.add("RESOURCE PACK");
        ResourcePackDistributor distributor = plugin.getResourcePackDistributor();
        if (distributor == null) {
            lines.add("STATUS: UNAVAILABLE");
        } else {
            lines.add("Publication: " + distributor.getGlobalStatus());
            lines.add("URL: " + valueOr(distributor.getPublishedUrl(), "none"));
            lines.add("SHA-1: " + valueOr(distributor.getPublishedHash(), "none"));
            lines.add("Last failure: " + valueOr(distributor.getLastFailure(), "none"));
        }
        lines.add("");
        lines.add("FALSE PLAYER APPARITIONS");
        lines.add("Enabled: " + plugin.getConfig().getBoolean("false-players.enabled", true));
        lines.add("Initial delay: " + plugin.getConfig().getLong("false-players.initial-delay-min-ticks", 160L)
                + "-" + plugin.getConfig().getLong("false-players.initial-delay-max-ticks", 300L) + " ticks");
        lines.add("Failed-spawn retry: " + plugin.getConfig().getLong("false-players.failed-spawn-retry-ticks", 100L) + " ticks");
        lines.add("");
        lines.add("CONFIGURATION");
        lines.add("Config file exists: " + Files.isRegularFile(plugin.getDataFolder().toPath().resolve("config.yml")));
        lines.add("Database initialized: " + (plugin.getStorage() != null));
        lines.add("");
        lines.add("RECENT WARNINGS AND ERRORS (last " + entries.size() + " captured; max " + MAX_ENTRIES + ")");
        if (entries.isEmpty()) lines.add("No WARNING or SEVERE log entries have been captured since startup.");
        else lines.addAll(entries);
        Files.write(report, lines, StandardCharsets.UTF_8);
        return report;
    }

    private static void addPlugin(List<String> lines, String name) {
        Plugin dependency = Bukkit.getPluginManager().getPlugin(name);
        if (dependency == null) {
            lines.add(name + ": MISSING");
        } else {
            lines.add(name + ": " + (dependency.isEnabled() ? "ENABLED" : "DISABLED")
                    + " (version " + dependency.getDescription().getVersion() + ")");
        }
    }

    private static long safeSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException ignored) {
            return -1L;
        }
    }

    private static String valueOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
