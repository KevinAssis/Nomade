# Nomad (Nômade)

[Leia em português](README.pt-BR.md)

Follow a moving beacon in **Hytale 0.8.3**. Straying from it makes nearby creatures stronger and can turn solid blocks into air, water, or lava. Active play time and distance from world spawn can also make creatures stronger, even close to the beacon.

## Install and play

1. Download the JAR from [CurseForge](https://www.curseforge.com/hytale/mods/nomad-nomade) or [GitHub Releases](https://github.com/KevinAssis/Nomade/releases/latest).
2. For single-player, place the JAR in `UserData/Mods` and enable Nomad in the world's settings. For a dedicated server, place it in the server's `mods` directory. Remove the previous Nomad JAR before starting.
3. Enter the world in Adventure mode, open the map, and locate **Nomad Beacon**. The HUD shows how far away it is, which way to head, and what happens as you fall behind.

Nomad applies by default to the world whose internal name is `default`. The HUD, settings, and map marker support English and Brazilian Portuguese. Players can use the HUD and play without operator permissions.

**Back up existing saves before enabling or updating Nomad.** Conversions permanently change terrain and player-built blocks, including eligible empty chests and workbenches. Stocked chests are protected from terrain conversions. Benches in use or holding materials and block entities whose contents Nomad cannot inspect are also protected. Set the conversion's `probability` to `0` to disable it.

## Commands and configuration

| Command | Who can use it | Action |
| --- | --- | --- |
| `/nomade` or `/nomad` | Hytale operators (`hytale:Admin`) | Open Nomad settings |
| `/op self` | Single-player world owner | Grant yourself operator access using Hytale's built-in command |

Use **Save and apply** to validate and apply your changes while the world runs. If another operator saves first, reload the menu before saving. **JSON Profiles** exports settings and drafts or imports a profile into the current world. Profiles live in `UserData/NomadeProfiles` for single-player and `mods/KevinAssis_Nomade/profiles` on a dedicated server. They carry settings between worlds. Active time and beacon progress belong to each world.

The server creates `mods/KevinAssis_Nomade/nomade.json`. Missing keys inherit values from the [default configuration](src/main/resources/nomade-defaults.json). Restart the server after making manual changes. The per-world `Nomade-beacon.json` stores the active clock and beacon position. Keep both files when updating.

| Setting | What it controls |
| --- | --- |
| `worlds` | Internal names of the worlds in which the mod runs |
| `beacon` | Safe radius, distance scaling, and movement. Routes include straight, comet, zigzag, random legs, and stationary |
| `creatures`, `hunter` | Creature stats, spawn rates, and the Nomad Hunter's appearances and equipment |
| `progression` | Additional difficulty based on active time and distance from spawn |
| `blocks` | Terrain conversion rules and optional chest seals |
| `hud` | Visibility, corner, margins, and width |

## Chest seals

Chest seals are off by default. To enable them, an operator can open **Chest seals** in `/nomad` and set **Probability** above zero. The rule rolls at its own interval and uses a separate distance curve. It applies to stocked chests within the configured block radius of Adventure players outside the beacon's safe zone.

A nearby player receives a warning with the chest coordinates and a countdown. Empty the chest before the timer expires to prevent the seal. After the warning, a sealed chest cannot be opened or broken directly by a player. Use the chest and stay within three blocks until the recovery finishes, then open it normally. Leaving, dying, or disconnecting interrupts recovery. The seal also expires on its own and a cooldown protects the chest from being marked again while you empty it. Nomad keeps the chest and its inventory in place throughout.

See the [Portuguese configuration reference](README.pt-BR.md) for curve formulas, equipment tiers, and JSON examples.

## Build and test

Use Java 25 and the server JAR from Hytale 0.8.3.

```sh
export HYTALE_SERVER_JAR=/path/to/Server/HytaleServer.jar
./gradlew compileJava
./gradlew build
./scripts/test-local.sh
```

The JAR is in `build/libs/`. The smoke script instruments a temporary copy of the plugin and starts an isolated server on `127.0.0.1:5579`. Set `NOMADE_TEST_PORT` to choose another port and `HYTALE_ASSETS` to select a specific `Assets.zip`.

Nomad is licensed under the [MIT License](LICENSE). Its hunter derives from [PvPArena](https://github.com/KevinAssis/PvPArena). The Gradle Wrapper is distributed under its [Apache 2.0 license](gradle/wrapper/LICENSE.txt). The build uses the installed Hytale server API and references assets from the game.

Report issues on [GitHub](https://github.com/KevinAssis/Nomade/issues).
