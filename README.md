# BlockSong

Dynamic music for Minecraft in the spirit of Terraria: what plays depends on the biome, dimension,
weather, time of day, location and nearby entities. Planned: user-defined rules (JSON in resource
packs) and multi-layer tracks whose stems fade in and out with the environment.

**Current state:** Fabric 26.2 and NeoForge 1.21.1 with the same features. BlockSong is a client mod; installing it on
the server too is optional and only adds structures, see [below](#on-servers). Music is chosen by track files in resource packs (JSON with
a small condition language, see [docs/SCRIPTING.md](docs/SCRIPTING.md)); when no track matches, vanilla
music plays. Tracks can have layers whose volume follows the game, and ambient tracks play over the music. The menu and the credits can have their own tracks too. A built-in "BlockSong Examples" resource pack has rules for day, night, caves, the Deep Dark,
the Warden and bosses, with synthesized test loops.

## On servers

BlockSong works on every server, also those without it, and players without it can join servers that have it.
The one thing clients can't find out themselves is which structure a player is inside. For `in_structure(...)` to
work in multiplayer, put the same jar into the server's `mods` folder (on Fabric together with Fabric API).

The server runs nothing but that: it checks once a second where each player with BlockSong is, and sends a
message only when the structures around the player change. It plays no music and reads no track files.

## Settings

Stored in `config/blocksong.json`, read when the game starts.

| Setting | Default | Meaning |
| --- | --- | --- |
| `unfocused_volume` | `1.0` | Volume of music and ambient tracks while the game window is in the background, relative to the normal volume: `0` mutes it, `0.3` lowers it to 30 %, `1` changes nothing. In game: `/blocksong unfocused_volume 0.3` |

While you can hear a jukebox, the music fades out and pauses, and continues from the same place when the
song ends or you walk away. This also holds back vanilla music.

## Requirements

- **JDK 25.** Gradle itself must run on Java 25 for Minecraft 26.x. The 1.21.1 version is compiled and run with
  JDK 21, which Gradle finds or downloads by itself. If no JDK 25 is installed, the
  Minecraft Launcher's bundled runtime works:
  `%LOCALAPPDATA%\Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon`
  (set it as `JAVA_HOME` before running `gradlew`).
- IntelliJ IDEA 2025.3 or newer (older versions don't handle mixins for 26.x).

## Commands

| Command | What it does |
| --- | --- |
| `./gradlew build` | Builds `fabric/build/libs/blocksong-fabric-26.2-<version>.jar` and `neoforge-1.21.1/build/libs/blocksong-neoforge-1.21.1-<version>.jar` |
| `./gradlew :fabric:runClient`, `:neoforge-1.21.1:runClient` | Starts a dev client with the mod |
| `./gradlew test` | Unit tests of the script language, track parser and mixer, for both versions |
| `./gradlew --parallel --continue :fabric:runClientGameTest :neoforge-1.21.1:runGametest` | Automated in-game test of both versions (creates a world, checks loading, track choice, switching, audio, and joins two dedicated servers, one with BlockSong). It starts these servers with `eula=true`, so running it means agreeing to the [Minecraft EULA](https://aka.ms/MinecraftEULA). With the environment variable `BLOCKSONG_TEST=servers` it only does the part with the servers |

## Project layout

```
build-logic/   shared Gradle conventions (multiloader-common, multiloader-loader)
common/        loader-independent code, compiled against plain vanilla Minecraft (NeoForm)
  audio/       software mixer + OpenAL streaming output (no Minecraft classes)
  script/      track files: TrackParser, TrackLibrary (resource reload listener)
  script/expr/ condition language: lexer, parser, type-checking compiler (no Minecraft classes)
  music/       MusicDirector (picks what plays), AmbientDirector, TrackPlayer (plays one track),
               SongLoader (background loading), GameEnvironment (game state for conditions),
               JukeboxTracker (pauses the music for jukeboxes), StructureTracker (what the server has told about structures)
  structures/  the only part that runs on servers: StructureSender tells players with BlockSong which structures
               they are inside
  blocks/      BlockScanner (remembers where the blocks scripts ask about are)
  config/      player settings in config/blocksong.json
  debug/       output of the /blocksong command
  mixin/       mixins that fit every Minecraft version
  version/     everything that depends on the Minecraft version: Game (calls), ServerGame (calls on the server) and version/mixin
  platform/    Platform service interface implemented by each loader
  resources/assets/blocksong/icon.png mod icon for both versions (placeholder, 128x128)
  resources/resourcepacks/examples/   built-in example pack (tracks + .ogg loops)
fabric/        Fabric entrypoint (tick, reload listener, built-in pack, /blocksong), client gametest
neoforge-1.21.1/   NeoForge entrypoint, its own version/ package for Minecraft 1.21.1
  src/gametest/    stand-in for Fabric's gametest API, so that the same in-game test runs here
```

The loader projects compile `common`'s sources into their own jar, so each release jar is
self-contained. The structure follows the CC0 [MultiLoader-Template](https://github.com/jaredlll08/MultiLoader-Template).

### How audio works

`MusicEngine` runs its own thread. Every track layer is decoded with stb_vorbis (bundled in Minecraft's
LWJGL), resampled to 48 kHz, gain-enveloped and summed in a software `Mixer`, and the result is streamed
through a single OpenAL source in Minecraft's own context. Mixing in software keeps layers sample-aligned
and gives gapless loops and smooth crossfades. A track with several songs or a `loop_delay` is one `Playback`
that moves from song to song on the exact frame; `TrackPlayer` loads the next one 10 s ahead. A single song loops
between its track's `LoopPoints`: the decoder seeks to the start point on the exact sample, only once per round.
When the track changes, `TrackPlayer` first asks the audio thread to go on with the current song as part of
the new track (`continueAs`) and only loads and crossfades if that track does not have it. Music and
ambient sounds are two `Bus`es with their own volume and pause. If the sum gets too loud, a limiter turns it
down instead of clipping. The volumes follow the Music, Ambient/Environment and Master sliders.

The OpenAL context belongs to Minecraft's `SoundEngine`, so `SoundEngineMixin` stops the output before
the engine destroys it (F3+T, device change, quit) and restarts it afterwards; playback state survives.

### How block conditions work

For every block or tag in use, `BlockScanner` keeps one bit per block for the chunk sections around the
player. A section is read once: its palette rules most of them out, the others are read within 0.25 ms per
tick. Mixins into `LevelChunk` and `ClientLevel` report block changes and loaded chunks from then on. An
answer is only counted again when the player has moved to another block or something relevant has changed.

### How structures work

Clients know nothing about structures, so `StructureSender` runs on the server (in singleplayer on the integrated
one). When a player enters another chunk, it looks up the structures that reach into it; until the next chunk a
check only compares the position with those few, usually none. It never waits for a chunk to load. The network
channel is optional, so clients and servers without BlockSong are not affected.

### Several Minecraft versions

`common` is written for Minecraft 26.2. `neoforge-1.21.1` copies its sources (task `sharedJava`), renames
what only has another name there (`Identifier` is `ResourceLocation`) and replaces the package
`net.blixercz.blocksong.version` with its own. So a new feature is written once; only when it calls something that
differs between the versions does it need a method in both `Game` classes. The unit tests and the in-game
test are shared the same way, and the in-game test uses the finished NeoForge jar.

To add a version or loader, copy `neoforge-1.21.1`, set the versions in its `gradle.properties`, and adapt
`version/`, the entrypoint and `pack.mcmeta` of the examples. Data differs too: in 1.21.1, for example, the
tag `#minecraft:dirt` contains grass blocks, in 26.2 it does not.

## Example audio

The loops in `resourcepacks/examples/assets/blocksong/sounds/example/` (day, night, cave, deep_dark,
danger, crickets) were synthesized for this project, so they can be shipped freely.
