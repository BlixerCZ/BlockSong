# Writing BlockSong music rules

BlockSong decides what to play from **track files** in resource packs. Each track says *when* it may
play and *what* it plays. Every quarter second all tracks are tested from the highest `priority` down;
the first one whose condition holds plays. When nothing matches, BlockSong steps aside and vanilla
music plays as usual.

## Where files go

```
my_music_pack/
  pack.mcmeta
  assets/
    mymusic/                         <- your namespace
      blocksong/tracks/
        ocean_night.json             <- track id: mymusic:ocean_night
        caves/deep.json              <- track id: mymusic:caves/deep
      sounds/
        ocean_night.ogg              <- sound id: mymusic:ocean_night
```

- Audio must be **Ogg Vorbis** (`.ogg`). Any sample rate, mono or stereo. Loops are gapless.
- A sound id works like in vanilla `sounds.json`: `mymusic:ocean_night` means
  `assets/mymusic/sounds/ocean_night.ogg`. Vanilla music works too: `minecraft:music/game/calm1`.
- A file in a higher resource pack **replaces** the file at the same path in a lower one. To switch a
  track off, override it with `{"enabled": false}`.
- Changes apply with **F3+T**. Errors are shown in chat; `/blocksong status` lists them.
- BlockSong ships a built-in pack **"BlockSong Examples"** (Options → Resource Packs) with the files
  in `common/src/main/resources/resourcepacks/examples`, a good starting point.

## Track file

```json
{
  "priority": 50,
  "when": "in_biome('#minecraft:is_ocean') && !is_day",
  "music": "mymusic:ocean_night",
  "volume": 0.9,
  "fade_in": 3,
  "fade_out": 2
}
```

| Field | Required | Meaning |
| --- | --- | --- |
| `when` | yes, in a world | Condition, a string or a list of strings that must all be true. `"true"` always matches. |
| `type` | no | `"music"` (default), or `"ambient"` for sounds that play over the music, see [Ambient sounds](#ambient-sounds). |
| `context` | no | Where the track plays: `"world"` (default), `"menu"` or `"credits"`, see [Menu and credits](#menu-and-credits). |
| `music` | one of | Sound id to play, or a list of [alternative songs](#several-songs-and-pauses). |
| `layers` | one of | Several sounds that play together, in sync: `["a:x", {"sound": "a:y", "volume": 0.5}]`. All of them should have the same length. See [Layers](#layers). |
| `loop_delay` | no | Seconds of silence before the music plays again: a number, or a range like `[30, 90]` to pick from at random. `0`–`3600`, default `0` (a gapless loop). |
| `loop_start` / `loop_end` | no | Milliseconds from the beginning of the song: the part that repeats, for example without the intro. See [Loop points](#loop-points). |
| `priority` | no | Whole number, default `0`. Higher wins. |
| `volume` | no | `0`–`1`, default `1`. May be an [expression](#layers) that follows the game. |
| `volume_fade` | no | Seconds a volume expression takes to go from 0 to 1 or back, default `2`. Smaller changes are quicker. |
| `fade_in` / `fade_out` | no | Seconds, default `2`. `fade_out` is used when this track stops or is replaced. |
| `restart` | no | `true` starts the music from the beginning even if the same song is already playing, see [Switching](#switching). Only for music. |
| `enabled` | no | `false` hides the track (useful to override a track from another pack). |

### Several songs and pauses

```json
{
  "when": "in_biome('#minecraft:is_forest') && is_day",
  "music": ["mymusic:forest_1", "mymusic:forest_2", {"sound": "mymusic:forest_3", "volume": 0.8}],
  "loop_delay": [30, 90]
}
```

- `music` with a list plays **one song at a time**, in random order: every song plays once before any
  repeats, and never the same one twice in a row. (`layers` is the opposite: all sounds play at once.)
- Coming back to a track later starts with another song.
- `loop_delay` is the silence after each song. Vanilla music stays silent during it too. With `0`, the
  next song follows right away.
- `fade_in` applies when the track starts; the songs after the first one start at full volume. If the
  track is replaced, the new one starts at once, without waiting for the delay.
- The delay stands still while a jukebox pauses the music.
- During the silence `/blocksong status` shows how long it takes until the next song.

### Loop points

```json
{
  "when": "in_dimension('the_nether')",
  "music": "mymusic:nether",
  "loop_start": 12500,
  "loop_end": 96000
}
```

- The song starts from its beginning. At `loop_end` it goes on from `loop_start`, without a gap, again and again.
  Here the first 12.5 seconds are an intro that plays only once.
- Both are **milliseconds** from the beginning of the song (unlike the other times, which are in seconds) and
  both are optional: without `loop_start` it goes back to the beginning, without `loop_end` it plays to the end.
- They belong to the track, not to the sound file: another track may loop the same song differently or as a whole.
  If the song [plays on](#switching) in such a track, that track's loop points apply from then on.
- They only work for a song that repeats without a pause: a single song or `layers` (the same points for all
  of them), without `loop_delay`.
- The jump is not blended. Choose two places where the music sounds the same, for example the same beat of a
  bar. If you hear a click, move one of the points a little; fractions like `12500.25` work too.
- **F3+T** applies new points to the song that is playing. If it is already past the new `loop_end`, it
  first plays to its end.
- The loop must be at least 100 ms long. A point beyond the end of the song is ignored, with a warning in the game's log.

### Layers

```json
{
  "when": "in_dimension('overworld') && y < 50",
  "layers": [
    "mymusic:cave_base",
    {"sound": "mymusic:cave_drums", "volume": "entity_nearby('#minecraft:undead', 16)"},
    {"sound": "mymusic:cave_strings", "volume": "clamp((30 - y) / 60, 0, 1)"}
  ],
  "volume_fade": 3
}
```

- All layers start together and stay in sync all the time, also the silent ones. That way an instrument can
  join in the middle of a bar.
- A `volume` in quotes is an expression: a number (limited to `0`–`1`), or a condition (true is `1`, false
  is `0`). It is evaluated four times a second and the volume glides to the new value.
- Expressions work for the `volume` of a layer, of an alternative song and of the whole track; the track's
  volume multiplies the others.
- Layers of a loop should have exactly the same length, otherwise they drift apart.
- Every layer costs as much as a separate song, even while it is silent. `/blocksong status` shows the
  layers' volumes and the load of the audio thread.

### Ambient sounds

```json
{
  "type": "ambient",
  "when": "in_biome('#minecraft:is_forest') && is_night",
  "music": ["mymusic:owl_1", "mymusic:owl_2"],
  "loop_delay": [10, 40],
  "volume": 0.6
}
```

- Ambient tracks play over the music (also vanilla music) and never replace it. **All** whose condition
  holds play at once, up to 8; if there are more, the ones with the highest `priority`.
- They start right away and end after their condition has not held for 1 second.
- Their volume follows the Ambient/Environment slider. They go on next to a jukebox and pause with the game.
- All other fields except `restart` work as for music, including `layers`, `context` and volume expressions.
- Unlike music, where the search ends with the first match, the conditions of all ambient tracks are tested
  every time. Start them with something cheap like `in_dimension(...)`.

### Menu and credits

```json
{
  "context": "menu",
  "music": ["mymusic:title_1", "mymusic:title_2"],
  "loop_delay": 5
}
```

- `"menu"` tracks play on the title screen and everywhere else outside of a world. The music goes on while
  a world loads.
- `"credits"` tracks play during the end poem and the credits, also when opened from the options.
- They have no `when`, because conditions describe the world. All other fields work as usual; the track
  with the highest `priority` plays.
- Without such a track, vanilla's menu or credits music plays.

### Switching

To avoid flickering at biome borders, a new winner must hold for **1 second** before the music changes.
Entering or leaving a world and the credits changes it at once.

If the song that is playing is also in the new track, it **plays on** instead of starting again:

- With `["a:x", "a:y"]` by day and `["a:y", "a:z"]` by night, `a:y` plays on at nightfall. When it ends, the
  night track goes on with its own songs.
- The volume glides to the new track's within its `volume_fade`. Its `fade_in` and the old track's `fade_out`
  are not used.
- [Layers](#layers) count as one song: they play on only if the new track has exactly the same sounds in the
  same order.
- This also works between the menu, the world and the credits.
- `"restart": true` in the new track turns this off, so it always starts with a crossfade.

## Conditions

Operators: `&&` `||` `!` (or `and` `or` `not`), `==` `!=` `<` `<=` `>` `>=`, `+` `-` `*` `/` `%`,
parentheses and `condition ? a : b`. Strings use `'single'` or `"double"` quotes.

Ids and tags are those of the Minecraft version being played: in 1.21.1, for example, `#minecraft:dirt` contains
grass blocks, in 26.2 it does not. An id that does not exist is simply never found.

Ids may leave out `minecraft:`. Where tags are allowed, write them with `#`, e.g. `'#minecraft:is_forest'`.

### Variables

| Variable | Type | Meaning |
| --- | --- | --- |
| `x` `y` `z` | number | Player position |
| `time` | number | Time of day, 0–23999 (0 sunrise, 6000 noon, 12000 sunset, 18000 midnight) |
| `is_day` / `is_night` | boolean | The sky is bright / dark (both false where there's no day cycle, e.g. the Nether) |
| `raining` / `thundering` | boolean | Weather in the dimension |
| `rain_here` / `snow_here` | boolean | Rain / snow falls where the player stands |
| `sky_visible` | boolean | Nothing solid above the player's head |
| `sky_light` / `block_light` | number | Light level at the player's head, 0–15 |
| `underwater` / `in_lava` | boolean | Player's head in water / player in lava |
| `dimension` / `biome` | string | Ids, e.g. `biome == 'plains'` |
| `boss_active` | boolean | A boss bar is shown |
| `boss_music` | boolean | A shown boss bar asks for boss music (Ender Dragon) |
| `structures_known` | boolean | Structure data is available: in singleplayer, and on servers that have BlockSong too |

### Functions

| Function | Meaning |
| --- | --- |
| `in_biome(id, ...)` | Player is in one of these biomes (ids or `#tags`) |
| `in_dimension(id, ...)` | Player is in one of these dimensions |
| `in_structure(id, ...)` | Player is inside one of these structures (ids or `#tags`), see [below](#structures) |
| `entity_nearby(id, radius)` | An entity of this type or `#tag` is within `radius` blocks (1–128) |
| `entity_count(id, radius)` | How many such entities are within `radius` blocks |
| `boss(id, ...)` | A boss bar of this entity is shown, e.g. `boss('wither')`; `boss('raid')` for raids |
| `block_nearby(id, radius)` | A block of this type or `#tag` is within `radius` blocks (1–32), see [below](#blocks) |
| `block_count(id, radius)` | How many such blocks are within `radius` blocks |
| `standing_on(id, ...)` | The player stands on one of these blocks (ids or `#tags`) |
| `advancement(id)` | The player has completed this advancement, see [below](#advancements) |
| `between(v, min, max)` | `min <= v <= max` |
| `min(a, b, ...)` `max(a, b, ...)` `clamp(v, min, max)` `abs(v)` | Math |

### Structures

Only the server knows where structures are. `in_structure(...)` works in singleplayer, in worlds opened to LAN by
a player with BlockSong, and on **servers that have BlockSong installed**. On other servers it is always false.

- `structures_known` tells whether it works. Without it, characteristic blocks can serve as a guess:

  ```text
  in_structure('fortress') || (!structures_known && block_count('nether_bricks', 24) > 60)
  ```

- The player must be inside a part of the structure, such as a house of a village. Between the houses it is false.
- The server checks once a second.
- `/blocksong status` shows the structures around the player.

### Blocks

This plays portal music once a nearby End portal has been activated, because its `end_portal` blocks
appear only then:

```json
{
  "priority": 120,
  "when": "block_nearby('end_portal', 12)",
  "music": "mymusic:portal"
}
```

- Blocks count through walls and underground, up to 32 blocks away. Works on servers too.
- Common blocks tell about the surroundings: `block_count('#minecraft:logs', 24) > 60` is a dense forest.
- Block states like `lit=true` can't be tested, only the kind of block.
- BlockSong remembers where the blocks are and only looks at what changes, so asking for them all the time
  is fine. After entering a world or teleporting it takes a moment until all of them are found.
- A misspelled id is never found. Check it with `/blocksong eval block_count('...', 32)`.

### Advancements

`advancement('end/kill_dragon')` is true once the player has completed the advancement, also on servers.
This plays special music in the End until the dragon is defeated:

```json
{
  "priority": 150,
  "when": "in_dimension('the_end') && !advancement('end/kill_dragon')",
  "music": "mymusic:first_dragon"
}
```

- Every player has their own advancements: on a server, only the player who defeated the dragon has this one.
- Ids look like `story/enter_the_nether`, `nether/find_fortress` or `adventure/kill_a_mob`; data packs can
  add their own (`mypack:some/id`). In game, `/advancement grant @s only ` suggests all of them (needs cheats).
- A misspelled id can't be reported as an error, it is just always false. Check it with
  `/blocksong eval advancement('...')`.

### Order and speed

The parts of `&&` and `||` may be written in any order. BlockSong tests the cheap ones first and stops as
soon as the result is certain: in `entity_nearby('warden', 48) && y < 0` it looks for a Warden only below
`y = 0`. So adding a simple condition such as `in_dimension(...)` or `y < 0` makes a rule faster.

### Examples

```text
in_dimension('the_nether') && in_biome('soul_sand_valley')
!sky_visible && y < 0
in_structure('#minecraft:village') && is_day
entity_count('#minecraft:raiders', 64) >= 3 || boss('raid')
entity_nearby('warden', 48)
underwater && between(time, 13000, 23000)
```

## Debugging in game

| Command | Shows |
| --- | --- |
| `/blocksong status` | What plays (track, song, layers, ambient tracks), engine state and load, structures here, load errors |
| `/blocksong tracks` | Every track by priority, ✔ if its condition holds right now |
| `/blocksong vars` | Current value of every variable |
| `/blocksong eval <expression>` | Evaluates any expression now, e.g. `/blocksong eval in_biome('#minecraft:is_ocean')` |
| `/blocksong help` | All functions and variables |
