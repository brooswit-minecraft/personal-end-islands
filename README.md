# Personal End Islands

A NeoForge mod for Minecraft 1.21.1 that gives every player a private End island of their own.

- **Your island:** End terrain and sky, a stone platform to stand on, and an End fountain as the way out. New
  players start there, and dying brings you back to it.
- **The fountain:** takes you back to where you used a Tomb or Scroll to get here. After a first join or a death it
  leads to your Overworld bed, or to the world spawn. The real End, its portals and the dragon fight are unchanged.
- **Tomb of Home Portal** (book and ender pearl): use it anywhere to go home, and use it at home to go back. It isn't
  used up. New players get one.
- **Scroll of Home Portal** (paper and ender pearl): takes whoever holds it to its maker's island, once. It is the only
  way onto someone else's island.
- **Safe to share:** visitors are in Adventure mode, so they can't build or break on your island. Hostile mobs don't
  spawn on the islands.

There is no release to download yet.

## Install

One jar, on the server and in every player's game. There is nothing else to install besides NeoForge. The whole guide,
with updating and existing worlds, is in [docs/installing.md](docs/installing.md).

## For developers

- **Building:** the mod needs a library built from source first. [docs/dynamicdimensions-dependency.md](docs/dynamicdimensions-dependency.md)
  has the steps, and `.github/workflows/build.yml` does the same on every pull request, with the game tests.
- **Changing the mod:** a pull request that touches `src/` adds a file to [`changelog.d/`](changelog.d/README.md).
- **Releasing:** everything is off until it is turned on in `distribution.properties`. See
  [docs/publishing-setup.md](docs/publishing-setup.md).

## License

[MIT](LICENSE). The jar also carries Dynamic Dimensions (MIT) and Bad Packets (Apache License 2.0), with their credits
and license texts in `META-INF/licenses`.
