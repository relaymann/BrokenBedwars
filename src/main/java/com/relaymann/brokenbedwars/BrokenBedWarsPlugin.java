package com.relaymann.brokenbedwars;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;

public final class BrokenBedWarsPlugin extends JavaPlugin {
    private HistoryStore storage;
    private AnomalyDirector anomalyDirector;
    private PostMatchDirector postMatchDirector;
    private EndingPresentation endingPresentation;
    private VoiceLineService voiceLineService;
    private DiscoveryService discoveryService;
    private BedWarsLifecycleBridge lifecycleBridge;
    private ModelEngineBridge modelEngineBridge;
    private ResourcePackDistributor resourcePackDistributor;
    private DiagnosticRecorder diagnosticRecorder;
    private ManualEntitySpawner manualEntitySpawner;
    private NullDialogueListener nullDialogueListener;
    private long sessionStartedAt;

    @Override
    public void onEnable() {
        diagnosticRecorder = new DiagnosticRecorder(this);
        saveDefaultConfig();
        sessionStartedAt = System.currentTimeMillis();
        try {
            File database = new File(getDataFolder(), "history.db");
            if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
                throw new IllegalStateException("Could not create plugin data directory");
            }
            storage = new HistoryStore(database, getConfig().getDouble("world-instability.starting-value", 0.0));
        } catch (SQLException exception) {
            getLogger().severe("Could not initialize the bundled SQLite database: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        anomalyDirector = new AnomalyDirector(this);
        postMatchDirector = new PostMatchDirector(this);
        endingPresentation = new EndingPresentation(this);
        voiceLineService = new VoiceLineService(this);
        discoveryService = new DiscoveryService(this);
        nullDialogueListener = new NullDialogueListener(this);
        getServer().getPluginManager().registerEvents(nullDialogueListener, this);
        lifecycleBridge = new BedWarsLifecycleBridge(this);
        lifecycleBridge.start();
        if (!isEnabled()) return;
        modelEngineBridge = new ModelEngineBridge(this);
        modelEngineBridge.installBundledModels();
        if (!isEnabled()) return;
        resourcePackDistributor = new ResourcePackDistributor(this);
        resourcePackDistributor.start();
        manualEntitySpawner = new ManualEntitySpawner(this);
        if (getCommand("bwspawn") != null) {
            getCommand("bwspawn").setExecutor(manualEntitySpawner);
            getCommand("bwspawn").setTabCompleter(manualEntitySpawner);
        }
        BrokenBedWarsCommand command = new BrokenBedWarsCommand(this);
        if (getCommand("brokenbedwars") != null) {
            getCommand("brokenbedwars").setExecutor(command);
            getCommand("brokenbedwars").setTabCompleter(command);
        }
        if (getCommand("phase") != null) {
            getCommand("phase").setExecutor(command);
        }
        if (getCommand("setphase") != null) {
            getCommand("setphase").setExecutor(command);
            getCommand("setphase").setTabCompleter(command);
        }
        getLogger().info("Broken BedWars enabled. Persistent history is ready.");
    }

    @Override
    public void onDisable() {
        if (manualEntitySpawner != null) manualEntitySpawner.stopAll();
        if (lifecycleBridge != null) lifecycleBridge.stop();
        if (endingPresentation != null) endingPresentation.stop();
        if (resourcePackDistributor != null) resourcePackDistributor.stop();
        if (storage != null) storage.close();
        if (diagnosticRecorder != null) diagnosticRecorder.close();
    }

    public double getUptimeMultiplier() {
        double minutes = (System.currentTimeMillis() - sessionStartedAt) / 60_000.0;
        double increase = getConfig().getDouble("uptime.increase-per-minute", 0.0005);
        double maximum = getConfig().getDouble("uptime.maximum-multiplier", 1.5);
        if (!Double.isFinite(increase) || increase < 0.0) increase = 0.0005;
        if (!Double.isFinite(maximum) || maximum < 1.0) maximum = 1.5;
        return Math.max(1.0, Math.min(maximum, 1.0 + minutes * increase));
    }

    public HistoryStore getStorage() {
        return storage;
    }

    public AnomalyDirector getAnomalyDirector() {
        return anomalyDirector;
    }

    public PostMatchDirector getPostMatchDirector() {
        return postMatchDirector;
    }

    public EndingPresentation getEndingPresentation() {
        return endingPresentation;
    }

    public VoiceLineService getVoiceLineService() {
        return voiceLineService;
    }

    public DiscoveryService getDiscoveryService() {
        return discoveryService;
    }

    public ModelEngineBridge getModelEngineBridge() { return modelEngineBridge; }

    public ResourcePackDistributor getResourcePackDistributor() { return resourcePackDistributor; }

    public DiagnosticRecorder getDiagnosticRecorder() { return diagnosticRecorder; }

    public BedWarsLifecycleBridge getLifecycleBridge() {
        return lifecycleBridge;
    }

    public NullDialogueListener getNullDialogueListener() {
        return nullDialogueListener;
    }
}
