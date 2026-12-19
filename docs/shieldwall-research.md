# Elements: ShieldWall — Research (24 Oct 2026)

## Existing anti-cheats for NeoForge 1.21.1

| Mod | Side | License | What it does | Notes |
| --- | --- | --- | --- | --- |
| AntiXray (DrexHD) | Server | MIT | Hides ores in chunk data (port of Paper's engine), modded ores via `#c:ores` | ~1.5M downloads, 740 packs |
| BetterGuard (SOLEA PIXEL) | Server | not stated | Movement, combat, world, x-ray decoys, bad packets; STRICT / NORMAL / LENIENT | ~3K downloads, v0.5, nothing about modded movement |
| X-Shield | Server | not stated | Reads client mod list and packs on join, alerts ops | Says it isn't a real anti-cheat |
| Fiw AntiCheat | Server + client | custom, non-commercial | Mod allow/block lists, pack audit | ~8.5K downloads |
| Trusted Clients (ex-EZAC) | Server + client | MIT | Mod allow/block lists | Forge/Fabric only |
| Basalt Neo | Server + client | All Rights Reserved | Client mod and pack file hashes | ~100 downloads |
| Pixel's AntiCheat | Server + client | not stated | Mod lists, pack scan | Basic |
| NeoAC | Server | MIT | Mod id and hash checks | Alpha |
| Grim | Server | GPL-3 | Best movement simulation | Paper/Fabric only. No code can be copied |

## Findings

- NeoForge 1.20.4+ does not send the client's mod list to the server, so a client part is needed to see client mods (ModListObserver stopped working for this reason).
- Every mod-list checker says a custom client can lie. Mod checks stop casual cheating only.
- Server-side checks on modded servers cause false alerts from riding, contraptions, teleports and movement items. No NeoForge anti-cheat handles this.

## Vulcan (Paper)

- Paid, closed source (Frap Development); terms forbid decompiling and reverse engineering. Spigot, Paper, Purpur, Pufferfish; Folia experimental; Fabric unsupported; no Forge/NeoForge. Needs PacketEvents.
- Checks: combat (aim, auto-block, auto-clicker, criticals, hitbox, kill aura, reach, velocity), movement (boat fly, entity speed, elytra, fast climb, flight, Jesus, jump, motion, no-slow, speed, sprint, step, strafe, wall climb), player (bad packets, Baritone, crash, fast break, fast place, fast use, ground spoof, hacked client, inventory, ping spoof, scaffold, timer, tower).
- Doesn't catch: X-ray, phase (partly), blink, hitting through walls.
- Features: silent flagging by default, setbacks per check, per-check bypass permissions, ban waves ("Judgment Days"), punishment logs, freeze, client brand alerts, Discord alerts.
- Says non-vanilla movement and above-vanilla effects/enchantments cause false flags.

## Vanilla 1.21.1 checks (from source)

- `handleMovePlayer`: "moved too quickly" past 100 (300 elytra) squared blocks per packet; "moved wrongly" at 0.0625 into blocks; on-ground flag taken from the client.
- Fly kick after 80 floating ticks, only when `allow-flight=false`.
- Entity reach `entity_interaction_range` + 1.0 (closest corner); block reach `block_interaction_range` + 1.0.
- Block break accepted at 70% of expected progress (`ServerPlayerGameMode`).
- `ClientboundPingPacket` only used in the configuration phase (id 0, NeoForge); `handlePong` is empty in play, free for transactions.
- 1.21 attributes: movement_speed, jump_strength, step_height, gravity, safe_fall_distance, sneaking_speed, block/entity_interaction_range, block_break_speed, submerged_mining_speed, water_movement_efficiency, movement_efficiency.

- Vehicles: `handleMoveVehicle` has its own "moved too quickly" and "moved wrongly" checks; the floating-vehicle kick also only runs with `allow-flight=false`.
- Sprint rules (`LocalPlayer`): can't start while using an item, blind or gliding; stops when food ≤ 6 (unless riding or may fly) or with no forward input.
- `Abilities.flyingSpeed` defaults to 0.05.
- Entity tracking per player: `ChunkMap.TrackedEntity.updatePlayer(ServerPlayer)`.

## NeoForge 21.1.250

- `NetworkRegistry.initializeNeoForgeConnection(ServerConfigurationPacketListener, Map<ConnectionProtocol, Set<ModdedNetworkQueryComponent>>)`: the server receives every channel the client registered. `NetworkRegistry.hasChannel(...)` checks one.

## AntiXray config

- `engineMode` 1, 2 or 3 (3 recommended). `hiddenBlocks` takes blocks and tags (`#c:ores`). `replacementBlocks` (modes 2/3) is obfuscated but not used as decoys; the overworld default includes `chest`. Per-world sections, `!` removes entries.

## Approved-mod sources

- Modrinth: public hash lookup `POST /v2/version_files` (sha1 or sha512). No token for reads. 300 requests a minute per IP. Needs a unique User-Agent.
- CurseForge Core API (fingerprint matching): needs a key from an application reviewed by Overwolf. Keys can't be shared or shipped in a mod.
- CurseForge author API token: upload API only (upload-file, update-file, game versions). No lookup or search.
- CFWidget (`api.cfwidget.com`): free, no key. Returns a project's files with id, name, filesize, versions, type, upload date. No hashes. Lookup by project id or `minecraft/mc-mods/<slug>`. No enforced rate limit, asks for a few requests a second at most. Run by volunteers, no formal terms.
- CurseMaven: free Maven front for CurseForge files (`curse.maven:<slug>-<projectId>:<fileId>`), used to download a file once and hash it.
- Scraping curseforge.com: behind Cloudflare, and CurseForge wants third-party access through the official API. Not used.

## VPN / datacenter detection

- X4BNet `lists_vpn` (github.com/X4BNet/lists_vpn): MIT license, built from hosting and VPN ASNs by GitHub Actions; `output/datacenter/ipv4.txt` 44,505 ranges and `output/vpn/ipv4.txt` 10,942 ranges (checked 28 Oct 2026, last commit that day). The legacy root `ipv4.txt` path is being removed in 2026; use `output/`.
- 28 Oct 2026: `151.240.105.48` (tried to join Tenko as x_StormRage_x with an invalid session) is GSL Networks Pty Ltd, AS137409; ipinfo.io says Union City NJ, ipwho.is says Des Moines IA ("Private Customer"). Matched by the datacenter list range `151.240.104.0/22`.

## Sources

- https://github.com/DrexHD/AntiXray
- https://modrinth.com/mod/anti-xray
- https://www.modpackindex.com/mod/109848/betterguard
- https://moddex.gg/mod/betterguard
- https://www.modpackindex.com/mod/100726/x-shield-anti-cheater
- https://www.mado-hosting.com/en/minecraft-mods/fiw-anticheat
- https://moddex.gg/mod/ezac
- https://www.curseforge.com/minecraft/mc-mods/basalt-neo
- https://www.modpackindex.com/mod/118308/pixels-anticheat
- https://www.mado-hosting.com/minecraft-mods/neoac
- https://github.com/GrimAnticheat/Grim
- https://www.modpackindex.com/mod/36288/modlistobserver
- https://docs.modrinth.com/api/
- https://docs.modrinth.com/api/operations/versionsfromhashes/
- https://support.curseforge.com/support/solutions/articles/9000208346
- https://support.curseforge.com/support/solutions/articles/9000197321-curseforge-api
- https://cfwidget.com
- https://api.cfwidget.com/238222
- https://github.com/CurseForgeCommunity/CurseForge.ApiProxy
- https://speedgot.ajg0702.us/resources/83626
- https://github.com/X4BNet/lists_vpn
