# Broken BedWars

Broken BedWars is a subtle horror addon for Screaming BedWars. Ordinary BedWars remains fully playable; rare, context-aware anomalies add a hidden second layer.

## Latest snapshot download

**[Download the latest Broken BedWars snapshot (.jar)](https://github.com/relaymann/BrokenBedwars/releases/download/snapshot/BrokenBedwars.jar)**

This is a permanent link. Every successful push build from the `main` branch replaces the `snapshot` release asset, so the URL stays the same while the JAR is updated. Pull-request builds do not replace it. When a new build fails, the last successful snapshot remains available. The build verifies that all 12 custom OGG files are inside the JAR before publishing; a snapshot cannot replace the previous one with an incomplete audio package. The GitHub Actions workflow restores the required voice and music OGG files from the published Fix 2 source pack and assembles a temporary `src/main/resources/audio-assets.zip` before building. For local Gradle builds, place the audio archive at that path before running `gradle clean build`.

[![Build](https://github.com/relaymann/BrokenBedwars/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/relaymann/BrokenBedwars/actions/workflows/build.yml)

## Target platform

- Minecraft 26.2
- Paper 26.2
- Java 25
- Screaming BedWars 0.2.45 (current stable release)
- PacketEvents
- ModelEngine 4

SQLite JDBC is bundled into the plugin jar. Geyser and Floodgate are optional integrations; Bedrock presentation will use compatible alternatives where Java client effects differ.

## Build

Use JDK 25 and Gradle 9 or newer:

```bash
gradle clean build
```

The shaded plugin jar is produced at `build/libs/BrokenBedwars-0.1.0-SNAPSHOT.jar`.

## Current implementation

- Plugin bootstrap and dependency declarations
- Required ModelEngine 4 integration with automatic installation and reload of bundled Blockbench blueprints
- Bundled SQLite persistence for world instability, shared discoveries, individual discoveries, and player encounter history
- Session-only uptime multiplier, reset on every server startup
- Configurable anomaly phase weighting with diminishing returns from persistent instability
- Screaming BedWars public-API lifecycle bridge
- Hidden per-match phase profiles and individualized player history snapshots
- Delayed Broken-phase announcement with the vanilla cave ambience sound
- Configurable voice-line registry with per-player cooldowns and an admin playback test
- Phase-specific randomized voice lines and phase-aware shopkeeper voices triggered within three blocks of Screaming BedWars store entities
- Phase-specific randomized voice lines for Corrupted and Broken matches, with 12 custom OGG recordings validated in the plugin JAR before release
- Phase-specific voice-line scheduling with randomized delays, join/leave tracking, and automatic delivery of bundled resource-pack audio
- Independent post-match rarity roll and pending-event queue for The Ending

Bundled ModelEngine `.bbmodel` files are installed automatically into ModelEngine's `blueprints/BrokenBedWars` directory and reloaded at startup; no manual blueprint import or ModelEngine config edits are required. ModelEngine still generates the client resource pack, which must be distributed using the server's resource-pack delivery setup. Voice-line identifiers are registered in `sound-lines.yml`; the build assembles the audio resource pack from the committed audio archive and refuses to publish a snapshot if any required OGG is missing. The Ending's rarity roll and participant snapshot are implemented, but its visual sequence is waiting on the audience decision and a safe arena handoff. Phase weights in `config.yml` are provisional and configurable.
