package com.relaymann.brokenbedwars;

import net.kyori.adventure.text.Component;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public final class ResourcePackDistributor implements Listener {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final String DEFAULT_UPLOAD_ENDPOINT = "https://mcpacks.dev/api/v1/packs";
    private static final long RESCAN_INTERVAL_TICKS = 1200L;
    private static final List<String> REQUIRED_CUSTOM_SOUND_FILES = List.of(
            "assets/brokenbedwars/sounds/voice/help_me.ogg",
            "assets/brokenbedwars/sounds/voice/i_can_see_you.ogg",
            "assets/brokenbedwars/sounds/voice/you_shouldnt_be_here.ogg",
            "assets/brokenbedwars/sounds/voice/hello.ogg",
            "assets/brokenbedwars/sounds/voice/are_you_there.ogg",
            "assets/brokenbedwars/sounds/voice/can_you_hear_me.ogg",
            "assets/brokenbedwars/sounds/voice/why_are_you_still_playing.ogg",
            "assets/brokenbedwars/sounds/voice/stop.ogg",
            "assets/brokenbedwars/sounds/voice/its_not_over.ogg",
            "assets/brokenbedwars/sounds/voice/dont_turn_around.ogg",
            "assets/brokenbedwars/sounds/hoggstrom_corrupted.ogg",
            "assets/brokenbedwars/sounds/minecraft_corrupted.ogg");
    private static final Pattern JSON_STRING = Pattern.compile("\"([a-zA-Z0-9_]+)\"\\s*:\\s*\"([^\"]*)\"");
    private final BrokenBedWarsPlugin plugin;
    private final Path pluginDirectory;
    private final Path pluginsDirectory;
    private final Path customPacksDirectory;
    private final Path outputDirectory;
    private final Path outputZip;
    private final Path stateFile;
    private final ExecutorService worker;
    private final HttpClient httpClient;
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private final AtomicBoolean forceRefreshRequested = new AtomicBoolean();
    private final Map<UUID, Integer> retryCounts = new HashMap<>();
    private final Map<UUID, String> lastSentHashes = new HashMap<>();
    private final Set<UUID> loadedPlayers = new HashSet<>();
    private final Map<UUID, String> playerPackStatuses = new HashMap<>();
    private volatile PublishedPack publishedPack;
    private volatile String lastFingerprint = "";
    private volatile long lastHostVerificationMillis;
    private volatile boolean stopped;
    private volatile String lastFailure = "No upload attempt has completed yet.";
    private BukkitTask rescanTask;

    public ResourcePackDistributor(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
        this.pluginDirectory = plugin.getDataFolder().toPath();
        this.pluginsDirectory = pluginDirectory.getParent();
        this.customPacksDirectory = pluginDirectory.resolve("packs");
        this.outputDirectory = pluginDirectory.resolve("merged-resource-pack");
        this.outputZip = pluginDirectory.resolve("merged-resource-pack.zip");
        this.stateFile = pluginDirectory.resolve("resource-pack-host.properties");
        this.worker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "BrokenBedWars-ResourcePack");
            thread.setDaemon(true);
            return thread;
        });
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    public void start() {
        if (!plugin.getConfig().getBoolean("resource-packs.enabled", true)) return;
        try {
            Files.createDirectories(customPacksDirectory);
            Files.createDirectories(pluginDirectory);
        } catch (IOException exception) {
            plugin.getLogger().severe("Could not initialize resource-pack storage: " + exception.getMessage());
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info("Resource-pack delivery is enabled. Initial pack build starts shortly.");
        rescanTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshIfChanged, 160L,
                Math.max(100L, Math.min(200L,
                        plugin.getConfig().getLong("resource-packs.rescan-interval-ticks", 200L))));
    }

    private void refreshIfChanged() {
        if (stopped || !refreshing.compareAndSet(false, true)) return;
        worker.execute(() -> {
            boolean forceResend = forceRefreshRequested.getAndSet(false);
            if (forceResend) lastFingerprint = "";
            try {
                List<PackSource> sources = discoverSources();
                plugin.getLogger().info("Resource-pack scan found " + sources.size()
                        + " source(s): " + sources.stream().map(PackSource::label).toList());
                String fingerprint = fingerprint(sources);
                if (!forceResend && fingerprint.equals(lastFingerprint)) {
                    long now = System.currentTimeMillis();
                    if (now - lastHostVerificationMillis < Duration.ofHours(6).toMillis()) return;
                    PublishedPack current = publishedPack;
                    if (current != null && isRemotePackValid(current)) {
                        lastHostVerificationMillis = now;
                        return;
                    }
                }

                int copied = buildMergedPack(sources);
                if (copied == 0) {
                    lastFailure = "The pack builder found no files to publish.";
                    plugin.getLogger().severe(lastFailure);
                    return;
                }

                long size = Files.size(outputZip);
                if (size > 250L * 1024L * 1024L) {
                    plugin.getLogger().severe("The merged resource pack exceeds the remote host's 250 MB upload limit.");
                    return;
                }

                String sha1 = sha1(outputZip);
                PublishedPack hosted = publish(outputZip, sha1);
                if (hosted == null) return;

                saveState(hosted);
                lastFingerprint = fingerprint;
                PublishedPack previous = publishedPack;
                publishedPack = hosted;
                lastHostVerificationMillis = System.currentTimeMillis();
                lastFailure = null;

                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (stopped || !plugin.isEnabled()) return;
                    if (forceResend || previous == null || !previous.sha1.equals(hosted.sha1)) {
                        for (Player player : Bukkit.getOnlinePlayers()) send(player, hosted, true);
                    }
                    plugin.getLogger().info("Published merged resource pack " + hosted.id
                            + " (" + copied + " files, " + size + " bytes). Delivery URL: " + hosted.url);
                });
            } catch (Exception exception) {
                lastFailure = exception.getClass().getSimpleName() + ": " + exception.getMessage();
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "Could not build or publish the merged resource pack: " + lastFailure, exception);
            } finally {
                refreshing.set(false);
                if (!stopped && forceRefreshRequested.get()) {
                    Bukkit.getScheduler().runTask(plugin, this::refreshIfChanged);
                }
            }
        });
    }

    private List<PackSource> discoverSources() throws IOException {
        List<PackSource> sources = new ArrayList<>();
        Set<Path> added = new LinkedHashSet<>();

        Path ownJar = pluginJarOrClassesDirectory();

        List<Path> pluginFolders;
        try (Stream<Path> folders = Files.list(pluginsDirectory)) {
            pluginFolders = folders.filter(Files::isDirectory)
                    .filter(path -> !path.toAbsolutePath().normalize()
                            .equals(pluginDirectory.toAbsolutePath().normalize()))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString(),
                            String.CASE_INSENSITIVE_ORDER)).toList();
        }

        for (Path folder : pluginFolders) {
            if (folder.getFileName().toString().equalsIgnoreCase("ModelEngine")) continue;
            collectPluginSources(folder, sources, added);
        }

        try (Stream<Path> entries = Files.list(pluginsDirectory)) {
            for (Path entry : entries.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))
                    .sorted().toList()) {
                if (ownJar != null && entry.toAbsolutePath().normalize().equals(ownJar)) continue;
                if (jarHasRootPack(entry)) {
                    addSource(sources, added, entry, SourceType.JAR_ROOT,
                            entry.getFileName().toString());
                } else if (jarHasBundledPack(entry)) {
                    addSource(sources, added, entry, SourceType.BUNDLED,
                            entry.getFileName().toString());
                }
            }
        }

        Path modelEngine = pluginsDirectory.resolve("ModelEngine");
        if (Files.isDirectory(modelEngine)) {
            Path modelZip = modelEngine.resolve("resource pack.zip");
            if (Files.isRegularFile(modelZip)) {
                addSource(sources, added, modelZip, SourceType.ZIP, "ModelEngine");
            } else {
                addSource(sources, added, modelEngine.resolve("resource pack"),
                        SourceType.DIRECTORY, "ModelEngine");
            }
        }

        if (ownJar != null) addSource(sources, added, ownJar, SourceType.BUNDLED, "BrokenBedWars");

        Path customPacks = customPacksDirectory;
        if (Files.isDirectory(customPacks)) {
            try (Stream<Path> entries = Files.list(customPacks)) {
                for (Path entry : entries.sorted().toList()) {
                    if (Files.isDirectory(entry) && Files.isRegularFile(entry.resolve("pack.mcmeta"))) {
                        addSource(sources, added, entry, SourceType.DIRECTORY, "BrokenBedWars packs");
                    } else if (Files.isRegularFile(entry) && entry.getFileName().toString()
                            .toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                        if (zipHasPackMetadata(entry)) {
                            addSource(sources, added, entry, SourceType.ZIP, "BrokenBedWars packs");
                        }
                    }
                }
            }
        }
        return sources;
    }

    private void collectPluginSources(Path folder, List<PackSource> sources, Set<Path> added)
            throws IOException {
        String[] directoryNames = {"resource pack", "resource-pack", "resourcepack"};
        for (String name : directoryNames) {
            Path candidate = folder.resolve(name);
            if (Files.isDirectory(candidate)) {
                addSource(sources, added, candidate, SourceType.DIRECTORY,
                        folder.getFileName().toString());
            }
        }

        String[] zipNames = {
                "resource pack.zip", "resource-pack.zip", "resourcepack.zip",
                "pack.zip", "pack/pack.zip", "output/generated.zip", "output/pack.zip",
                "build.zip", "generated.zip"
        };
        for (String name : zipNames) {
            Path candidate = folder.resolve(name);
            if (Files.isRegularFile(candidate) && (name.toLowerCase(java.util.Locale.ROOT).contains("pack")
                    || zipHasPackMetadata(candidate))) {
                addSource(sources, added, candidate, SourceType.ZIP,
                        folder.getFileName().toString());
            }
        }

        try (Stream<Path> paths = Files.walk(folder, 3)) {
            for (Path candidate : paths.sorted().toList()) {
                if (candidate.equals(folder)) continue;
                if (Files.isDirectory(candidate)
                        && Files.isRegularFile(candidate.resolve("pack.mcmeta"))) {
                    addSource(sources, added, candidate, SourceType.DIRECTORY,
                            folder.getFileName().toString());
                } else if (Files.isRegularFile(candidate)
                        && candidate.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")
                        && (candidate.getFileName().toString().toLowerCase(java.util.Locale.ROOT).contains("pack")
                        || zipHasPackMetadata(candidate))) {
                    addSource(sources, added, candidate, SourceType.ZIP,
                            folder.getFileName().toString());
                }
            }
        }
    }

    private void addSource(List<PackSource> sources, Set<Path> added, Path source,
                           SourceType type, String label) throws IOException {
        Path normalized = source.toAbsolutePath().normalize();
        if (!Files.exists(normalized) || !added.add(normalized)) return;
        if (type == SourceType.DIRECTORY && !Files.isDirectory(normalized)) return;
        if (type == SourceType.ZIP && !Files.isRegularFile(normalized)) return;
        if (type == SourceType.BUNDLED && !Files.exists(normalized)) return;
        sources.add(new PackSource(normalized, type, label));
    }

    private boolean zipHasPackMetadata(Path zipPath) {
        try (ZipFile zip = new ZipFile(zipPath.toFile())) {
            return zip.getEntry("pack.mcmeta") != null;
        } catch (IOException exception) {
            return false;
        }
    }

    private boolean jarHasRootPack(Path jarPath) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            return jar.getJarEntry("pack.mcmeta") != null;
        } catch (IOException exception) {
            return false;
        }
    }

    private boolean jarHasBundledPack(Path jarPath) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            return jar.getJarEntry("resource-pack/pack.mcmeta") != null;
        } catch (IOException exception) {
            return false;
        }
    }

    private Path pluginJarOrClassesDirectory() {
        try {
            return Path.of(plugin.getClass().getProtectionDomain().getCodeSource()
                    .getLocation().toURI()).toAbsolutePath().normalize();
        } catch (Exception exception) {
            return null;
        }
    }

    private String fingerprint(List<PackSource> sources) throws IOException {
        StringBuilder value = new StringBuilder();
        for (PackSource source : sources) {
            value.append(source.path).append('|').append(source.type).append('|');
            if (source.type == SourceType.DIRECTORY) {
                try (Stream<Path> files = Files.walk(source.path)) {
                    for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                        value.append(source.path.relativize(file)).append(':')
                                .append(Files.size(file)).append(':')
                                .append(Files.getLastModifiedTime(file).toMillis()).append(';');
                    }
                }
            } else if (source.type == SourceType.BUNDLED && Files.isDirectory(source.path)) {
                Path bundled = source.path.resolve("resource-pack");
                if (Files.isDirectory(bundled)) {
                    try (Stream<Path> files = Files.walk(bundled)) {
                        for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                            value.append(bundled.relativize(file)).append(':')
                                    .append(Files.size(file)).append(':')
                                    .append(Files.getLastModifiedTime(file).toMillis()).append(';');
                        }
                    }
                }
            } else if (source.type == SourceType.BUNDLED) {
                value.append(Files.size(source.path)).append(':')
                        .append(Files.getLastModifiedTime(source.path).toMillis());
            } else {
                value.append(Files.size(source.path)).append(':')
                        .append(Files.getLastModifiedTime(source.path).toMillis());
            }
        }
        return sha1(value.toString().getBytes(StandardCharsets.UTF_8));
    }

    private int buildMergedPack(List<PackSource> sources) throws IOException {
        deleteTree(outputDirectory);
        Files.createDirectories(outputDirectory);
        int copied = 0;
        for (PackSource source : sources) {
            copied += switch (source.type) {
                case BUNDLED -> copyBundled(source.path, outputDirectory);
                case JAR_ROOT -> copyJarRoot(source.path, outputDirectory);
                case DIRECTORY -> copyDirectory(source.path, outputDirectory);
                case ZIP -> copyZip(source.path, outputDirectory);
            };
        }

        List<String> missingSounds = new ArrayList<>();
        for (String relative : REQUIRED_CUSTOM_SOUND_FILES) {
            Path soundFile = outputDirectory.resolve(relative);
            if (!Files.isRegularFile(soundFile) || Files.size(soundFile) == 0L) {
                missingSounds.add(relative);
            }
        }
        if (!missingSounds.isEmpty()) {
            throw new IOException("The merged resource pack is missing required Broken BedWars audio files: "
                    + String.join(", ", missingSounds));
        }

        int normalizedShaders = normalizeShaderImports();
        validateCustomSoundManifest();
        if (normalizedShaders > 0) {
            plugin.getLogger().info("Normalized 26.3 shader include directive(s) for Minecraft 26.2 in "
                    + normalizedShaders + " merged shader file(s).");
        }

        int format = Math.max(1, plugin.getConfig().getInt("resource-packs.pack-format", 88));
        String description = plugin.getConfig().getString("resource-packs.description",
                "Broken BedWars resources");
        String safeDescription = description == null ? "Broken BedWars resources"
                : description.replace("\\", "\\\\").replace("\"", "\\\"");
        String metadata = "{\"pack\":{\"description\":\"" + safeDescription
                + "\",\"min_format\":[" + format + ",0],\"max_format\":" + format + "}}\n";
        Files.writeString(outputDirectory.resolve("pack.mcmeta"), metadata, StandardCharsets.UTF_8);
        zipDirectory(outputDirectory, outputZip);
        return copied;
    }

    private int normalizeShaderImports() throws IOException {
        Path assets = outputDirectory.resolve("assets");
        if (!Files.isDirectory(assets)) return 0;
        int changedFiles = 0;
        try (Stream<Path> files = Files.walk(assets)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String relative = outputDirectory.relativize(file).toString().replace('\\', '/');
                if (!isShaderSource(relative)) continue;
                String shader = Files.readString(file, StandardCharsets.UTF_8);
                String compatible = java.util.regex.Pattern
                        .compile("(?m)^([\\\\t ]*)#include(?=[\\\\t ])")
                        .matcher(shader)
                        .replaceAll("$1#moj_import");
                if (!compatible.equals(shader)) {
                    Files.writeString(file, compatible, StandardCharsets.UTF_8);
                    changedFiles++;
                }
            }
        }
        return changedFiles;
    }

    private void validateCustomSoundManifest() throws IOException {
        Path manifest = outputDirectory.resolve("assets/brokenbedwars/sounds.json");
        if (!Files.isRegularFile(manifest)) {
            throw new IOException("Broken BedWars sounds.json is missing from the merged resource pack.");
        }
        JsonObject events;
        try {
            JsonElement parsed = JsonParser.parseString(Files.readString(manifest, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                throw new IOException("Broken BedWars sounds.json must contain a JSON object.");
            }
            events = parsed.getAsJsonObject();
        } catch (com.google.gson.JsonParseException exception) {
            throw new IOException("Broken BedWars sounds.json is invalid JSON.", exception);
        }

        List<String> invalidReferences = new ArrayList<>();
        for (Map.Entry<String, JsonElement> event : events.entrySet()) {
            if (!event.getValue().isJsonObject()) continue;
            JsonArray sounds = event.getValue().getAsJsonObject().getAsJsonArray("sounds");
            if (sounds == null) continue;
            for (JsonElement sound : sounds) {
                if (!sound.isJsonObject()) continue;
                JsonElement nameElement = sound.getAsJsonObject().get("name");
                if (nameElement == null || !nameElement.isJsonPrimitive()) continue;
                String name = nameElement.getAsString();
                if (name.startsWith("minecraft:")) continue;
                if (!name.startsWith("brokenbedwars:")) {
                    invalidReferences.add(event.getKey() + " -> " + name
                            + " (custom sounds must use the brokenbedwars namespace)");
                    continue;
                }
                String soundPath = name.substring("brokenbedwars:".length());
                Path audioFile = outputDirectory.resolve("assets/brokenbedwars/sounds/"
                        + soundPath + ".ogg").normalize();
                if (!audioFile.startsWith(outputDirectory)
                        || !Files.isRegularFile(audioFile) || Files.size(audioFile) == 0L) {
                    invalidReferences.add(event.getKey() + " -> " + name
                            + " (matching OGG file is missing)");
                }
            }
        }
        if (!invalidReferences.isEmpty()) {
            throw new IOException("Broken BedWars sound manifest validation failed: "
                    + String.join("; ", invalidReferences));
        }
    }

    private int copyJarRoot(Path source, Path destination) throws IOException {
        int copied = 0;
        try (JarFile jar = new JarFile(source.toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || name.equalsIgnoreCase("pack.mcmeta")) continue;
                if (!name.startsWith("assets/") && !name.startsWith("overlays/")
                        && !name.equalsIgnoreCase("pack.png")) continue;
                copied += copyEntry(jar.getInputStream(entry), name, destination);
            }
        }
        return copied;
    }

    private int copyBundled(Path source, Path destination) throws IOException {
        if (Files.isDirectory(source)) {
            return copyDirectory(source.resolve("resource-pack"), destination);
        }
        int copied = 0;
        try (JarFile jar = new JarFile(source.toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith("resource-pack/")) continue;
                String relative = entry.getName().substring("resource-pack/".length());
                if (relative.equals("voice-lines.zip")) {
                    copied += copyBundledVoiceArchive(jar.getInputStream(entry), destination);
                } else {
                    copied += copyEntry(jar.getInputStream(entry), relative, destination);
                }
            }
        }
        return copied;
    }

    private int copyDirectory(Path source, Path destination) throws IOException {
        if (!Files.isDirectory(source)) return 0;
        int copied = 0;
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                if (Files.isSymbolicLink(file)) continue;
                String relative = source.relativize(file).toString().replace('\\', '/');
                if (relative.equalsIgnoreCase("pack.mcmeta")) continue;
                if (safeTarget(destination, relative) == null) continue;
                try (InputStream input = Files.newInputStream(file)) {
                    copied += copyEntry(input, relative, destination);
                }
            }
        }
        return copied;
    }

    private int copyZip(Path source, Path destination) throws IOException {
        int copied = 0;
        try (ZipFile zip = new ZipFile(source.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || entry.getName().equalsIgnoreCase("pack.mcmeta")) continue;
                copied += copyEntry(zip.getInputStream(entry), entry.getName(), destination);
            }
        }
        return copied;
    }

    private int copyBundledVoiceArchive(InputStream input, Path destination) throws IOException {
        int copied = 0;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (!entry.isDirectory()
                        && name.startsWith("assets/brokenbedwars/sounds/voice/")
                        && name.toLowerCase(java.util.Locale.ROOT).endsWith(".ogg")) {
                    byte[] bytes = zip.readAllBytes();
                    copied += copyEntry(new ByteArrayInputStream(bytes), name, destination);
                }
                zip.closeEntry();
            }
        }
        return copied;
    }

    private int copyEntry(InputStream input, String relative, Path destination) throws IOException {
        try (InputStream stream = input) {
            if (relative.equalsIgnoreCase("pack.mcmeta")) return 0;
            if (isMinecraftCoreShader(relative)) {
                plugin.getLogger().fine("Skipped third-party Minecraft core shader override for 26.2 compatibility: "
                        + relative);
                return 0;
            }
            Path target = safeTarget(destination, relative);
            if (target == null) return 0;
            Files.createDirectories(target.getParent());
            if (isShaderSource(relative)) {
                String shader = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                String compatible = java.util.regex.Pattern
                        .compile("(?m)^([\\t ]*)#include(?=[\\t ])")
                        .matcher(shader)
                        .replaceAll("$1#moj_import");
                if (!compatible.equals(shader)) {
                    plugin.getLogger().info("Converted 26.3 shader include syntax to 26.2 imports in "
                            + relative);
                }
                Files.writeString(target, compatible, StandardCharsets.UTF_8);
            } else if (relative.toLowerCase(java.util.Locale.ROOT).endsWith(".json")
                    && Files.isRegularFile(target)) {
                byte[] incoming = stream.readAllBytes();
                try {
                    JsonElement existingJson = JsonParser.parseString(
                            Files.readString(target, StandardCharsets.UTF_8));
                    JsonElement incomingJson = JsonParser.parseString(
                            new String(incoming, StandardCharsets.UTF_8));
                    JsonElement merged = mergeJson(existingJson, incomingJson);
                    Files.writeString(target, JSON.toJson(merged), StandardCharsets.UTF_8);
                } catch (com.google.gson.JsonParseException exception) {
                    plugin.getLogger().warning("Could not merge JSON resource '" + relative
                            + "' from a resource pack; using the later pack's file.");
                    Files.write(target, incoming);
                }
            } else {
                Files.copy(stream, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return 1;
        }
    }

    private static boolean isMinecraftCoreShader(String relative) {
        String normalized = relative.replace('\\\\', '/').toLowerCase(java.util.Locale.ROOT);
        return normalized.startsWith("assets/minecraft/shaders/core/");
    }

    private static boolean isShaderSource(String relative) {
        String normalized = relative.replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
        if (!normalized.startsWith("assets/") || !normalized.contains("/shaders/")) return false;
        return normalized.endsWith(".vsh") || normalized.endsWith(".fsh")
                || normalized.endsWith(".glsl");
    }

    private static JsonElement mergeJson(JsonElement existing, JsonElement incoming) {
        if (existing.isJsonObject() && incoming.isJsonObject()) {
            JsonObject result = existing.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : incoming.getAsJsonObject().entrySet()) {
                String key = entry.getKey();
                JsonElement value = entry.getValue();
                result.add(key, result.has(key) ? mergeJson(result.get(key), value) : value.deepCopy());
            }
            return result;
        }
        if (existing.isJsonArray() && incoming.isJsonArray()) {
            JsonArray result = existing.getAsJsonArray();
            for (JsonElement value : incoming.getAsJsonArray()) {
                if (!result.contains(value)) result.add(value.deepCopy());
            }
            return result;
        }
        return incoming.deepCopy();
    }

    private Path safeTarget(Path destination, String relative) {
        try {
            Path parsed = Path.of(relative).normalize();
            if (parsed.isAbsolute() || parsed.startsWith("..")) return null;
            Path target = destination.resolve(parsed).normalize();
            return target.startsWith(destination) ? target : null;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private void zipDirectory(Path directory, Path zipPath) throws IOException {
        Files.createDirectories(zipPath.getParent());
        Path temporary = zipPath.resolveSibling(zipPath.getFileName() + ".tmp");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary));
             Stream<Path> files = Files.walk(directory)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                String relative = directory.relativize(file).toString().replace('\\', '/');
                zip.putNextEntry(new ZipEntry(relative));
                Files.copy(file, zip);
                zip.closeEntry();
            }
        }
        Files.move(temporary, zipPath, StandardCopyOption.REPLACE_EXISTING);
    }

    private PublishedPack publish(Path zipPath, String sha1) throws IOException, InterruptedException {
        PublishedPack cached = loadSavedPack();
        if (cached != null && cached.sha1.equals(sha1) && isRemotePackValid(cached)) {
            return cached;
        }

        String endpoint = plugin.getConfig().getString("resource-packs.upload-endpoint",
                DEFAULT_UPLOAD_ENDPOINT);
        if (endpoint == null || endpoint.isBlank()) endpoint = DEFAULT_UPLOAD_ENDPOINT;
        String boundary = "----BrokenBedWars" + UUID.randomUUID().toString().replace("-", "");
        byte[] header = ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"broken-bedwars.zip\"\r\n"
                + "Content-Type: application/zip\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] footer = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofByteArray(header),
                HttpRequest.BodyPublishers.ofFile(zipPath),
                HttpRequest.BodyPublishers.ofByteArray(footer));
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMinutes(3))
                .header("Accept", "application/json")
                .header("User-Agent", "BrokenBedWars/0.1.0")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(body)
                .build();
        HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 201 && response.statusCode() != 200) {
            throw new IOException("Resource-pack host returned HTTP " + response.statusCode()
                    + ": " + response.body());
        }

        JsonObject data = responseData(response.body());
        String uuidValue = stringField(data, "uuid");
        String downloadUrl = stringField(data, "download_url");
        String remoteSha1 = stringField(data, "sha1");
        if (uuidValue == null || downloadUrl == null || remoteSha1 == null
                || !downloadUrl.startsWith("https://")
                || !remoteSha1.equalsIgnoreCase(sha1)) {
            throw new IOException("Resource-pack host returned an incomplete, insecure, or mismatched response: "
                    + response.body());
        }
        return new PublishedPack(UUID.fromString(uuidValue), downloadUrl, sha1);
    }

    private boolean isRemotePackValid(PublishedPack pack) {
        try {
            String endpoint = plugin.getConfig().getString("resource-packs.upload-endpoint",
                    DEFAULT_UPLOAD_ENDPOINT);
            if (endpoint == null || endpoint.isBlank()) endpoint = DEFAULT_UPLOAD_ENDPOINT;
            String collectionUrl = endpoint.replaceAll("/+$", "");
            HttpRequest request = HttpRequest.newBuilder(
                    URI.create(collectionUrl + "/" + pack.id))
                    .timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) return false;
            return pack.sha1.equalsIgnoreCase(stringField(responseData(response.body()), "sha1"));
        } catch (Exception exception) {
            return false;
        }
    }

    private PublishedPack loadSavedPack() throws IOException {
        if (!Files.isRegularFile(stateFile)) return null;
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(stateFile)) {
            properties.load(input);
        }
        String id = properties.getProperty("id");
        String url = properties.getProperty("url");
        String sha1 = properties.getProperty("sha1");
        if (id == null || url == null || sha1 == null || !sha1.matches("[a-fA-F0-9]{40}")) return null;
        try {
            return new PublishedPack(UUID.fromString(id), url, sha1.toLowerCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void saveState(PublishedPack pack) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("id", pack.id.toString());
        properties.setProperty("url", pack.url);
        properties.setProperty("sha1", pack.sha1);
        Path temporary = stateFile.resolveSibling(stateFile.getFileName() + ".tmp");
        try (var output = Files.newOutputStream(temporary)) {
            properties.store(output, null);
        }
        Files.move(temporary, stateFile, StandardCopyOption.REPLACE_EXISTING);
    }

    private void send(Player player, PublishedPack pack, boolean changed) {
        if (player == null || !player.isOnline()) return;
        String previous = lastSentHashes.get(player.getUniqueId());
        if (!changed && pack.sha1.equals(previous)) return;
        loadedPlayers.remove(player.getUniqueId());
        playerPackStatuses.put(player.getUniqueId(), "SENT");
        try {
            boolean required = plugin.getConfig().getBoolean("resource-packs.required", false);
            String prompt = plugin.getConfig().getString("resource-packs.prompt",
                    "Broken BedWars resources");
            player.setResourcePack(pack.id, pack.url, pack.sha1,
                    Component.text(prompt == null ? "Broken BedWars resources" : prompt), required);
            lastSentHashes.put(player.getUniqueId(), pack.sha1);
            if (!pack.sha1.equals(previous)) retryCounts.remove(player.getUniqueId());
        } catch (IllegalArgumentException exception) {
            playerPackStatuses.put(player.getUniqueId(), "SEND_ERROR");
            plugin.getLogger().warning("Could not send the resource pack to " + player.getName()
                    + ": " + exception.getMessage());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            PublishedPack pack = publishedPack;
            if (pack != null) send(event.getPlayer(), pack, false);
        }, Math.max(20L, plugin.getConfig().getLong("resource-packs.join-delay-ticks", 40L)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        retryCounts.remove(playerId);
        lastSentHashes.remove(playerId);
        loadedPlayers.remove(playerId);
        playerPackStatuses.remove(playerId);
    }

    @EventHandler
    public void onPackStatus(PlayerResourcePackStatusEvent event) {
        PublishedPack pack = publishedPack;
        if (pack == null || !pack.id.equals(event.getID())) return;
        UUID playerId = event.getPlayer().getUniqueId();
        playerPackStatuses.put(playerId, event.getStatus().name());
        switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> {
                retryCounts.remove(playerId);
                loadedPlayers.add(playerId);
                plugin.getLogger().info("Resource pack loaded successfully for "
                        + event.getPlayer().getName() + ". Custom sounds are ready.");
                if (plugin.getLifecycleBridge() != null) {
                    plugin.getLifecycleBridge().onResourcePackLoaded(event.getPlayer());
                }
            }
            case FAILED_DOWNLOAD, INVALID_URL -> {
                loadedPlayers.remove(playerId);
                plugin.getLogger().warning("Resource pack failed for " + event.getPlayer().getName()
                        + " (" + event.getStatus().name() + "). Custom sounds will remain unavailable.");
                int retries = retryCounts.merge(playerId, 1, Integer::sum);
                int maximum = Math.max(0, plugin.getConfig().getInt("resource-packs.maximum-retries", 2));
                if (retries <= maximum) {
                    worker.execute(() -> {
                        if (!isRemotePackValid(pack)) {
                            lastFingerprint = "";
                            Bukkit.getScheduler().runTask(plugin, this::refreshIfChanged);
                        } else {
                            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                PublishedPack current = publishedPack;
                                if (current != null && current.id.equals(pack.id)) {
                                    send(event.getPlayer(), pack, true);
                                }
                            }, Math.max(20L, plugin.getConfig().getLong(
                                    "resource-packs.retry-delay-ticks", 200L)));
                        }
                    });
                } else {
                    plugin.getLogger().warning("Resource pack download failed for "
                            + event.getPlayer().getName() + " after " + retries + " attempts.");
                }
            }
            case FAILED_RELOAD -> {
                loadedPlayers.remove(playerId);
                plugin.getLogger().severe("Resource pack was downloaded but Minecraft could not apply it for "
                        + event.getPlayer().getName() + ". Check the player's .minecraft/logs/latest.log "
                        + "for the first resource reload error. Published pack id=" + pack.id
                        + ", sha1=" + pack.sha1 + ".");
            }
            case DECLINED -> {
                loadedPlayers.remove(playerId);
                plugin.getLogger().warning("Resource pack was declined by " + event.getPlayer().getName()
                        + ". Custom sounds will remain unavailable until the pack is accepted.");
            }
            case DISCARDED -> {
                loadedPlayers.remove(playerId);
                plugin.getLogger().warning("Resource pack was discarded by " + event.getPlayer().getName()
                        + ". The client did not keep the pack; check its Server Resource Packs setting and resend it.");
            }
            default -> {
            }
        }
    }

    public boolean isPackLoaded(Player player) {
        return player != null && player.isOnline() && publishedPack != null
                && loadedPlayers.contains(player.getUniqueId());
    }

    public String getPlayerPackStatus(Player player) {
        if (player == null) return "UNKNOWN";
        if (publishedPack == null) return "NOT_PUBLISHED";
        return playerPackStatuses.getOrDefault(player.getUniqueId(), "NOT_SENT");
    }

    public boolean resend(Player player) {
        PublishedPack current = publishedPack;
        if (player == null || !player.isOnline() || current == null || stopped) return false;
        send(player, current, true);
        return true;
    }

    public void stop() {
        stopped = true;
        if (rescanTask != null) rescanTask.cancel();
        worker.shutdownNow();
        retryCounts.clear();
        lastSentHashes.clear();
        loadedPlayers.clear();
        playerPackStatuses.clear();
    }

    private static JsonObject responseData(String body) throws IOException {
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) {
                throw new IOException("Resource-pack host returned a non-object JSON response.");
            }
            JsonObject root = parsed.getAsJsonObject();
            if (root.has("success") && root.get("success").isJsonPrimitive()
                    && !root.get("success").getAsBoolean()) {
                throw new IOException("Resource-pack host rejected the request: "
                        + (root.has("error") ? root.get("error").getAsString() : body));
            }
            if (root.has("data") && root.get("data").isJsonObject()) {
                return root.getAsJsonObject("data");
            }
            return root;
        } catch (com.google.gson.JsonParseException | IllegalStateException exception) {
            throw new IOException("Could not parse resource-pack host response: " + body, exception);
        }
    }

    private static String stringField(JsonObject object, String key) {
        if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive()
                || !object.get(key).getAsJsonPrimitive().isString()) return null;
        return object.get(key).getAsString();
    }

    public void forceRefresh() {
        if (stopped) return;
        lastFingerprint = "";
        forceRefreshRequested.set(true);
        refreshIfChanged();
    }

    public String getGlobalStatus() {
        return publishedPack == null ? "NOT_PUBLISHED" : "PUBLISHED";
    }

    public String getPublishedUrl() {
        PublishedPack current = publishedPack;
        return current == null ? null : current.url;
    }

    public String getPublishedHash() {
        PublishedPack current = publishedPack;
        return current == null ? null : current.sha1;
    }

    public String getLastFailure() {
        return lastFailure;
    }

    private static String sha1(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String sha1(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) return;
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private enum SourceType {
        BUNDLED,
        JAR_ROOT,
        DIRECTORY,
        ZIP
    }

    private record PackSource(Path path, SourceType type, String label) {
    }

    private record PublishedPack(UUID id, String url, String sha1) {
    }
}
