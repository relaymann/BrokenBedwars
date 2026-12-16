# Broken BedWars

Broken BedWars is a horror-focused addon for Screaming BedWars. Normal BedWars gameplay remains the foundation; rare, context-aware anomalies add a hidden second layer.

## Target platform

- Minecraft 26.2
- Paper 26.2
- Java 25
- Screaming BedWars
- PacketEvents

SQLite JDBC is bundled into the plugin jar. Server owners do not install or configure a separate database plugin. Geyser and Floodgate are supported as optional server-side integrations; Bedrock presentation will use compatible alternatives where Java client effects differ.

## Build

Use JDK 25 and Gradle 9 or newer:

```bash
gradle clean build
```

The shaded plugin jar is produced at `build/libs/BrokenBedwars-0.1.0-SNAPSHOT.jar`.

## Current implementation

- Plugin bootstrap and dependency declarations
- Bundled SQLite persistence for server instability and player encounter history
- Session-only uptime multiplier, reset on every server startup
- Configurable anomaly phase weighting\n- Screaming BedWars 0.2.x public-API lifecycle bridge (compatible with the current 0.2.45 release)\n- Per-match hidden phase profiles and individualized player history snapshots\n- Delayed Broken-phase announcement with the actual vanilla cave ambience sound\n- Per-player voice-line registry with cooldowns and an admin playback test command\n- A post-match event director that independently rolls for The Ending\n- A configurable lifecycle polling interval for reliable arena state transitions

The Broken-phase announcement is implemented. Voice-line identifiers are registered in `sound-lines.yml`; actual recordings and a resource pack are supplied separately. The Ending currently has its rarity roll and a safe pending-event queue, but its visual sequence is not activated until the participant audience and arena handoff are finalized. Phase weights in `config.yml` are provisional and configurable.
