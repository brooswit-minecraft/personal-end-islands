#!/usr/bin/env python3
"""Lists everything inside the jar we ship and fails on anything unexpected.

Usage: check-jar-contents.py <our.jar> <dynamicdimensions.jar> <badpackets.jar>

The jar may hold our own classes and data, the license notices, and exactly two
libraries, byte for byte the two files given: Dynamic Dimensions as built from
its pinned source, and Bad Packets as published by its author. The libraries
may hold only their own classes and data: no further jars and no native code.
"""

import fnmatch
import hashlib
import io
import json
import sys
import zipfile

LICENSES = {
    "META-INF/licenses/THIRD_PARTY_NOTICES.txt",
    "META-INF/licenses/dynamicdimensions-MIT.txt",
    "META-INF/licenses/badpackets-Apache-2.0.txt",
}

OURS = [
    "META-INF/MANIFEST.MF",
    "META-INF/neoforge.mods.toml",
    "com/brooswit/personalendislands/*.class",
    "assets/personalendislands/*.json",
    "assets/personalendislands/*.png",
    "data/personalendislands/*.json",
    "data/personalendislands/*.nbt",
    "data/personalendislands_restart/*.nbt",
]

DYNAMIC_DIMENSIONS = [
    "META-INF/MANIFEST.MF",
    "META-INF/neoforge.mods.toml",
    "META-INF/services/dev.galacticraft.dynamicdimensions.*",
    "LICENSE*",
    "pack.mcmeta",
    "dynamicdimensions.png",
    "dynamicdimensions*.mixins.json",
    "assets/dynamicdimensions/*.json",
    "data/minecraft/structure/dynamicdimensionsgametest.empty.nbt",
    "dev/galacticraft/dynamicdimensions/*.class",
]

BAD_PACKETS = [
    "META-INF/MANIFEST.MF",
    "META-INF/neoforge.mods.toml",
    "LICENSE*",
    "pack.mcmeta",
    "badpackets.png",
    "badpackets.mixins.json",
    "badpackets.refmap.json",
    "lol/bai/badpackets/*.class",
]

# The author's published file, so a different one under the same name is noticed.
BAD_PACKETS_SHA256 = "6e97bf8c2a66df484e8c100a1fc1b615b8beac70ec44f4c3bc07bb672dcd54c6"

CLASS_MAGIC = b"\xca\xfe\xba\xbe"


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def read_jar(data):
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        names = [entry.filename for entry in jar.infolist() if not entry.is_dir()]
        return names, {name: jar.read(name) for name in names}


def check_entries(label, data, allowed, problems):
    names, files = read_jar(data)
    print(f"\n{label}: {len(names)} files, SHA-256 {sha256(data)}")
    for name in sorted(names):
        print(f"  {len(files[name]):>8}  {name}")
        if not any(fnmatch.fnmatchcase(name, pattern) for pattern in allowed):
            problems.append(f"{label}: unexpected file {name}")
        elif name.endswith(".class") and not files[name].startswith(CLASS_MAGIC):
            problems.append(f"{label}: {name} is not a Java class")
    for name in sorted({name for name in names if names.count(name) > 1}):
        problems.append(f"{label}: {name} is in there twice")
    return files


def check(ours, dynamic_dimensions, bad_packets, bad_packets_sha256=BAD_PACKETS_SHA256):
    """Each argument is (file name, bytes). Returns the list of problems."""
    problems = []
    libraries = {
        f"META-INF/jarjar/{dynamic_dimensions[0]}": ("Dynamic Dimensions", dynamic_dimensions[1], DYNAMIC_DIMENSIONS),
        f"META-INF/jarjar/{bad_packets[0]}": ("Bad Packets", bad_packets[1], BAD_PACKETS),
    }
    required = set(libraries) | LICENSES | {"META-INF/jarjar/metadata.json", "META-INF/neoforge.mods.toml"}
    # Exact names go in escaped, so none of their characters act as a pattern.
    exact = [name.replace("[", "[[]") for name in required]
    files = check_entries(ours[0], ours[1], OURS + exact, problems)

    for name in sorted(required - set(files)):
        problems.append(f"{ours[0]}: missing {name}")

    if sha256(bad_packets[1]) != bad_packets_sha256:
        problems.append("Bad Packets: not the file its author published as 0.8.2")

    for name, (label, original, allowed) in libraries.items():
        if name in files and files[name] != original:
            problems.append(f"{label}: the copy in our jar differs from the original {name}")
        check_entries(label, original, allowed, problems)

    if "META-INF/jarjar/metadata.json" in files:
        listed = json.loads(files["META-INF/jarjar/metadata.json"])
        print("\nLibrary list:\n" + json.dumps(listed, indent=2))
        paths = sorted(jar["path"] for jar in listed["jars"])
        if paths != sorted(libraries):
            problems.append(f"{ours[0]}: the library list names {paths}")
    return problems


def main(paths):
    if len(paths) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    jars = []
    for path in paths:
        with open(path, "rb") as file:
            jars.append((path.rsplit("/", 1)[-1], file.read()))
    problems = check(*jars)
    print()
    for problem in problems:
        print(f"::error::{problem}")
    if not problems:
        print("Only our own files, the license notices and the two libraries.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
