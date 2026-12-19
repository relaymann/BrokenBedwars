package com.relaymann.brokenbedwars;

import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.ModeledEntity;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public final class ModelEngineBridge {
    private static final String RESOURCE_PREFIX = "models/";
    private static final List<String> REQUIRED_MODELS = List.of("null", "the_broken_end", "circuit" );
    private final BrokenBedWarsPlugin plugin;
    private final Map<String, Map<UUID, TrackedModel>> matchModels = new HashMap<>();

    public ModelEngineBridge(BrokenBedWarsPlugin plugin) {
        this.plugin = plugin;
    }

    public void installBundledModels() {
        Plugin modelEngine = Bukkit.getPluginManager().getPlugin("ModelEngine");
        if (modelEngine == null || !modelEngine.isEnabled()) {
            plugin.getLogger().severe("ModelEngine is required but is not enabled. Disabling Broken BedWars.");
            Bukkit.getPluginManager().disablePlugin(plugin);
            return;
        }

        Path blueprintRoot = modelEngine.getDataFolder().toPath().resolve("blueprints");
        Path legacyDirectory = blueprintRoot.resolve("BrokenBedWars");
        List<String> installed = new ArrayList<>();

        try {
            Files.createDirectories(blueprintRoot);
            deleteTree(legacyDirectory);

            Path jarPath = Path.of(plugin.getClass().getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            try (JarFile jar = new JarFile(jarPath.toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || !name.startsWith(RESOURCE_PREFIX)
                            || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".bbmodel")) {
                        continue;
                    }

                    String relative = name.substring(RESOURCE_PREFIX.length());
                    Path target = blueprintRoot.resolve(relative).normalize();
                    if (!target.startsWith(blueprintRoot) || relative.isBlank()) continue;

                    Files.createDirectories(target.getParent());
                    try (InputStream input = jar.getInputStream(entry)) {
                        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    installed.add(target.getFileName().toString());
                }
            }
        } catch (IOException | URISyntaxException exception) {
            plugin.getLogger().severe("Could not install bundled ModelEngine blueprints: "
                    + exception.getMessage());
            return;
        }

        if (installed.isEmpty()) {
            plugin.getLogger().severe("No bundled .bbmodel files were found in the Broken BedWars JAR.");
            return;
        }

        plugin.getLogger().info("Installed ModelEngine blueprints directly into "
                + blueprintRoot + ": " + String.join(", ", installed));

        Bukkit.getScheduler().runTask(plugin, () -> {
            boolean accepted;
            try {
                accepted = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "meg reload models");
            } catch (RuntimeException exception) {
                plugin.getLogger().severe("ModelEngine rejected the automatic model reload: "
                        + exception.getMessage());
                return;
            }

            if (!accepted) {
                plugin.getLogger().severe("ModelEngine did not execute 'meg reload models'. "
                        + "The bundled models were copied but have not been imported.");
                return;
            }

            plugin.getLogger().info("Requested ModelEngine model import. Verifying registered blueprints shortly.");
            Bukkit.getScheduler().runTaskLater(plugin, this::verifyBundledModels, 100L);
        });
    }

    private void verifyBundledModels() {
        List<String> missing = new ArrayList<>();
        for (String modelId : REQUIRED_MODELS) {
            try {
                var blueprint = ModelEngineAPI.getBlueprint(modelId);
                if (blueprint == null) {
                    missing.add(modelId);
                } else {
                    plugin.getLogger().info("ModelEngine registered blueprint '" + modelId + "'.");
                }
            } catch (RuntimeException exception) {
                missing.add(modelId);
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "ModelEngine could not register blueprint '" + modelId + "'.", exception);
            }
        }

        if (missing.isEmpty()) {
            plugin.getLogger().info("Verified all bundled ModelEngine blueprints: "
                    + String.join(", ", REQUIRED_MODELS));
        } else {
            plugin.getLogger().severe("ModelEngine failed to register these bundled blueprints: "
                    + String.join(", ", missing)
                    + ". The server build includes the .bbmodel files; inspect ModelEngine's parser errors.");
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) return;
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    public boolean applyModelForMatch(String matchId, Entity entity, String modelId) {
        if (matchId == null || matchId.isBlank() || entity == null) return false;
        if (!applyModel(entity, modelId)) return false;
        matchModels.computeIfAbsent(matchId, ignored -> new HashMap<>())
                .put(entity.getUniqueId(), new TrackedModel(entity, modelId));
        return true;
    }

    public void cleanupMatch(String matchId) {
        if (matchId == null) return;
        Map<UUID, TrackedModel> tracked = matchModels.remove(matchId);
        if (tracked == null) return;
        for (TrackedModel model : tracked.values()) {
            Entity entity = model.entity();
            if (entity.isValid()) {
                removeModel(entity, model.modelId());
                entity.remove();
            }
        }
    }

    public void cleanupAllMatches() {
        for (String matchId : new ArrayList<>(matchModels.keySet())) cleanupMatch(matchId);
    }

    private record TrackedModel(Entity entity, String modelId) { }

    public boolean applyModel(Entity entity, String modelId) {
        if (entity == null || !entity.isValid() || modelId == null || modelId.isBlank()) {
            return false;
        }
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("ModelEngine entity changes must run on the server thread");
        }

        ActiveModel activeModel = ModelEngineAPI.createActiveModel(modelId);
        if (activeModel == null) {
            plugin.getLogger().warning("ModelEngine blueprint '" + modelId + "' is not registered.");
            return false;
        }

        ModeledEntity modeledEntity = ModelEngineAPI.getOrCreateModeledEntity(entity);
        Optional<ActiveModel> previous = modeledEntity.addModel(activeModel, true);
        return previous.isPresent() || modeledEntity.getModel(modelId).isPresent();
    }

    public boolean removeModel(Entity entity, String modelId) {
        if (entity == null || modelId == null || modelId.isBlank()) {
            return false;
        }
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("ModelEngine entity changes must run on the server thread");
        }

        ModeledEntity modeledEntity = ModelEngineAPI.getModeledEntity(entity);
        if (modeledEntity == null) {
            return false;
        }
        Optional<ActiveModel> removed = modeledEntity.removeModel(modelId);
        removed.ifPresent(ActiveModel::destroy);
        return removed.isPresent();
    }
}
