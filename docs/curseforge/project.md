# Nomad

**Summary**

Follow a moving beacon through Hytale while creatures grow stronger and the terrain shifts around you.

**Description**

Find Nomad on your Adventure map. On the default Easy settings, the beacon moves at 0.01 blocks per second and its safe radius covers spawn for roughly 3 hours and 20 minutes. Use that time to build workbenches and chests and pack supplies before you follow the HUD direction. The farther you stray, the stronger nearby creatures can become and the more likely nearby terrain is to change. Active play time and distance from spawn also affect creature difficulty.

The beacon travels in a straight line by default. Operators can switch to a comet orbit, zigzag, random route segments, or a fixed point. Hunters appear one at a time, and higher pressure can shorten the round. Use `/nomad` or `/nomade` as an operator to adjust difficulty and preview how time and distance affect the HUD. Easy, Standard, and Hard JSON profiles can be shared across worlds. The HUD and menus support English and Brazilian Portuguese.

**Optional chest seals**

Turn on Chest Seals in `/nomad` to make staying behind riskier. When a stocked chest is marked, nearby players get its coordinates and a configurable warning. Empty it in time to avoid the seal. If it seals, use the chest and stay within three blocks to recover access, or wait for the seal to expire. A cooldown gives players time to retrieve the items. The seal leaves the chest and its contents in place.

**Installation and save care**

This version targets Hytale **0.8.3**. For single-player, place the JAR in `UserData/Mods` and enable Nomad for your world. On a dedicated server, place it in `mods`. The mod runs in the world named `default` unless you change the configured worlds.

Back up existing saves before enabling or updating Nomad. The mod can permanently turn solid terrain and built blocks into air, water, or lava. Empty chests and workbenches can be affected. Terrain conversions skip stocked chests, workbenches in use or holding materials, and unrecognized block entities. You can turn off individual conversions in the menu by setting their probability to zero.

The Nomad Hunter derives from [PvPArena](https://github.com/KevinAssis/PvPArena).

Report bugs or request help on [GitHub Issues](https://github.com/KevinAssis/Nomade/issues).

**Project settings**

- Game and class — Hytale → Mods
- Suggested category — Gameplay. Choose the equivalent category offered by the console.
- License — MIT
- Source — https://github.com/KevinAssis/Nomade
- Issues — https://github.com/KevinAssis/Nomade/issues
