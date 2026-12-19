# Elements: ShieldWall

Server-side anti-cheat for NeoForge 1.21.1. Nothing is needed on the client.

**Please report all bugs and issues to the GitHub.**

## What it checks

- **Movement**: speed, fly and hover, jump, step, no-fall, jesus, no-slow, fast climb, wall climb, sprint rules, elytra, timer, blink, vehicles. Limits are worked out from the player's own attributes and the block under them, so speed and jump boosts from effects, enchantments and other mods count automatically.
- **Combat**: reach (rewound by the player's ping), hitbox, kill aura patterns, auto-clicker, auto-block, criticals, anti-knockback, aim, hit through walls, auto-totem.
- **World**: fast break, nuker, block reach, fast place, scaffold, tower, opening containers through walls.
- **Packets**: bad packets, packet floods, ping spoofing, mod channel spam.
- **Items**: over-stacked and oversized items, over-max enchantments, creative-only items, a dupe tracker and a daily item count.
- **X-ray backup**: hidden-ore ratio and decoy ores only the player's own client sees.
- **Join checks**: client brand, the client's mod channels (unknown ones are looked up on Modrinth and CurseForge), a sign-translation probe, VPN / hosting ranges, login flood limit, failed sign-in alerts and a PIN guard for staff accounts.
- **Anti-ESP** (off by default): players behind walls aren't sent to each other.

Lag compensation: the server pings the client right after anything that changes how a player can move (knockback, teleports, effects, attributes, block changes nearby), so a lagging player is never flagged for something the server did.

## Strikes

Checks are grouped in levels 1 to 5. Enough flags inside the window on levels 1-4 give a strike: a verbal warning, a written warning, then a kick or a temporary ban that climbs a ladder (kick, 1 hour, 1 day, 7 days, 30 days). Level 5 (crash attempts, unknown client mods, impersonation) holds the player for staff review. Players are only told they were flagged; staff see the full detail.

Every infraction is kept in `config/elements_shieldwall/records/`, one file per player. `/shieldwall web` opens a one-time page to look through the records and pardon or clear strikes.

## Commands

| Command | Permission | Default |
| --- | --- | --- |
| `/shieldwall alerts` | `shieldwall.alerts` | OP 3 |
| `/shieldwall status <player>` | `shieldwall.status` | OP 3 |
| `/shieldwall history <player>` | `shieldwall.status` | OP 3 |
| `/shieldwall top` | `shieldwall.status` | OP 3 |
| `/shieldwall evidence <player> [file]` | `shieldwall.status` | OP 3 |
| `/shieldwall session <player> [start]` | `shieldwall.status` | OP 3 |
| `/shieldwall mods <player>` | `shieldwall.mods` | OP 3 |
| `/shieldwall freeze <player>` | `shieldwall.freeze` | OP 3 |
| `/shieldwall spectate [player]` | `shieldwall.spectate` | OP 3 |
| `/shieldwall alts <player>` | `shieldwall.alts` | OP 3 |
| `/shieldwall fingerprint <player>` | `shieldwall.alts` | OP 3 |
| `/shieldwall exempt <player> <minutes> [check]` | `shieldwall.exempt` | OP 3 |
| `/shieldwall review list / allow / deny / map / forget` | `shieldwall.review` | OP 3 |
| `/shieldwall recheck <player>` | `shieldwall.review` | OP 3 |
| `/shieldwall allowpack <folder>` | `shieldwall.review` | OP 3 |
| `/shieldwall punishlog [player]` | `shieldwall.punish` | OP 3 |
| `/shieldwall banwave list / run / clear` | `shieldwall.punish` | OP 3 |
| `/shieldwall case [player] [ban / release]` | `shieldwall.punish` | OP 3 |
| `/shieldwall record <player>` | `shieldwall.records` | OP 3 |
| `/shieldwall pardon <player> [level]` | `shieldwall.records` | OP 3 |
| `/shieldwall clear <player>` | `shieldwall.records` | OP 3 |
| `/shieldwall web` | `shieldwall.web` | OP 3 |
| `/shieldwall learn <minutes> / stop` | `shieldwall.admin` | OP 3 |
| `/shieldwall reload` | `shieldwall.admin` | OP 3 |
| `/shieldwall profile` | `shieldwall.admin` | OP 3 |
| `/shieldwall pin set <player> [pin]` | `shieldwall.pin` | OP 4 |
| `/shieldwall verify <pin>` | everyone | - |

`shieldwall.bypass` skips every check and `shieldwall.bypass.<check>` skips one (OP 4).

## Config

`config/elements_shieldwall/`:

- `features.toml` - master switches (the only file that needs a restart) and the overlap guard
- `checks.toml` - every check's numbers, level, flags per strike, prevention
- `joincheck.toml` - client brands, allowed client mods, the sign probe
- `channels.toml` - mod channel limits
- `items.toml` - item rules, tracked items, actions
- `mining.toml` - ore ratio and decoy ores
- `anti_esp.toml`, `vpn.toml`, `login.toml`, `exempt_mods.toml`, `perf.toml`, `logs.toml`, `punish.toml`, `alerts.toml`, `messages.toml`

Logs, evidence and item backups go to `logs/shieldwall/`.

## For other mods

```text
ShieldWallAPI.exempt(player, Check.SPEED, 40, "mymod:dash");
ShieldWallAPI.exemptAll(player, 20, "mymod:teleport");
ShieldWallAPI.violations(player, Check.REACH);
```

Check `ModList.get().isLoaded("elements_shieldwall")` first.

## License

Free to use, credit Telmarine, no resale. See [LICENSE](LICENSE).
