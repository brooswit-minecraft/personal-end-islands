# Installing Personal End Islands

## What you need

- Minecraft **1.21.1**, with Java 21.
- NeoForge for 1.21.1. The mod is tested on **21.1.148**. A newer 21.1 version should work too.
- `personalendislands-<version>.jar`. Dynamic Dimensions and Bad Packets, which the mod uses, are already inside it.

## Install

**Playing alone, or opening your world to others:** put the jar in the `mods` folder of your game.

**On a server:** put the same jar in the server's `mods` folder, and in the `mods` folder of every player who joins.

Then start the game or server. On their first join, each player is taken to their own new island. The End fountain
there leads to their Overworld bed, or to the world spawn for a player without one.

## Adding it to a world you already play

1. Close the world or stop the server.
2. Copy the whole world folder somewhere safe.
3. Add the jar and start again.

**Before you add it, have everybody sleep in a bed near their base, or write down where it is.** Players who already
know the world are taken to their new island on their next join too. They keep everything they carry, but the
fountain leads to their bed or the world spawn, not to the spot where they last logged out.

The mod adds a place for each player and doesn't change the blocks of your Overworld, Nether or End. The one rule that
does change is where people wake up: after dying, everybody returns to their own island, also those with a bed or a
respawn anchor.

**One kind of world must not be opened with this version:** one made with an old test build's Nether floor world type
(`nether_floor_overworld`). That world type is gone, and new land would no longer match the old. The details are in
[nether-floor-removal-and-old-saves.md](nether-floor-removal-and-old-saves.md).

## Updating

Stop the game or server, copy the world folder, and replace the old jar with the new one, on the server and for every
player. Keep only one version in `mods`. Islands are part of the world (its `dimensions/personalend` folder), so they stay
as they were built, and players who logged out on an island come back to it.

## The setting

`config/personalendislands-server.toml`, made on the first start, has one setting. If a world has its own
`serverconfig/personalendislands-server.toml`, that one counts for that world.

| Setting | Normally | What it does |
| --- | --- | --- |
| `startWithHomePortalTomb` | `true` | Gives new players a Tomb of Home Portal on their first join. Turning it off takes nothing away from anyone. |

## Removing it

This hasn't been tested. Without the mod nobody can reach the islands, and Tombs and Scrolls are gone from
inventories and chests. Have everybody leave their island and take what they want to keep with them, and copy the world
folder first.

## If something goes wrong

- **The game says a library is missing:** the jar may be a `-slim` build, which has no libraries in it and is never
  handed out. Get the jar from the release again.
- **A player can't join:** check that the player's jar is the same version as the server's.
