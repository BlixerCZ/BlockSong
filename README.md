# BlockSong

Dynamic music for Minecraft in the spirit of Terraria: what plays depends on the biome, dimension,
weather, time of day, location and nearby entities. Planned: user-defined rules (JSON in resource
packs) and multi-layer tracks whose stems fade in and out with the environment.

**Current state (0.1.0):** Fabric 26.2, client-only. The audio engine plays one hardcoded test loop
whenever the player is in a world and keeps vanilla music silent meanwhile.

## Requirements

- **JDK 25.** Gradle itself must run on Java 25 for Minecraft 26.x. If no JDK 25 is installed, the
  Minecraft Launcher's bundled runtime works:
  `%LOCALAPPDATA%\Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon`
  (set it as `JAVA_HOME` before running `gradlew`).
- IntelliJ IDEA 2025.3 or newer (older versions don't handle mixins for 26.x).

## Commands

| Command | What it does |
| --- | --- |
| `./gradlew build` | Builds `fabric/build/libs/blocksong-fabric-26.2-<version>.jar` |
| `./gradlew :fabric:runClient` | Starts a dev client with the mod |
| `./gradlew :fabric:runClientGameTest` | Automated in-game test (creates a world, checks the music pipeline) |

## Project layout

```
build-logic/   shared Gradle conventions (multiloader-common, multiloader-loader)
common/        loader-independent code, compiled against plain vanilla Minecraft (NeoForm)
  audio/       software mixer + OpenAL streaming output (no Minecraft classes)
  music/       MusicDirector (picks what plays), MusicTrack, BuiltinTracks
  mixin/       mixins into vanilla classes (MusicManager, SoundEngine)
  platform/    Platform service interface implemented by each loader
fabric/        Fabric entrypoint, Fabric Platform implementation, client gametest
```

The loader projects compile `common`'s sources into their own jar, so each release jar is
self-contained. The structure follows the CC0 [MultiLoader-Template](https://github.com/jaredlll08/MultiLoader-Template).

### How audio works

`MusicEngine` runs its own thread. Every track layer is decoded with stb_vorbis (bundled in Minecraft's
LWJGL), resampled to 48 kHz, gain-enveloped and summed in a software `Mixer`, and the result is streamed
through a single OpenAL source in Minecraft's own context. Mixing in software keeps layers sample-aligned
and gives gapless loops and smooth crossfades. The volume follows the Music and Master sliders.

The OpenAL context belongs to Minecraft's `SoundEngine`, so `SoundEngineMixin` stops the output before
the engine destroys it (F3+T, device change, quit) and restarts it afterwards; playback state survives.

### Adding NeoForge later

1. Add `neoforge/` with `id 'multiloader-loader'` and `id 'net.neoforged.moddev'` (see the template's
   `neoforge/build.gradle`), and `include('neoforge')` in `settings.gradle`.
2. Add `neoforge_version` and `neoforge_loader_version_range` to `gradle.properties` and to `expandProps`
   in `multiloader-common.gradle`.
3. Implement `Platform` for NeoForge, register it in `META-INF/services`, call `BlockSongClient.init()`
   and `BlockSongClient.tick()` from a client tick event, and add `META-INF/neoforge.mods.toml` that
   references `blocksong.mixins.json`.

## Test track

`common/src/main/resources/assets/blocksong/music/test_loop.ogg` is a synthesized 4-bar loop
(Am-F-C-G, 90 BPM, 48 kHz stereo, exactly 512 000 frames) made for this project, so it can be shipped freely.
