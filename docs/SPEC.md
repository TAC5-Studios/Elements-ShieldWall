# Elements: ShieldWall — Spec

Status: 1.21.1 built and tested (17 Dec 2026). Research in `shieldwall-research.md`. Design settled 3 Dec 2026: the section below overrides anything in the older sections that disagrees with it. "As built" at the end lists where the 1.21.1 build differs from the older sections.

## Settled design (3 Dec 2026)

### Core
- Server-side only. No client companion mod, not even shipped in the modpack (players would delete it, and a required client mod scares off honest players).
- Minimal resources. Tracks and logs violations. Automatic actions are scaled to severity levels 1 (least, e.g. flying without elytra or creative) to 5 (most egregious).
- Anything installed on the server that legitimately changes speed or flight (e.g. Crystal Tools, grappling hooks) is never flagged. Bypass/exemption handling covers these.
- Redundancy: every check double/triple-checks its own result before acting. The probe is re-run 2-3 times, failed Modrinth/CurseForge lookups are retried (an outage never counts as "no match"), the brand is confirmed on a second read, and behaviour flags are re-checked against lag and server-granted abilities. A clean player with a non-server mod list must never be jailed on login.
- Confirmed cheats and unapproved mods still act straight away. No watch mode, no two-signal rule.

### Levels and strikes
- Flags needed for a strike (within 5 min, configurable per check, flags fade over time): L1 8-10, L2 6-7, L3 4-5, L4 3-4.
- Levels 1-4 use 3 strikes:
  1. verbal warning
  2. written warning, kept on record (survives restarts)
  3. automatic kick / temp ban
- Strike counts are per level and never stack across levels.
- Strike expiry after clean play: L1 1-3 days, L2 4-7 days, L3 15 days, L4 30 days.
- Temp ban ladder: kick, 1 hour, 1 day, 7 days, 30 days. The first temp ban starts at the step matching the infraction level (L1 kick, L2 1 hour, L3 1 day, L4 7 days). Each repeat strike 3 moves up one step, max 30 days.
- Level 5: no strikes. The player is jailed automatically, can only message admins (OP 3/4), and evidence is saved. Admins review: genuine = permanent ban, false alarm = release and clear. Only level 5 can end in a permanent ban.
- Punishments go through the installed moderation mod: Elements: Nexus moderation when present, otherwise the server's own moderation platform.
- Player-facing messages only say "you were flagged". They never name the check. Staff records show full detail.

### Level table (draft, every entry movable in config)
| Level | Covers |
| --- | --- |
| 1 | Minor movement: fly, speed, no-fall, step, jesus, timer |
| 2 | Light combat/building: reach, autoclicker, fast break/place, no-slow; combat logging |
| 3 | Clear cheating: killaura, aimbot, scaffold, nuker, x-ray patterns/decoy ores, ESP, auto-totem |
| 4 | Dupes, illegal items, economy exploits, ban-dodging alts |
| 5 | Crash/lag exploits, impersonation, server attacks, repeat offender after a 30-day ban |

- VPN: a known commercial VPN is L1-2, warning only, never a ban ("we detected a VPN, please reconnect without it"). A VPN used to impersonate or run cheat clients is L4-5. Unregistered or unknown third-party VPNs are targeted the most.
- Combat logging (L2) counts only for a clean quit mid-fight. Timeouts and connection resets don't count.

### Join-time checks (before the player is let in)
- **Brand check**: allowlist `neoforge` only (NeoForge-only mod for now).
- **Handshake fingerprint**: compare the network channels the client announces against the server's own pack. NeoForge 1.21.1 clients send no mod list, so channels are all a server-only mod can see. Unknown channels are looked up on Modrinth and CurseForge (CFWidget). Found = automatic bypass (shaders, zoom, minimaps and so on). Zero return = automatic jail plus an immediate staff alert.
- **Sign probe**: sign-translation trick (CheckHacks-style idea, own code) runs as a join-time check.

### Records and staff tools
- Every infraction is recorded in full, verbal warnings included, with level and strike number.
- Records live in the mod's own file storage, one file per player, named by username with the nickname beside it. The UUID is tracked internally but never shown or rewritten in game or in file names.
- Staff tools (pardon/clear strikes, record lookup, bypass node) are OP 3 and OP 4 only. Nothing below Senior Admin sees them.
- **Infraction web page**: search a player and pull up their full history; pardon and clear strikes. Reuses the Nexus editor flow (one-time link, GitHub Pages, encrypted Cloudflare relay), OP 3/4 only. Unlike Nexus there is no in-game confirm: changes are confirmed on the page and apply to the server automatically.
- Backups: one rolling backup per file, overwritten each time (no pile of .bak files).

## Basics

- Mod id `elements_shieldwall`, package `com.tac5studios.elementsshieldwall`, folder `elements-shieldwall`.
- NeoForge 1.21.1, `minecraft_version_range=[1.21.1]`, `neo_version_range=[21.1.0,21.2)`.
- Server-side only (see Settled design). The server does all the checking; there is no client part.
- Works stand-alone. No other Elements mod is needed.
- Config folder `config/elements_shieldwall/`. Only the `features.toml` switches need a restart. Every other file reloads with `/shieldwall reload`.
- Nothing is copied from Grim (GPL-3), Vulcan (closed source, reverse engineering forbidden), BetterGuard (no license stated) or any other anti-cheat. Only general ideas are shared; all code is written from scratch.
- X-ray hiding is not handled here. AntiXray (server-side, MIT) already does it well. This mod only adds mining-pattern alerts as a backup (3.9).
- Built and proven on 1.21.1 first. The checks sit on Minecraft's packet handlers through mixins, so every port to another Minecraft version needs the mixins checked and the limits tuned again. No port until 1.21.1 has run with actions on for a while.

---

## 1. What vanilla already does (1.21.1 source)

The checks are built on top of these, not instead of them.

| Vanilla behaviour | Where | Gap a cheat can use |
| --- | --- | --- |
| "Moved too quickly": rejects a move more than 100 (300 on elytra) squared blocks past the expected motion per packet | `ServerGamePacketListenerImpl.handleMovePlayer` | Very loose. Speed hacks at 2x or 3x pass |
| "Moved wrongly": rejects moves that end more than 0.0625 inside blocks | same | Covers most phase/no-clip. Kept as is |
| Fly kick after 80 ticks floating | `tick()`, `clientIsFloating` | Only active when `allow-flight=false`. Most modded servers set it to `true`, which turns it off completely |
| Ground state taken from the client | `setOnGroundWithMovement(packet.isOnGround())` | No-fall: the client says it's on the ground and takes no fall damage |
| Entity reach: interaction range + 1.0 block, closest corner | `handleInteract`, `canInteractWithEntity(aabb, 1.0)` | Reach up to about 4 blocks passes |
| Block reach: block range (4.5) + 1.0 | `handleUseItemOn`, `handlePlayerAction` | Reach up to 5.5 passes |
| Block break: accepted at 70% of the expected progress | `ServerPlayerGameMode` (`f1 >= 0.7F`) | Speed-mine hacks breaking at 70–99% pass |
| NaN / infinite positions kicked | `containsInvalidValues` | Covered |
| Flying ability can only be set if allowed | `handlePlayerAbilities` | Covered |
| Item use (eating, bows) timed by the server | `LivingEntity` | Fast-eat is not possible. No check needed |

---

## 2. Mod check

### 2.1 Client report

- When the player connects, a NeoForge configuration task (`RegisterConfigurationTasksEvent` / `ICustomConfigurationTask`) asks the client part for a report. The player can't enter the world until the task finishes or times out.
- The report covers every mod NeoForge actually loaded (from `ModList`, not just a scan of `mods/`), so mods inside other jars (jar-in-jar), mods loaded from other folders and Fabric mods loaded through a bridge are all listed. For each: mod id, version, file name, size, SHA-1 and SHA-512.
- Also reported:
  - every active resource pack's name and SHA-512
  - every shader pack file in `shaderpacks/` and which one is active, when a shader mod is loaded (x-ray shaders exist)
  - Java agents in the JVM start arguments (`-javaagent`), read through `RuntimeMXBean`. Cheats injected as agents never show in the mod list. Any agent not on `allowed_agents` runs `agent_action` (`alert` until tested on Tenko Test, then `kick`). Some launchers add their own agents; those go on `allowed_agents` by file hash.
- The client also sends a short random nonce and the report's own hash, so a replayed report from another player is caught.
- **Channel cross-check.** During login NeoForge tells the server every network channel the client has registered (`NetworkRegistry.initializeNeoForgeConnection`, read through a mixin). Every channel's namespace must belong to a mod in the report. `minecraft`, `neoforge` and `c` are always fine, and `channel_aliases` maps namespaces that differ from their mod's id (filled in during testing from what honest clients send). A channel from a mod the report leaves out means the report is lying, and `report_mismatch_action` runs (`alert` until the aliases are complete, then `kick`). Channels are matched against the blocklist too, so a cheat mod that registers a channel is caught even with a faked report.
- **Version match.** For every mod the server also runs, the report must list the same version the server loaded (NeoForge's own network check only compares channel versions, not mod versions). A report written by hand gets these wrong; a mismatch runs `report_mismatch_action`.
- **Client fingerprint.** A hash of the report's personal part (mods, resource packs and shader packs the server doesn't require, with their file hashes) is saved per account. Used to spot alts on other networks (3.14). Accounts using only the server's modpack share the same fingerprint, so pack-only fingerprints are never compared.
- NeoForge 1.20.4+ doesn't send the client's mod list on its own, which is why the client part is needed.
- No report within `report_timeout_seconds` (default 10):
  - `require_client = true` (default): kicked, with a message to install the mod or the server's modpack.
  - `require_client = false`: let in, staff alerted.
- Limit: a fully custom client can still fake the report and its channels. The mod check, the channel cross-check and the approved check stop everything short of that. Section 3 catches what gets past.

### 2.2 Cheat blocklist

- `blocklist.toml` lists cheat mods by mod id, network channel and SHA-512 (SHA-1 also accepted). Hash matching catches renamed jars. A cheat recompiled with a new id and hash gets past the blocklist, which is why the approved check (2.3) is on in strict mode.
- The built-in list covers known cheat mods for NeoForge 1.21.1: free cameras, x-ray, ESP/tracers, kill aura and auto-clickers, schematic printers, movement hacks, pathing bots. Every built-in entry is checked against the real published jar during the build; only confirmed ids and hashes go in.
- Blocked resource packs by name keyword and SHA-1 (x-ray packs).
- Owners can add entries and turn built-in ones off.
- Action: `kick` (default), `alert`, or `command`.
- **Remote blocklist** (optional, `remote_blocklist`): `remote_url` in `blocklist.toml` points to an HTTPS file in the same format (for example a raw GitHub file). It's downloaded on server start and on `/shieldwall reload`, and a copy is kept in `blocklist_remote.cache` for when it can't be reached. Entries need a hash; id-only entries from the feed are alert only. The owner's own entries and turned-off entries always win.

### 2.3 Approved-mod check (`approved_check`)

Every client jar must be a real published release on Modrinth or CurseForge, or be on the server's allow list. A changed jar (cheat code added to a real mod) has a new hash and is never found, so it can't pass as the real mod.

`mode` in `modcheck.toml`:
- `strict` (default): approved check on, `accept_unverified = false`, `pending_action = kick`, `unknown_action = kick`. Nothing joins until every jar is confirmed. Use `/shieldwall allowpack` on the server's modpack once so normal players are never held up.
- `normal`: unknown jars let in and sent to review, staff alerted.
- `custom`: every setting below used as written.

For each jar, in order:

1. **Saved result** in `approved.json` (by SHA-512). Answered right away.
2. **Allow list** (`allowlist.toml`): hashes or mod ids the owner allows by hand. `/shieldwall allowpack` adds every jar of a modpack folder in one go.
3. **Modrinth**: `POST /v2/version_files` with `algorithm: sha512`, many hashes per call. No key. User-Agent `ElementsShieldWall/<version> (server)`. Under the 300 a minute limit.
4. **CurseForge**:
   - Project found on CFWidget (`api.cfwidget.com/minecraft/mc-mods/<slug>`). Slug tried from the Modrinth project, then from the mod's display name, then from `projects.toml` (owner's mod id → project id map).
   - Jar matched against the project's file list by file name and size.
   - That file downloaded once through CurseMaven and hashed. A matching SHA-512 confirms it. If the download is refused (author turned off third-party downloads), the result is `curseforge-unverified` (name and size match only; a changed jar can be padded to the same size). It goes to review unless `accept_unverified = true`. Once staff approve it, its hash is saved, so it's only asked once.
   - One CFWidget request at a time, at most a few a second.
5. **Not found**: goes to the review list for staff, and `unknown_action` runs (`kick` with "this mod is waiting for staff approval", or `allow`).

Rules:

- The blocklist always wins.
- Lookups run off the server thread. The player waits in the configuration phase up to `lookup_timeout_seconds` (default 20). After that, `pending_action`: `kick` (strict; "try again in a minute") or `allow` (result applied when it arrives).
- If Modrinth or CFWidget can't be reached, nothing fails. Jars stay pending and are checked again.
- Optional `curseforge_api_key`. When set, CurseForge fingerprint matching replaces CFWidget + CurseMaven. Each owner uses their own key; none is shipped.

### 2.4 Client brand

- The brand the client sends (`neoforge`, `vanilla`, `fabric`, a cheat client name) is recorded.
- A brand that can't join this server normally (anything other than `neoforge` on a NeoForge server with required mods) is alerted.
- Brands are easy to fake, so this is alert only, never an action.

### 2.5 Login protection

Runs before the player is in the world, on the login threads, so it costs the server thread nothing.

- **Impersonation alerts.** When the sign-in check fails ("Username '...' tried to join with an invalid session"), the name and IP are recorded. Not counted when Mojang's sign-in servers are down (vanilla's separate `authservers_down` branch).
  - Staff and OP names (anyone with `shieldwall.alerts`, or on the server's op list): staff alerted right away with the name and IP, and the IP is banned (vanilla IP ban) after `impersonation_ban_after` tries (default 1).
  - Other names: logged; alerted and IP-banned after `impersonation_ban_after_player` tries within an hour (default 3).
  - The ban reason says which name was tried. Uses vanilla's `banned-ips.json`, so it works with any ban mod.
- **Login flood limit.** At most `max_logins_per_minute` (default 5) login attempts per IP and `max_logins_total_per_second` (default 20) for the whole server. Extra attempts are dropped before the sign-in check runs, so scanner bots and join spam can't use up login threads. Not a ban; the counter clears after a minute.
- **Staff login guard.** A staff account (permission `shieldwall.guard`, or OP) that joins from an IP it hasn't used before, from a new country, or from a hosting/VPN range is frozen (no moving, chat, commands or inventory) until it runs `/shieldwall verify <pin>`. Wrong PIN 3 times: kicked and staff alerted. PINs are set per player with `/shieldwall pin set <player>` (console or OP 4), stored hashed (never in plain text), and known IPs are remembered for `guard_trust_days` (default 30). Stops a stolen staff account even when Mojang's sign-in passes.
  - Country comes from the optional lookup service in `vpn.toml` when set; without it, only new IPs and hosting/VPN ranges trigger the guard.

---

## 3. Server-side checks

### 3.1 How the checks stay accurate on a modded server

**Transactions (latency compensation).**
- The server sends a vanilla ping packet (`ClientboundPingPacket`) right after any packet that changes how the player can move, and records the id. When the matching pong comes back (`ServerboundPongPacket`, handled through a mixin on `handlePong`), the server knows the client has applied the change.
- Vanilla only uses ping during the configuration phase (NeoForge sends id 0 there), so play-phase pings are free to use. Ids come from a reserved negative range.
- Packets wrapped this way: player velocity (`ClientboundSetEntityMotionPacket`), teleports (`ClientboundPlayerPositionPacket`), attributes, abilities, effects, explosions, passengers, block changes near the player.
- Until the pong arrives, both the old and new state count as legal. This is what stops lag from causing false alerts.
- Closing the loophole this opens (a cheat holding pongs back so both states stay legal forever):
  - A pong late by more than `max_transaction_wait` (default 2 s, or 3× the player's normal ping, whichever is higher) ends the "both legal" window: only the new state counts and the player is flagged (Transaction delay, 3.6).
  - Pongs must come back in the order sent. Out of order, unknown ids or duplicate pongs are bad packets.
  - Answering a pong but ignoring the change it was wrapped around (taking no knockback, keeping old speed) is caught by the check for that change (velocity, speed).
  - Lag compensation rewinds at most `max_rewind_ms` (default 400 ms). Faking a higher ping gives no more room than that.

**Automatic mod compatibility.**
- Any mod that changes a player's motion on the server has to send one of the packets above. Because every one of them is wrapped, motion caused by other mods (launchers, grappling hooks, knockback, dashes run on the server) is legal automatically. No per-mod setup needed.
- No check uses fixed vanilla numbers; see 3.7 for modded gear.
- All limits come from attributes (`movement_speed`, `jump_strength`, `step_height`, `gravity`, `safe_fall_distance`, `sneaking_speed`, `block_interaction_range`, `entity_interaction_range`, `block_break_speed`, `submerged_mining_speed`, `water_movement_efficiency`, `movement_efficiency`). Mods that change speed, jump or reach through attributes are handled automatically.
- Block breaking uses `getDestroyProgress`, which runs NeoForge's break-speed event, so modded tools and enchantments count.

**What still needs a list.**
- Client-side movement from mods (a double jump done on the client that only tells the server through the mod's own packet). `exempt_mods.toml` lists those mods' network channels. Each entry says exactly what one packet allows, never a blanket skip: for example `extra_jumps = 1`, `speed_bonus = 0.3` for `ticks = 10`. So a cheat spamming that channel only ever gets what the real mod gives, and the channel's rate limit (3.6) caps how often. An entry only counts for players whose report has that mod.
- Moving platforms: players on Create contraptions, trains and similar. `moving_entities` in `exempt_mods.toml` lists entity types (Create contraptions by default). Only while the player's box is touching the entity's collision shape (or within `platform_margin`, default 1 block), the entity's own motion is taken off the player's motion, and the normal checks run on what's left. Standing next to a contraption gives nothing.
- Built-in entries are added and tested for the movement mods on Tenko during the build.

**Fixed exemptions.**
- Every exemption comes from the server's own state, never from something the client says. A client can't put itself into an exempt state ("disabler" cheats): riding is the server's passenger link, elytra flight is the server's fall-flying flag, and so on.
- Riding: the player's own movement checks are skipped, but the vehicle is checked instead (Vehicle, 3.3). `ride_grace_ticks` (default 10) after getting off.
- Creative and spectator.
- Elytra flight (the Elytra check runs instead), riptide, sleeping, dead or respawning.
- First `join_grace_ticks` (default 40) after joining or changing dimension. Packet, reach and combat checks still run during grace; only movement is skipped.
- Any `/shieldwall exempt` or API exemption. Every exemption is logged with who or what set it.
- Flying players (`mayfly`) skip the fly check, but their flying speed is still checked against the server's `flyingSpeed` ability value.

**API.**

```text
ShieldWallAPI.exempt(player, Check.SPEED, 40, "mymod:dash");
ShieldWallAPI.exemptAll(player, 20, "mymod:teleport");
ShieldWallAPI.violations(player, Check.REACH);
```

Small class, no hard dependency. Other mods check `ModList.isLoaded("elements_shieldwall")` first.

**Hooks.** NeoForge has no movement or packet events for these, so the checks run from mixins (all names checked in the 1.21.1 source):
- `ServerGamePacketListenerImpl`: `handleMovePlayer`, `handleMoveVehicle`, `handleInteract`, `handleAnimate`, `handlePlayerAction`, `handleUseItemOn`, `handleUseItem`, `handleContainerClick`, `handleContainerButtonClick`, `handleSetCarriedItem`, `handlePlayerCommand`, `handlePlayerInput`, `handleSetCreativeModeSlot` (illegal items), `handleEditBook`, `handleSignUpdate` (oversized text), `handleRenameItem`, `handlePlaceRecipe`, `handleSelectTrade` (inventory and illegal items), `handleCustomPayload` (mod channel abuse).
- `ServerCommonPacketListenerImpl`: `handlePong`, `handleKeepAlive`, `handleCustomPayload`.
- `ServerLoginPacketListenerImpl`: `handleHello` (login flood limit, VPN check) and the sign-in thread's failed-sign-in branch (impersonation alerts, 2.5).
- `ChunkMap.TrackedEntity.updatePlayer` (anti-ESP) and the chunk sender (decoy ores, 3.9).

What a hook does: by default it only reads state. When a check's `prevent` is on (3.2) it cancels the cheating action itself (the hit, break, place, packet or item), and a movement check with `setback` moves the player back. Nothing else in vanilla's handling is changed.

**High-ping players.** Lag compensation rewinds at most `max_rewind_ms` (400 ms). For a player whose real ping (keep-alive and transaction latency agreeing, so not spoofed) is above that, reach, hitbox and hit-through-walls get extra room scaled to the ping past the cap (`high_ping_reach_per_100ms`, default 0.25 blocks per 100 ms, at most `high_ping_max_extra`, default 1.0 block), and their alerts say "high ping". Movement checks already wait on transactions, so they need no change. A faked high ping still shows up in ping spoof (3.6) and gets no extra room.

**Server lag.** The average tick time over the last 5 seconds is tracked. Above `lag_pause_mspt` (default 75 ms), every check keeps flagging and logging, and prevention and setbacks keep working, but kicks, commands and ban wave entries are held until it's back under the limit for `lag_resume_seconds` (default 10). Flags made during lag are marked "server lag". Held actions aren't dropped: when lag ends, they run for any player still over `action_at`, so a cheater can't build a lag machine to switch punishments off. This stops one lag spike from kicking half the server.

**Bedrock players** (only matters if Geyser is ever added). Bedrock clients move by different rules. When Geyser is installed, players its own API marks as Bedrock (never a client brand or name prefix, which Java players could fake) skip the movement and combat checks listed in `bedrock_skip` (default: all movement, reach, hitbox, criticals). Mod check doesn't apply to them.

**Cost.** Each check is a few sums per packet. Collision lookups only near the player's box. Position history is a 40-tick ring buffer per player. Nothing runs per tick for players who aren't moving. Full rules in section 10.

### 3.2 Viability

Each check has a rating:

- **Strong**: hard to beat, very few false alerts. Can be used for actions.
- **Medium**: catches common cheats, some edge cases. Actions allowed with higher limits.
- **Weak**: a hint only. Marked experimental: alert and log only, actions are locked off until the owner sets `allow_actions = true` for that check.

**Prevention.** Flagging alone lets a cheater keep the advantage until staff act. So every check that can undo the cheat does it on the spot, as soon as the action goes over the limit (not when the violation level gets high), with no punishment attached:

| Check | Prevented by |
| --- | --- |
| Reach, hitbox, auto-block, kill aura (multi-target, no swing) | The hit is cancelled: no damage, no knockback |
| Criticals | The hit counts as a normal hit |
| Fast break, nuker, block reach | The break is cancelled and the block sent back to the client |
| Fast place, scaffold, block reach (place/use) | The place or use is cancelled and the block sent back |
| Speed, fly, jump, step, Jesus, no-slow, fast climb, timer, blink, vehicle | Setback to the last legal position |
| Ground spoof | The fall damage is applied |
| Velocity | Setback to where the knockback should have put the player |
| Bad packets, mod channel abuse | The packet is dropped |
| Illegal items | The item is removed (backup kept) |

`prevent` per check in `checks.toml`: on by default for Strong checks, off for Medium (turn on after tuning), locked off for Weak.

### 3.3 Movement

| Check | How it works | Exempt / careful | Rating |
| --- | --- | --- | --- |
| **Speed** | Works out the most horizontal speed possible this tick from the previous tick's motion and vanilla movement rules: ground friction (block slipperiness × 0.91), ground acceleration from `movement_speed` scaled by friction, air acceleration 0.02 (0.026 sprinting), sprint-jump boost 0.2, water/lava drag, soul sand, honey, cobweb, powder snow. Uses the `movement_speed` attribute, so Speed effects and modded speed boosts are already included. A small buffer for rounding. Going over adds to a balance that drains when under; flag when the balance passes the limit | Transactions cover server-set velocity. Ice and slime builds up momentum, which the friction model handles | Strong |
| **Fly / hover** | In the air with no reason to be: tracks vertical motion against gravity (`gravity` attribute, drag 0.98). Flags rising without a jump, levitation, bubble column or server velocity; falling slower than gravity allows; or hovering at the same height | Ladders/vines, water, cobweb, scaffolding, powder snow, slow falling, levitation, elytra. Works even with `allow-flight=true`, which turns off vanilla's fly kick | Strong |
| **Jump** | A jump's starting vertical speed must equal `jump_strength` (plus Jump Boost). Higher is flagged. Also catches mid-air jumps with no support | Bed/slime bounce, server velocity | Strong |
| **Step** | Going up more than `step_height` in one tick without a jump | `step_height` attribute covers step-assist mods | Strong |
| **Ground spoof / no-fall** | The client's on-ground flag is checked against the server's own collision test below the player's box. A false "on ground" is flagged. Optionally (`fix_fall_damage`) the server applies the fall damage the cheat dodged | `safe_fall_distance` attribute, water, slime, hay, beds, slow falling | Strong |
| **Jesus** | Standing or walking on top of water or lava like it's solid: on-ground flag or flat vertical motion at the surface with no block support | Frost Walker, boats, lily pads, server velocity | Strong |
| **No-slow** | Moving faster than allowed while using an item (eating, drinking, blocking, drawing a bow: 20% speed), sneaking (`sneaking_speed`), or in cobweb, soul sand, honey, powder snow, berry bushes | Swift Sneak via the attribute. Server knows when an item is in use | Strong |
| **Fast climb** | Climbing ladders, vines or scaffolding faster than 0.2 blocks a tick up | Jumping onto a ladder, levitation | Strong |
| **Wall climb (spider)** | Rising along a wall that isn't climbable, with no jump and no server velocity | Climbable blocks come from the `#minecraft:climbable` tag, so modded ladders count | Strong |
| **Sprint** | Same rules as the vanilla client (`LocalPlayer`): sprint stops when food is 6 or less (unless the player may fly or is riding) or there's no forward input, and can't start while using an item, while blind or while gliding. Flags sprinting past those (sprint with no hunger, sprint started while blind or eating), and sprint speed in a direction other than where the player faces (omni-sprint) | Mods that allow it listed in `exempt_mods.toml` | Medium |
| **Strafe / air control** | Changing direction in the air more than air acceleration allows (part of the speed model) | Server velocity | Medium |
| **Elytra** | Speed above what elytra gliding and firework boosts allow, gaining height without a firework or enough downward speed to convert | Firework rockets are tracked when used. Modded boosts come through the velocity transactions | Medium |
| **Timer** | Counts movement packets against real time. Each packet uses 50 ms of balance. A client running fast sends more packets than time allows. The balance is never allowed to go far below zero, so lag spikes and idle time (1.21.1 clients don't send a packet every tick while still) can't be saved up | Server lag (checks skip ticks over 100 ms), join grace | Medium |
| **Blink** | Long gaps with no pongs or movement, followed by a burst of movement packets far from the last position | Real lag spikes look similar, so the limit is high | Medium |
| **Vehicle** | Every vehicle the player controls is checked (`handleMoveVehicle`), not only vanilla ones. Vanilla vehicles: boats rising without a bubble column or water current, mounts faster than their own `movement_speed`. Modded vehicles: speed against the entity's own speed attributes, and gaining height only if the entity can fly (`flying_speed` attribute or a listed flying mount). Learning mode records modded vehicles' real top speeds into `checked_vehicles` | Create trains and contraptions are moved by the server and aren't controlled by the player | Medium |
| **Phase** | Left to vanilla's "moved wrongly" check. When vanilla rejects a move, it's logged and counted | — | Strong (vanilla) |

**Setbacks.** When a movement check's action is `setback`, the player is moved back to the last position that passed every check, using vanilla's teleport handling.

### 3.4 Combat

| Check | How it works | Exempt / careful | Rating |
| --- | --- | --- | --- |
| **Reach** | Every player's position is kept for 40 ticks. On attack, the target is moved back by the attacker's measured ping (from transactions), and the distance from the attacker's eyes to the closest point of the target's hitbox is measured at the best matching tick ±1. Limit: `entity_interaction_range` + `reach_buffer` (default 0.1). Mobs use their own position history the same way | Range comes from the attribute, so modded reach items count | Strong |
| **Hitbox / angle** | The attacker's look direction must point at the target's hitbox (grown by `hitbox_expand`) at the matched tick. Attacking something outside the view (more than `max_angle` from the look direction) is flagged | Big hitboxes (modded mobs) use their own box | Medium |
| **Kill aura patterns** | Attacking several different targets in one tick, attacks with no arm swing (the vanilla client always sends a swing with an attack), attacking while the look snaps exactly onto targets tick after tick | Sweep attacks hit several targets but come from one attack packet | Medium |
| **Auto-clicker** | Attacks a second over `max_cps`, and click timing that is too even (very low spread over 20+ clicks) | Off for players holding items listed in `fast_attack_items` | Medium |
| **Auto-block** | Attacking while the server shows an item in use (shield up, eating, bow drawn). The vanilla client can't do this | — | Strong |
| **Criticals** | A critical hit needs real falling. Flags crits after tiny on-ground hops (under 0.1 block) that a real jump can't make, or crits while the server says the player is on the ground | Slabs, stairs, snow layers | Medium |
| **Velocity (anti-knockback)** | After knockback is sent, the server waits for its pong, then expects the next movement to carry at least `min_kb_percent` of it. Taking much less is flagged | Knockback resistance attribute, hitting a wall or ceiling, being in water or cobweb | Medium |
| **Hit through walls** | Ray from the eyes to the target hitbox blocked by full solid blocks at the matched tick | Lag and block edges make this unreliable | Weak |
| **Aim** | Vanilla mouse turning moves in steps set by the player's sensitivity, so look changes share a common step. Aim assist and smoothed kill aura make turns that don't fit any step, turn at the same speed every tick, or snap onto a target and stop dead. Checked over 40+ rotations, only around combat | Vanilla's smooth camera (cinematic mode) and camera, controller and zoom mods break the step pattern. The check pauses when no step fits for a long stretch with no combat around (smooth camera), and mods are listed in `aim_mods` and skipped | Medium |
| **Auto-totem / auto-armor** | A totem moved into the offhand, or armor put on, within `min_swap_ms` (default 100 ms) of it being needed (totem used, armor broken), again and again. A human has to react first | One lucky swap isn't flagged; it needs a pattern over several | Medium |

### 3.5 World

| Check | How it works | Exempt / careful | Rating |
| --- | --- | --- | --- |
| **Fast break** | The server times each break from start to finish. Expected time comes from `getDestroyProgress` (tool, enchantments, effects, attributes, modded tools through NeoForge's break-speed event). Vanilla accepts 70%; this flags breaks under `min_break_percent` (default 90%) over a balance of several blocks | Instant-break blocks, creative | Strong |
| **Nuker** | More than `max_breaks_per_second` blocks broken by the player's own packets, or two different blocks started in the same tick | Breaks done by other mods' server code (vein mining, tree felling) don't come from the player's packets and don't count | Strong |
| **Block reach** | Placing, breaking or using a block further than `block_interaction_range` + `block_reach_buffer` (default 0.3) from the eyes | Range from the attribute | Strong |
| **Fast place** | More than `max_places_per_tick` blocks placed in one tick | Modded builder wands place through server code and don't count | Strong |
| **Scaffold** | Placing a block under yourself while moving, on a face you aren't looking at (the clicked face must face the eyes and be inside the look cone), or placing with no swing | Placing at an angle on block edges needs a buffer | Medium |
| **Tower** | Going up faster than jumping allows while placing a block under yourself each jump | Jump Boost via the attribute | Medium |
| **Interact through walls** | Opening a container or using a block that's fully hidden behind solid blocks from the eyes | Block shapes and lag make edge cases | Weak |
| **Unseen containers (free camera)** | Opening a container the player could never have seen: hidden from every position they stood in over the last `seen_window_seconds` (default 60), checked against their saved position history only when a container is opened | Containers next to doors or behind blocks broken a moment ago count as seen | Weak |
| **Inventory** | Clicking inventory slots faster than `max_clicks_per_tick`, or clicking while moving at sprint speed with a container open (chest stealers, inventory walking) | High false-alert risk with sorting and quick-move mods (Mouse Tweaks, sorting buttons, recipe fill, backpack sorting). Off by default; mods listed in `inventory_mods` raise the limits | Weak |

### 3.6 Packets

| Check | How it works | Rating |
| --- | --- | --- |
| **Bad packets** | Things the vanilla client never sends: selecting the slot already held, attacking yourself, stop-breaking with no start, pitch outside ±90°, sprint and sneak at once from the input packet, using an item with no item, container clicks for a container that isn't open, attacking or using an entity the player's client was never sent (not tracked for them) or that's already dead, using blocks in chunks the player doesn't have loaded, pongs out of order, unknown or repeated | Strong |
| **Transaction delay** | A pong late by more than `max_transaction_wait` (3.1). Real connection drops look the same, so it's flagged but the only prevention is ending the "both legal" window | Medium |
| **Packet flood** | More than `max_packets_per_second` packets overall, or a single packet type over its own limit. Kick by default (protects the server, not just fairness) | Strong |
| **Ping spoof** | Keep-alive latency and transaction (pong) latency should match. A cheat that holds back keep-alives to fake a high ping (to stretch lag compensation) shows a large gap | Medium |
| **Pathing bots** | Rotation snapping to exact block centres, perfectly straight paths and mining patterns kept up for minutes | Weak |
| **Mod channel abuse** | Most modded dupes come from sending a mod's own packet when it makes no sense: with its screen closed, far too often, or far too big. Every NeoForge payload channel gets a rate limit (`channel_max_per_second`) and size limit (`channel_max_bytes`), with per-channel values in `channels.toml`. Channels listed with a menu class (`requires_menu`) are flagged when they arrive while that menu isn't open. Unknown channels the client never registered are flagged | Strong (rate, size, unregistered), Medium (menu) |

### 3.7 Modded gear beyond vanilla balance

Special armor sets and weapons from mods and crates (Samurai Dynasty weapons, Crystal Tools, Relics and Artifacts items, crate gear with over-vanilla enchantments, custom armor and weapons) must never set off checks. Rule: **no check compares against a fixed vanilla number.** Every limit is worked out live from the player's current gear, effects and attributes, using the game's own functions.

**Handled automatically (checked in the 1.21.1 source):**

| Gear effect | Why it's covered |
| --- | --- |
| Speed, jump, step, reach, gravity, fall, mining and sneak boosts from attributes | Limits read the attribute values directly |
| Over-vanilla enchantment levels (Efficiency X, Depth Strider V, Swift Sneak V, Soul Speed V…) | In 1.21 these enchantments work through attributes (`mining_efficiency`, `water_movement_efficiency`, `movement_efficiency`, `sneaking_speed`) |
| Faster breaking from modded tools | `Player.getDestroySpeed` adds `mining_efficiency` and runs NeoForge's break-speed event, so modded tools report their real speed |
| Any effect level (Speed X, Jump Boost V, Haste X…) | Jump uses the game's own `getJumpPower()` (attribute + Jump Boost); speed and haste come through attributes and `getDestroySpeed` |
| Weapon and armor abilities run on the server (dashes, leaps, teleports, launches, big knockback, pulls) | They change motion through velocity or teleport packets, which are tagged by transactions |
| Armor or items that grant flight | They set the player's `mayfly` ability; the fly check skips players who may fly |
| Fast weapons (daggers, high attack speed) | The auto-clicker limit is raised by the weapon's `attack_speed` attribute |
| Bigger knockback dealt or taken | Knockback is sent as velocity and tracked; knockback resistance comes from the attribute |

**Needs an entry (gear that works on the client only):**
- Some mods extend reach, jumps or speed on the client and still send a normal vanilla packet, with no attribute behind it. The server can't see the bonus.
- `gear_overrides` in `exempt_mods.toml` handles these. Each entry matches an item id or item tag, optionally narrowed by custom data (for crate gear on vanilla items). Never by name alone: anyone can rename an item in an anvil, so a name only counts together with custom data, which survival players can't set.
- Each entry gives bonuses or skips:
  - `reach_bonus`, `block_reach_bonus`
  - `speed_multiplier`, `jump_bonus`, `step_bonus`
  - `cps_bonus`
  - `skip = ["check", ...]`
- An entry applies while the item is held in either hand, worn in an armor slot, or in a Curios slot (read through the Curios API when it's installed; optional).

**Learning mode:**
- `/shieldwall learn <minutes>` (OP 3) turns every check silent for the set time and records the highest values seen for each check together with the gear and effects the player had.
- When it ends, it writes suggested `gear_overrides` entries to `learned_overrides.toml` for the owner to look over and copy in.
- Run it on a test server while trying out each special item, so new gear can be added without guessing numbers.

### 3.8 Illegal items

Checked when an item enters a player's inventory (container clicks, pickups, creative-slot packets from non-creative players) and on join.

| Check | How it works | Rating |
| --- | --- | --- |
| **Over-stacked** | Stack count above the item's own max stack size (`max_stack_size` component) | Strong |
| **Oversized data** | An item whose encoded data is over `max_item_bytes` (default 64 KB). These are used to crash or lag servers and clients | Strong |
| **Over-max enchantments** | Enchantment level above `max_enchant_level` (per enchantment, default: the enchantment's own max level) | Strong |
| **Creative-only items** | Command blocks, structure blocks, barriers, light blocks, debug stick, jigsaw and spawn eggs (list in `items.toml`) held by a survival player | Strong |

- Over-vanilla gear (crate gear, special armor sets) is never flagged: `item_rules` in `items.toml` allows items by id, tag or custom data, the same matching as `gear_overrides` (name only together with custom data). Items with custom data from known mods' gear can be added once and cover every copy.
- Items given by commands, crates, shops or other mods' server code are added through server code, not player packets, so they aren't checked when given. They're only checked if a player later moves them while they break a rule and aren't allowed.
- Action per check: `alert`, `remove` (the item is taken and saved to `logs/shieldwall/items/` so staff can give it back), `kick`, `command`. Defaults: `remove` for over-stacked and oversized data (never legal), `alert` for over-max enchantments and creative-only items until `item_rules` covers every crate and shop reward. Otherwise a crate reward with Sharpness X, or a spawn egg from a shop, would be taken the first time the player moves it.

**Dupe tracker.** For items listed in `tracked_items` (ids or tags; only items that don't stack, such as special gear and crate weapons), each copy gets a hidden id in its custom data the first time it's seen. Two copies with the same id anywhere (inventories, containers when opened, dropped items) is a dupe: both are logged with where they were, staff alerted, and with `remove_dupes = true` the newer copy is removed (backup kept). Works no matter which mod's exploit made the copy. The id is stored under `elements_shieldwall:uid` in custom data. Anything that compares items by their full data (some shops, recipes needing an exact item) will see tracked items as different, so each tracked item is tested with Tenko's shops and crates before it goes on the list.

**Item count audit.** Once a day (`audit_time`, default 05:00) the number of copies of each `tracked_items` entry is counted from the ids already seen (no world scan). A count that jumps by more than `audit_jump_percent` (default 20) since the day before alerts staff with the item and the players holding the new copies. Catches new dupe exploits in any mod, even before the copies meet.

### 3.9 Mining patterns (x-ray backup)

AntiXray hides ores, but seed-based ore finders predict ore spots from the world seed and get around it.

- For each player, counts ores found (an ore block broken that had no air or fluid touching it before the tunnel reached it) against stone-type blocks mined, over the last `window_blocks` (default 500) blocks.
- Flags a ratio far above `ore_ratio_limit` for the dimension, and tunnels that turn straight towards hidden ores again and again.
- Ores come from the `#c:ores` tag, so modded ores count. Values per ore in `mining.toml` (diamonds and ancient debris weigh more).
- Vein-mining and tree-felling breaks done by mods' server code don't count.
- Alert only (Weak). Needs `/seed` kept to ops.

**Decoy ores** (`decoys`, on by default):
- When a chunk is sent to a player, a few blocks (`decoys_per_chunk`, default 2) below `decoy_max_y` that are fully buried in stone-type blocks are sent to that player as ore instead. The real world isn't changed; only that player's client sees the decoy. Decoy spots differ per player.
- A normal player can never see a fully buried block. An x-ray user, an ore ESP or a seed ore finder that reads the client's blocks does.
- When a block next to a decoy is broken (so it would come into view), the real block is sent first. A legit player mining by chance only ever sees stone.
- Mining a tunnel that ends at a decoy, from more than `decoy_min_distance` (default 6) blocks away, is flagged; reaching `decoy_alert_at` (default 3) decoys in an hour alerts staff with the tunnel in the evidence. Near-proof, so rated Medium and allowed actions once tuned.
- Decoy spots are kept in memory per player per chunk and dropped when the chunk unloads for them. Tested together with AntiXray (its own fake blocks are never picked as decoy spots) before being turned on for Tenko.

### 3.10 Anti-ESP (optional, off by default)

ESP, tracers and wall-hacks run on the client and can't be detected. They can be starved instead.

- Other players aren't sent to a client while they're further than `hide_distance` (default 24 blocks) and there's no line of sight from the viewer's eyes to any corner of their hitbox. Hidden players are sent again as soon as there's a clear line or they come within range.
- Done in the server's entity tracker (mixin on `ChunkMap.TrackedEntity.updatePlayer`). Line of sight is a block ray test, run at most every `recheck_ticks` (default 5) per pair and only for pairs within view distance.
- Players in spectator, staff with `shieldwall.bypass.esp` and players on the same team are always shown.
- Costs server time on a full server, so it's a `features.toml` switch (`anti_esp`) and off by default. Test on Tenko Test with a full player count before turning it on.
- **Aim tracking** (`esp_aim`, alert only, works with or without anti-ESP): for players who have a hidden player within `aim_range` (default 48 blocks) behind solid blocks, the look direction is compared with the hidden player's direction once a second. Following hidden players far more closely than chance, again and again over `aim_window_minutes` (default 5), alerts staff. Uses the line-of-sight results anti-ESP already has when it's on; without it, at most `aim_rays_per_second` ray tests per player.
- Storage ESP (seeing chests through walls) reads the blocks themselves, so it's handled by AntiXray: its `replacementBlocks` list includes `chest` by default in engine modes 2 and 3. Add barrels, shulker boxes and modded storage there.

### 3.11 Economy anomalies

Only when Elements: Vault is installed (optional, no hard dependency).

- Listens to Vault's transaction and balance-change events.
- Flags a player whose balance rises more than `max_gain_per_hour` in an hour, or one deposit over `max_single_deposit`.
- Payments from admin commands and from causes listed in `trusted_causes` (crates, vote rewards, playtime rewards, quests) don't count.
- Alert only by default. Catches dupes and shop exploits once they turn into coins.

### 3.12 Playtime reward macros

- Playtime rewards pay coins, so anti-AFK macros (scripts or input loops that move the player in a fixed pattern) are worth catching.
- Flags movement and look patterns that repeat exactly (same positions and rotations in a loop) for more than `macro_minutes` (default 20) while the player is still counted as active.
- Players standing still aren't flagged; that's the playtime mod's own AFK handling.
- Action: `alert` (default) or `command`. The command can run the playtime mod's own AFK command.
- Weak.

### 3.13 Combat logging

- A player hit by another player gets a combat tag for `combat_tag_seconds` (default 15). Mobs don't tag by default (`mobs_tag = false`).
- Disconnecting while tagged runs the action: `alert` (default), `kill` (the player dies and drops items as normal) or `command`.
- Kicks from the server, server stops and timeouts during server lag don't count.
- A message tells the player they're in combat and when the tag ends (`messages.toml`; can be set to the action bar or turned off).

### 3.14 Alts, ban evasion and VPNs

- Each player's IP is kept with their UUID (`players.db`, kept for `retention_days`; see 4).
- When a player joins from an IP used by a banned player (on vanilla's ban list, or banned by one of this mod's actions), staff get an alert naming the banned account. Alert only; shared IPs (family, schools) are common.
- `/shieldwall alts <player>` lists every account seen on the same IPs or the same client fingerprint.
- **Fingerprint matching:** a new account whose client fingerprint (2.1) matches a banned account's alerts staff, even from another IP or a VPN. Matches with any other account are listed by `/shieldwall alts`. Alert only.
- **Account watch:** a player joining from a new country (when the lookup service is set) or from a hosting/VPN range they haven't used before alerts staff (`account_watch`, alert only). Staff accounts get the login guard instead (2.5).
- **VPN / proxy check** (`vpn`, on by default): catches players connecting through VPNs, proxies and rented servers, which is how impersonation and ban-evasion attempts usually hide their real address.
  - **Free lists, no key:** the X4BNet `lists_vpn` lists (MIT, rebuilt from hosting and VPN network numbers, updated regularly): `output/datacenter/ipv4.txt` (~44,500 ranges) and `output/vpn/ipv4.txt` (~11,000 ranges), plus the IPv6 files. Downloaded from raw.githubusercontent.com on start and every `list_refresh_hours` (default 24), kept in `vpn_lists.cache` so the check still works when GitHub can't be reached. Checked against the joining IP during login, before the player is in the world; the lookup is a range search in memory, no web request per player.
  - Tested against the 28 Oct 2026 impersonation attempt: `151.240.105.48` (GSL Networks, AS137409) is in the datacenter list (`151.240.104.0/22`).
  - **Optional lookup service:** `vpn.toml` can also set a service URL and key (the owner's own; none is shipped) for addresses the lists miss. Results cached for `cache_days`.
  - `lists = ["datacenter", "vpn"]`: which lists count. Owners can add their own list URLs or CIDR ranges (`extra_ranges`).
  - Action: `alert`, `kick` (default), or `kick_new` (only kick accounts that haven't played before), with a kick message in `messages.toml` asking the player to turn off their VPN.
  - `vpn_allow`: players (name or UUID) who may use one. `allow_ranges`: ranges never flagged (a player's school or work network that sits in a hosting range).
  - Every hit is logged with the IP, the matching range and which list it came from, and shown to staff in an alert.

### 3.15 What can't be closed, and how it's watched

Some cheats only change what the player's own client shows or does. The server can't block those outright, so each is watched instead:

| Can't be closed | How it's watched |
| --- | --- |
| Fully custom client that fakes the report and channels | Version match (2.1), every server-side check, evidence on every flag, ban waves so cheaters can't tell what caught them |
| ESP and tracers | Anti-ESP (3.10) and aim tracking |
| Free camera | Interact through walls and unseen containers (3.5) |
| Ore finders and block ESP | AntiXray, mining patterns and decoy ores (3.9) |
| Hardware mouse macros | Auto-clicker timing (3.4) and playtime macros (3.12) |
| Alts on other networks | VPN check, fingerprint matching (3.14) |
| Stolen or shared accounts | Account watch (3.14), staff login guard (2.5) |
| New dupe exploits in other mods | Dupe tracker, item count audit (3.8), economy anomalies (3.11) |

---

## 4. Flags, actions and punishments

- Each failed check adds to the player's violation level for that check. Levels drop over time (`decay_per_second`).
- **Levels survive relogging.** When a player leaves, their levels are kept for `vl_keep_minutes` (default 30) and picked up again if they come back, so logging out doesn't wipe them. Leaving within `relog_flag_seconds` (default 60) of a flag is counted as a "relog while flagged" hint.
- **Session violation log.** Each server start opens `logs/shieldwall/sessions/<date>_<time>.log`. Every flag is written there with time, player, UUID, check, level, short detail and ping, plus every join, leave and relog-while-flagged, so a player who logs out to dodge their level still has the whole run of flags in one file for that server start. `/shieldwall session <player> [start]` reads it in game (the current server start by default, or an earlier one by date). Kept for `retention_days` like the other logs. Written off the server thread.
- `checks.toml` sets, per check: `alert_at`, `action_at`, `action` and `allow_actions` (locked off for weak checks).
- Actions: `alert` (default for every check), `setback` (movement checks only), `kick`, `command` (any console command, e.g. a ban through the server's ban mod).
- **Ban waves** (optional): with `ban_wave` as the action, players are queued instead of punished at once. `/shieldwall banwave run` (or a timer in `punish.toml`) punishes the whole queue together, so cheaters can't tell which hack was caught.
- **Freeze**: `/shieldwall freeze <player>` stops a player moving and acting while staff check them.
- **Logs**:
  - every flag goes to `logs/shieldwall/<date>.log`
  - every action to `logs/shieldwall/punishments.log`
  - `/shieldwall history <player>` and `/shieldwall punishlog [player]` show them in game
- **Evidence**: every flag saves the player's last 40 ticks (positions, look direction, on-ground flag, velocity, ping, held item, effects) to `logs/shieldwall/evidence/<date>/<player>-<check>-<time>.json`. `/shieldwall evidence <player>` lists them; clicking one prints a short summary in chat. Staff can check a flag before acting on it, which matters most for Weak checks.
- **Retention**: `logs.toml` sets `retention_days` for flag logs, evidence, item backups and IP history (default 30), and `punish_retention_days` for the punishment log (default 365). Older files are deleted on server start and once a day. Client mod lists and IPs are player data, so they're never kept longer than set.

## 5. Alerts

- Staff with `shieldwall.alerts` see alerts in chat: player, check, level, short detail and ping. Click to teleport to the player.
- Alerts are grouped so one cheating player doesn't flood chat (`alert_cooldown_seconds`).
- `/shieldwall alerts` turns your own alerts on and off.
- Optional Discord webhook in `alerts.toml` (off by default), with its own minimum level.

**Staff tools.**
- `/shieldwall spectate <player>`: puts staff in spectator mode following the player, hidden from them. `/shieldwall spectate` again puts staff back where they were, in their old game mode.
- `/shieldwall top`: live list of online players sorted by total violation level, with each player's highest checks and ping. Click a name for `status`.

## 6. Commands and permissions

| Command | Permission | Default |
| --- | --- | --- |
| `/shieldwall alerts` | `shieldwall.alerts` | OP 2 |
| `/shieldwall status <player>` | `shieldwall.status` | OP 2 |
| `/shieldwall history <player>` | `shieldwall.status` | OP 2 |
| `/shieldwall mods <player>` | `shieldwall.mods` | OP 2 |
| `/shieldwall freeze <player>` | `shieldwall.freeze` | OP 2 |
| `/shieldwall spectate [player]` | `shieldwall.spectate` | OP 2 |
| `/shieldwall top` | `shieldwall.status` | OP 2 |
| `/shieldwall evidence <player>` | `shieldwall.status` | OP 2 |
| `/shieldwall alts <player>` | `shieldwall.alts` | OP 3 |
| `/shieldwall exempt <player> <minutes> [check]` | `shieldwall.exempt` | OP 3 |
| `/shieldwall review list / allow / deny / map` | `shieldwall.review` | OP 3 |
| `/shieldwall recheck <player>` | `shieldwall.review` | OP 3 |
| `/shieldwall allowpack <folder>` | `shieldwall.review` | OP 3 |
| `/shieldwall punishlog [player]` | `shieldwall.punish` | OP 3 |
| `/shieldwall banwave list / run / clear` | `shieldwall.punish` | OP 3 |
| `/shieldwall learn <minutes>` | `shieldwall.admin` | OP 3 |
| `/shieldwall reload` | `shieldwall.admin` | OP 3 |
| `/shieldwall verify <pin>` | `shieldwall.guard` | staff |
| `/shieldwall pin set <player>` | console or OP 4 | OP 4 |
| `/shieldwall fingerprint <player>` | `shieldwall.alts` | OP 3 |
| `/shieldwall session <player> [start]` | `shieldwall.status` | OP 2 |
| `/shieldwall profile` | `shieldwall.admin` | OP 3 |

Bypass permissions: `shieldwall.bypass` (every check, OP 4 only) and `shieldwall.bypass.<check>` for single checks.

## 7. Config

`config/elements_shieldwall/`:

- `features.toml`: master control file. `enabled`, then one switch each for `mod_check`, `blocklist`, `approved_check`, `curseforge_lookup`, `resource_packs`, `client_brand`, `remote_blocklist`, `movement`, `combat`, `world`, `packets`, `channels`, `items`, `mining`, `anti_esp`, `economy`, `macros`, `combat_log`, `alts`, `vpn`, `login_protection`, `staff_guard`, `account_watch`, `decoys`, `esp_aim`, `item_audit`, `evidence`, `alerts`, `discord`, `ban_waves`, plus the overlap guard. Needs a restart.
- `modcheck.toml`: `mode` (strict / normal / custom), `require_client`, timeouts, `pending_action`, `unknown_action`, `accept_unverified`, `report_mismatch_action`, `channel_aliases`, `agent_action`, `allowed_agents`, kick messages, optional `curseforge_api_key`.
- `blocklist.toml`, `allowlist.toml`, `projects.toml`.
- `exempt_mods.toml`: client movement channels (with what each packet allows), `moving_entities`, `platform_margin`, `checked_vehicles`, `inventory_mods`, `fast_attack_items`, `gear_overrides`.
- `learned_overrides.toml`: written by learning mode, for the owner to copy from.
- `checks.toml`: one section per check with every number (limits, buffers, balances, grace times, `alert_at`, `action_at`, `action`, `allow_actions`, `prevent`, `decay_per_second`), plus `max_transaction_wait`, `max_rewind_ms`, `high_ping_reach_per_100ms`, `high_ping_max_extra`, `vl_keep_minutes`, `relog_flag_seconds`, `aim_mods`, `lag_pause_mspt`, `lag_resume_seconds`, `bedrock_skip`, and the economy, macro and combat-log settings.
- `channels.toml`: default and per-channel rate and size limits, `requires_menu`.
- `items.toml`: `max_item_bytes`, `max_enchant_level`, creative-only list, `item_rules`, `tracked_items`, `remove_dupes`, `audit_time`, `audit_jump_percent`, actions.
- `mining.toml`: `window_blocks`, `ore_ratio_limit` per dimension, ore weights, `decoys_per_chunk`, `decoy_max_y`, `decoy_min_distance`, `decoy_alert_at`.
- `anti_esp.toml`: `hide_distance`, `recheck_ticks`, team setting, `aim_range`, `aim_window_minutes`, `aim_rays_per_second`.
- `vpn.toml`: `lists`, `list_refresh_hours`, `extra_ranges`, `allow_ranges`, optional service URL and key, `cache_days`, action, `vpn_allow`.
- `login.toml`: `impersonation_ban_after`, `impersonation_ban_after_player`, `max_logins_per_minute`, `max_logins_total_per_second`, `guard_trust_days`, guard messages.
- `perf.toml`: `tick_budget_ms`, `shed_order`, `max_raycasts_per_tick`, `io_threads` (section 10).
- `logs.toml`: `retention_days`, `punish_retention_days`.
- `punish.toml`: commands per action, ban wave timer, freeze message.
- `alerts.toml`: alert format, cooldown, Discord webhook.
- `messages.toml`: every message, `&` colors.
- `approved.json`, `banwave.json`, `players.db` (IPs, fingerprints, known staff IPs, hashed PINs), `blocklist_remote.cache`, `vpn_lists.cache`: written by the mod.

Everything except the `features.toml` switches reloads with `/shieldwall reload`.

## 8. Overlap guard

- **Master Control File:** `features.toml`. `enabled`, one on/off switch for every feature in section 7, and the `[overlap_guard]` section. The only file that needs a restart.
- **Overlap guard:** installed mods are checked at server start and on `/shieldwall reload`. When another installed mod already does a feature's job, that feature turns itself off and the log says which mod turned it off. `force_on` keeps a feature on anyway.
  - Built-in entries, each with the mod's real id taken from its jar during the build: other anti-cheats (BetterGuard, NeoAC, Fiw AntiCheat, X-Shield, Pixel's AntiCheat, Basalt Neo, Trusted Clients) against the matching features (movement, combat, world, packets, mod check, blocklist); AntiXray against `decoys` only if the test on Tenko Test shows the two clash; other VPN/proxy blockers against `vpn`; other combat-log mods against `combat_log`.
  - `overlap_guard.mods`: owners add their own, `"feature=modid"`.
  - `/shieldwall reload` reports how many features the guard turned off.
- **Permission nodes:** every `shieldwall.*` node (including each `shieldwall.bypass.<check>`) is registered at startup, whether its feature is on or not, so turning a feature on later never causes permission warnings (the same fix Elements: Economy 1.0.3 needed).

## 9. Build order

1. Mod check: client report, channel cross-check, version match, fingerprint, Java agent check, blocklist, kick, client brand, login protection (impersonation alerts, login flood limit, staff login guard). Tested on Tenko Test with a blocked mod in a test client.
2. Approved-mod check: Modrinth, CFWidget + CurseMaven, saved results, review commands, `allowpack`.
3. Transactions, position history and the exemption system.
4. Movement checks, tested against Tenko's movement mods (Create contraptions and trains, sitting, Piggyback, waystones, elytra, Crystal Tools rocket and vein mining) before any action is turned on.
5. Combat and world checks, then modded gear: learning mode run on Tenko Test with Samurai Dynasty weapons, Crystal Tools, Relics/Artifacts items and the crate gear before any combat or world action is turned on.
6. Packet checks, mod channel limits, lag pause, alerts, logs, evidence, retention, staff tools, punishments, ban waves, Discord, remote blocklist.
7. Illegal items, dupe tracker and item audit, mining patterns and decoy ores, economy, macros, combat logging, alts, fingerprint matching, account watch and VPN check.
8. Anti-ESP and aim tracking, tested on Tenko Test with a full player count for server cost. `/shieldwall profile` checked after every step.
9. Every check run on Tenko Test in alert-only mode first. Limits tuned from the logs before actions are allowed.

**Test client.** A separate private client mod (`elements-shieldwall-testclient`), never published or put in any modpack. Each cheat has its own on/off toggle: speed, fly, high jump, step, wall climb, no-fall, Jesus, no-slow, omni-sprint, timer, blink, pong holding, reach, kill aura (snap and smoothed), auto-clicker, criticals, anti-knockback, auto-totem, fast break, nuker, fast place, scaffold, bad packets, packet flood, mod channel spam, ping spoof, over-stacked and oversized items, a fake mod report (with and without hidden channels, and with wrong versions), a Java agent, x-ray (for decoy ores) and player ESP (for aim tracking). Used on Tenko Test only, to prove each check catches its cheat and to measure how far over the limit a cheat has to go before it's flagged.

## 10. Resource budget

The whole mod is built to cost as little server time as possible:

- **Nothing scans the world.** No check loops over loaded chunks or entities on a timer. Everything runs from the packet or event that triggers it.
- **Fixed-size data per player.** Position history is a 40-tick ring buffer, counters are plain numbers, and nothing grows while a player stays online. Data is dropped when they leave (except what `players.db` keeps).
- **Cheap checks first.** Each packet runs the cheap math checks first; collision and ray tests only run when the math says something is close to a limit.
- **Ray tests are capped.** Line-of-sight work (anti-ESP, aim tracking, hit through walls, interact through walls, unseen containers) shares one budget: `max_raycasts_per_tick` (default 200 server-wide). Requests past it wait for the next tick, oldest first.
- **Everything slow runs off the server thread:** Modrinth/CFWidget lookups, VPN list downloads, Discord posts, evidence and log writes (`io_threads`, default 1), the daily item audit, and fingerprint matching.
- **Lookups are in memory.** VPN ranges, blocklist hashes and approved hashes sit in sorted arrays or hash sets, so each check is a quick lookup with no file or web access during play.
- **Self-throttle.** The mod times its own work every tick. If it uses more than `tick_budget_ms` (default 2 ms) for 5 seconds, the most expensive extras pause in `shed_order` (default: aim tracking, unseen containers, anti-ESP rechecks, decoy placement, Weak checks), and come back when it's under budget again. Strong checks and prevention never pause. Staff get one alert when shedding starts.
- **`/shieldwall profile`:** shows the average and peak time per check over the last minute, the ray-test budget use and what's being shed, so cost can be checked on a full server.
- **Targets** (measured on Tenko Test with the test client before release): under 1 ms per tick total with 100 players online, and no change to boot time beyond loading the lists.

## As built (1.21.1)

Where the build differs from sections 1-10 (the settled design wins over them):

- **No client report (2.1-2.3).** Server-only, so the mod check is the channel fingerprint: every channel a NeoForge client announces that the server doesn't have is looked up by namespace on Modrinth (project, then search) and CurseForge (CFWidget). Found = allowed and saved in `approved.json`. "None" only counts when two full lookups a few seconds apart agree; an outage keeps the namespace pending. `/shieldwall allowpack <folder>` allows every mod id in a folder of jars; `/shieldwall review allow|deny|map|forget` handles the rest. No CurseMaven download or API key.
- **Client brand** is read 5 seconds after join (it can arrive late) and is alert only. The sign probe also confirms the brand: a client that says `neoforge` but has no NeoForge text is flagged.
- **Sign probe**: line 1 a vanilla key (probe works), line 2 a NeoForge key, lines 3-4 keys from `joincheck.toml` `sign_probe.keys` (empty by default: only keys checked against a real mod's language file go in). A hit is probed again before anything happens. No answer after 3 tries is alert only (bots and proxies).
- **Strikes**: per level, flags inside the window (L1 9, L2 6, L3 4, L4 3; medium checks +2), then verbal / written / ladder (`punish.toml`). Weak checks never strike unless `allow_actions = true`. Checks that are alert-only by default: phase (vanilla refusals), transaction delay, VPN, over-enchanted, creative-only items, dupes, client brand, alts.
- **Level 5**: jail through Elements: Nexus when it has a jail spot, otherwise frozen in place. Chat goes to OP 3/4 only, commands are blocked. `/shieldwall case <player> ban|release`.
- **Combat log**: a clean quit is `multiplayer.disconnect.generic` (socket closed by the client). Timeouts, kicks and resets don't count. `combat_log.on_logout` = alert | kill | command.
- **Ground spoof** prevention is the dodged fall damage, not a setback.
- **Fly** needs two odd packets within about a second unless far off (over 0.6) or from the ground (jump/step: one is enough).
- **Timer**: the extra move packet a client sends after every teleport isn't counted.
- **Decoys** turn back into the real block as soon as any block next to them changes or is started on, for that player.
- **ESP aim** only spends a ray test when the player looks straight (within `aim_angle`) at another player; anti-ESP gets at most half of the tick's ray budget.
- **Web page**: `web/index.html` is the page for the `shieldwall-records` GitHub Pages repo. It uses the Nexus editor relay. The page can pardon (one level or all) and clear records.
- **Not built yet**: inventory check is off by default, pathing bots is a simple heading check, Bedrock skip (no Geyser), economy needs Elements: Vault (off by default), optional VPN lookup service (an address from config would break the CurseForge rule).

### Tested (17 Dec 2026, NeoForge 21.1.267 dedicated server)

- Real NeoForge client: walking, sprinting, sprint-jumping while turning, strafing, sneaking, walking back: no flags. Brand, channels (Modrinth and CFWidget lookups on test hosts), sign probe and the jail on an unknown channel / a probed cheat key all worked.
- Bots with vanilla physics: stairs, slabs, ladders, swimming, blue ice under a ceiling, slime bounces, soul sand, cobweb, honey, 20-block falls on land and into water, Speed III + Jump Boost III, knockback from PvP, digging and building: no flags. 20 bots running and jumping for a minute: no flags.
- Every cheat sent as raw packets was caught: speed, fly, hover, high jump, step, no-fall (fall damage applied), timer, blink, jesus, bad pitch, reach (hit cancelled), hitbox, no swing, two targets, auto-clicker, self attack, unsent entity, criticals, auto-block, anti-knockback, combat log, fast break (block restored), nuker, block reach, fast place, scaffold, held-slot spam, stop with no start, creative packets, over-stacked / oversized items (removed and backed up), over-enchanted and creative items (alert), dupes, unknown and held-back pongs, packet flood, login flood, VPN ranges, staff guard PIN, alts, boat speed and boat fly, elytra hover, decoy ores, anti-ESP, ban waves, the strike ladder and the web page round trip.

