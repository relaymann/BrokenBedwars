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
- Configurable anomaly phase weighting

The Screaming BedWars match lifecycle, individualized anomaly presentation, voice-line resource-pack support, and The Ending sequence are being developed next. Phase weights in `config.yml` are provisional and configurable.
