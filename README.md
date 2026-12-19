# WraithGem

The Wraith Gem: a soulbound gem with **5 powers, 5 passives, a trust list and an in-game config menu**.
Needs **Paper 1.21.7 or newer** (the config menu uses Paper's dialog API) and Java 21.

## What is new in this version
- **Infinite Weaving (passive)**: an endless Weaving effect while you own the gem (cobwebs spread where you die).
- **Heaven's Dive** (right click the air):
  - You are **thrown up first** instead of flying off along the ground. The dive starts by itself a moment later
    (right click during the rise to dive at once). After every hit you are thrown up again, same as before.
  - A **bigger hitbox around players, for Heaven's Dive only**, so it is easier to land. Normal fighting and the other
    powers use the normal hitbox.
  - **More damage the higher you are** above the ground when you hit: 3 hearts base, plus 0.25 hearts for every block
    of height, with a **cap of 10 hearts** per hit.
  - The launch sound is no longer the firework. It is now the wind charge burst, and it is a setting.

All of these numbers are in `config.yml` and on the Heaven's Dive page of `/wraith config`.

## Controls

| Slot | Input | Power |
|---|---|---|
| **Left** | Hit a player, gem in main hand | **Penance** |
| **Left** | Double left click the air, gem in main hand | **Halo Rush** |
| **Middle** | Double right click, gem in **offhand** | **Reckoning** |
| **Right** | Right click the air, gem in main hand | **Heaven's Dive** |
| **Right** | Right click the top of a block, gem in main hand | **Sanctified Hearth** |

The two variations of Left share one cooldown, and so do the two of Right.

### Heaven's Dive in detail
1. Right click: you are thrown up (`launch-lift`, `launch-delay-seconds`), with a white trail and the launch sound.
2. The dive starts: you fly the way you are looking (up and down included) for up to 5 seconds.
3. Touch an untrusted player (the hitbox is `hitbox-expand` blocks bigger on every side): they take
   `damage-hearts + height-bonus-hearts-per-block x blocks above the ground`, never more than `damage-cap-hearts`.
   A raised shield blocks it and loses durability.
4. A hit throws you back up (`relaunch-lift`) into the next dive, up to `max-hits` dives (3). Missing, being blocked or
   standing on the ground for `ground-stop-seconds` ends it and starts the cooldown.

## Passives
- **Random double crit**, **fall damage immunity**
- **15 permanent hearts** (30 health points) for as long as you own the gem
- **Permanent Hero of the Village** and **Infinite Weaving**

## Trust
`/wraith trust <player>`, `/wraith untrust <player>` (or `trust remove <player>`), `/wraith trusted`.
Trusted players are immune to everything the gem does and the Hearth heals them.

## Commands
| Command | Who | What |
|---|---|---|
| `/wraith trust \| untrust \| trusted` | everyone | the trust list |
| `/wraith give [player] [amount]` | admin | give the gem |
| `/wraith take <player>` | admin | take the gem, their hearts and effects with it |
| `/wraith config` | admin | the config menu |
| `/wraith soulbound <on\|off>` | admin | turn soulbound on or off |
| `/wraith status [player]` | admin | gem, cooldowns, max health, Hearths |
| `/wraith cooldown reset [player]` | admin | clear cooldowns |
| `/wraith reload` | admin | reload config.yml |

## Building
Push this folder to GitHub and download the **WraithGem-plugin** artifact from the **Actions** tab (or run
`mvn package`). Put the jar in `plugins/`, **delete `plugins/WraithGem/config.yml`** (or add the new keys by hand)
because the server never overwrites an existing one, and restart. Don't use `/reload`.
