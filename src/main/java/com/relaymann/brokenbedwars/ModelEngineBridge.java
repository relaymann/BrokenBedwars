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
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public final class ModelEngineBridge {
    private static final String RESOURCE_PREFIX = "models/";
    private static final List<String> REQUIRED_MODELS = List.of("null", "the_broken_end");
    private final BrokenBedWarsPlugin plugin;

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
            ActiveModel probe = null;
            try {
                probe = ModelEngineAPI.createActiveModel(modelId);
                if (probe == null) {
                    missing.add(modelId);
                }
            } catch (RuntimeException exception) {
                missing.add(modelId);
                plugin.getLogger().warning("ModelEngine could not create blueprint '" + modelId
                        + "': " + exception.getMessage());
            } finally {
                if (probe != null) {
                    try {
                        probe.destroy();
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        }

        if (missing.isEmpty()) {
            plugin.getLogger().info("ModelEngine verified both Broken BedWars blueprints: "
                    + String.join(", ", REQUIRED_MODELS));
        } else {
            plugin.getLogger().severe("ModelEngine did not register these Broken BedWars blueprints: "
                    + String.join(", ", missing)
                    + ". Check the ModelEngine import log above this message for the parser error.");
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
