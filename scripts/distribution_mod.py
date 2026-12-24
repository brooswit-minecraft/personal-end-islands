"""What the shared CurseForge and Nexus scripts need to know about this mod. Everything else is the same
in every mod's repository. A test compares this with the mod's own neoforge.mods.toml."""

REPOSITORY = "brooswit-minecraft/personal-end-islands"
MOD_NAME = "Personal End Islands"
# Every mod in the jar, in the jar's order. The jar is named after the first.
MOD_IDS = ("personalendislands",)
# The other mods the jar names, besides Minecraft and NeoForge: mod id -> its name in distribution.properties,
# where its page on each site is written down. None: players install only this mod's jar.
OTHER_MODS = {}
# Those of them that aren't on Nexus. Its API can't express a requirement on another site, so the page's
# owner lists them there by hand.
OFF_NEXUS = frozenset()
# Mods the jar names and carries inside itself, so no page needs to list them. A jar that names one of these
# without carrying it is refused.
BUNDLED_MODS = frozenset({"dynamicdimensions"})
