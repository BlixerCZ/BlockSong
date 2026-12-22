# BlockSong

Dynamic music for Minecraft in the spirit of Terraria: what plays depends on the biome, dimension,
weather, time of day, location and nearby entities. Planned: user-defined rules (JSON in resource
packs) and multi-layer tracks whose stems fade in and out with the environment.

**Current state:** Fabric 26.2, client-only. Music is chosen by track files in resource packs (JSON with
a small condition language, see [docs/SCRIPTING.md](docs/SCRIPTING.md)); when no track matches, vanilla
music plays. Tracks can have layers whose volume follows the game, and ambient tracks play over the music. The menu and the credits can have their own tracks too. A built-in "BlockSong Examples" resource pack has rules for day, night, caves, the Deep Dark,
the Warden and bosses, with synthesized test loops.

## Settings

Stored in `config/blocksong.json`, read when the game starts.

| Setting | Default | Meaning |
| --- | --- | --- |
| `unfocused_volume` | `1.0` | Volume of music and ambient tracks while the game window is in the background, relative to the normal volume: `0` mutes it, `0.3` lowers it to 30 %, `1` changes nothing. In game: `/blocksong unfocused_volume 0.3` |

While you can hear a jukebox, the music fades out and pauses, and continues from the same place when the
song ends or you walk away. This also holds back vanilla music.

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
| `./gradlew :common:test` | Unit tests of the script language and track parser |
| `./gradlew :fabric:runClientGameTest` | Automated in-game test (creates a world, checks loading, track choice, switching, audio) |

## Project layout

```
build-logic/   shared Gradle conventions (multiloader-common, multiloader-loader)
common/        loader-independent code, compiled against plain vanilla Minecraft (NeoForm)
  audio/       software mixer + OpenAL streaming output (no Minecraft classes)
  script/      track files: TrackParser, TrackLibrary (resource reload listener)
  script/expr/ condition language: lexer, parser, type-checking compiler (no Minecraft classes)
  music/       MusicDirector (picks what plays), AmbientDirector, TrackPlayer (plays one track),
               SongLoader (background loading), GameEnvironment (game state for conditions),
               JukeboxTracker (pauses the music for jukeboxes), StructureTracker (asks the integrated server which structures the player is in)
  blocks/      BlockScanner (remembers where the blocks scripts ask about are)
  config/      player settings in config/blocksong.json
  debug/       output of the /blocksong command
  mixin/       mixins into vanilla classes (MusicManager, SoundEngine, ClientLevel, LevelChunk) and accessors
  platform/    Platform service interface implemented by each loader
  resources/resourcepacks/examples/   built-in example pack (tracks + .ogg loops)
fabric/        Fabric entrypoint (tick, reload listener, built-in pack, /blocksong), client gametest
```

The loader projects compile `common`'s sources into their own jar, so each release jar is
self-contained. The structure follows the CC0 [MultiLoader-Template](https://github.com/jaredlll08/MultiLoader-Template).

### How audio works

`MusicEngine` runs its own thread. Every track layer is decoded with stb_vorbis (bundled in Minecraft's
LWJGL), resampled to 48 kHz, gain-enveloped and summed in a software `Mixer`, and the result is streamed
through a single OpenAL source in Minecraft's own context. Mixing in software keeps layers sample-aligned
and gives gapless loops and smooth crossfades. A track with several songs or a `loop_delay` is one `Playback`
that moves from song to song on the exact frame; `TrackPlayer` loads the next one 10 s ahead. Music and
ambient sounds are two `Bus`es with their own volume and pause. If the sum gets too loud, a limiter turns it
down instead of clipping. The volumes follow the Music, Ambient/Environment and Master sliders.

The OpenAL context belongs to Minecraft's `SoundEngine`, so `SoundEngineMixin` stops the output before
the engine destroys it (F3+T, device change, quit) and restarts it afterwards; playback state survives.

### How block conditions work

For every block or tag in use, `BlockScanner` keeps one bit per block for the chunk sections around the
player. A section is read once: its palette rules most of them out, the others are read within 0.25 ms per
tick. Mixins into `LevelChunk` and `ClientLevel` report block changes and loaded chunks from then on. An
answer is only counted again when the player has moved to another block or something relevant has changed.

### Adding NeoForge later

1. Add `neoforge/` with `id 'multiloader-loader'` and `id 'net.neoforged.moddev'` (see the template's
   `neoforge/build.gradle`), and `include('neoforge')` in `settings.gradle`.
2. Add `neoforge_version` and `neoforge_loader_version_range` to `gradle.properties` and to `expandProps`
   in `multiloader-common.gradle`.
3. Implement `Platform` for NeoForge, register it in `META-INF/services`, add `META-INF/neoforge.mods.toml`
   that references `blocksong.mixins.json`, and mirror `BlockSongFabricClient`: call `BlockSongClient.init()`
   and `BlockSongClient.tick()`, register `TrackLibrary` as a client reload listener, add the
   `resourcepacks/examples` pack (AddPackFindersEvent) and the `/blocksong` client command.

## Example audio

The loops in `resourcepacks/examples/assets/blocksong/sounds/example/` (day, night, cave, deep_dark,
danger, crickets) were synthesized for this project, so they can be shipped freely.
