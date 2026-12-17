package com.relaymann.brokenbedwars;

import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.ModeledEntity;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URISyntaxException;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ModelEngineBridge {
    private static final String RESOURCE_PREFIX = "models/";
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

        Path destination = modelEngine.getDataFolder().toPath().resolve("blueprints").resolve("BrokenBedWars");
        List<String> installed = new ArrayList<>();

        try {
            Files.createDirectories(destination);
            try (JarFile jar = new JarFile(Path.of(plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toURI()).toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    if (entry.isDirectory() || !entry.getName().startsWith(RESOURCE_PREFIX)
                            || !entry.getName().toLowerCase(Locale.ROOT).endsWith(".bbmodel")) {
                        continue;
                    }

                    String relative = entry.getName().substring(RESOURCE_PREFIX.length());
                    Path target = destination.resolve(relative).normalize();
                    if (!target.startsWith(destination) || relative.isBlank()) {
                        continue;
                    }

                    Files.createDirectories(target.getParent());
                    try (InputStream input = jar.getInputStream(entry)) {
                        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    installed.add(relative);
                }
            }
        } catch (IOException | URISyntaxException exception) {
            plugin.getLogger().severe("Could not install bundled ModelEngine blueprints: " + exception.getMessage());
            return;
        }

        if (installed.isEmpty()) {
            plugin.getLogger().info("ModelEngine integration is ready. No bundled .bbmodel assets are present yet.");
            return;
        }

        Bukkit.getScheduler().runTask(plugin, () -> {
            boolean reloaded = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "meg reload models");
            if (reloaded) {
                plugin.getLogger().info("Installed and reloaded " + installed.size() + " bundled ModelEngine model(s).");
            } else {
                plugin.getLogger().severe("Bundled models were copied, but ModelEngine did not accept 'meg reload models'.");
            }
            Bukkit.getScheduler().runTaskLater(plugin,
                    () -> installBundledResourcePackAssets(modelEngine), 100L);
        });
    }

    private void installBundledResourcePackAssets(Plugin modelEngine) {
        Path destination = modelEngine.getDataFolder().toPath().resolve("resource pack");
        Path zipPath = modelEngine.getDataFolder().toPath().resolve("resource pack.zip");
        int copied = 0;

        try {
            Files.createDirectories(destination);
            Path jarPath = Path.of(plugin.getClass().getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            try (JarFile jar = new JarFile(jarPath.toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    if (entry.isDirectory() || !entry.getName().startsWith("resource-pack/")) continue;
                    String relative = entry.getName().substring("resource-pack/".length());
                    Path target = destination.resolve(relative).normalize();
                    if (!target.startsWith(destination) || relative.isBlank()) continue;
                    Files.createDirectories(target.getParent());
                    try (InputStream input = jar.getInputStream(entry)) {
                        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    copied++;
                }
            }

            if (copied == 0) return;
            Path temporaryZip = zipPath.resolveSibling("resource pack.zip.tmp");
            try (Stream<Path> paths = Files.walk(destination);
                 OutputStream fileOutput = Files.newOutputStream(temporaryZip);
                 ZipOutputStream zipOutput = new ZipOutputStream(fileOutput)) {
                for (Path source : paths.filter(Files::isRegularFile).sorted().toList()) {
                    String name = destination.relativize(source).toString()
                            .replace('\\\\', '/');
                    zipOutput.putNextEntry(new ZipEntry(name));
                    Files.copy(source, zipOutput);
                    zipOutput.closeEntry();
                }
            }
            Files.move(temporaryZip, zipPath, StandardCopyOption.REPLACE_EXISTING);
            plugin.getLogger().info("Merged " + copied + " Broken BedWars resource-pack asset(s) into ModelEngine's generated pack.");
        } catch (IOException | URISyntaxException exception) {
            plugin.getLogger().severe("Could not merge Broken BedWars resource-pack assets: "
                    + exception.getMessage());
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
