#!/usr/bin/env python3
"""Works out the next GitHub release, and whether this repository may make it. Changes nothing itself.

  plan_release.py                    prints the next version and its notes. For GitHub Actions it also says
                                     publish=true or publish=false.
  plan_release.py check <version> <notes file> <folder>
                                     run right before publishing: stops unless the plan is still to publish
                                     exactly this version, and the folder holds that version's finished jar
                                     and its checksum file, matching. Then writes the notes and prints the
                                     jar's path.
  plan_release.py jar <version> <jar>
                                     run on every build: stops unless this jar could be released as it is.

The next version is the last vX.Y.Z tag on this branch, raised by the changelog.d/ files added since. publish is
true only when there are such files AND distribution.properties says github_releases=enabled AND this is a push to
main.
"""
import hashlib
import os
import subprocess
import sys
from pathlib import Path

import last_release_tag
import next_version
from distribution import MOD_IDS, MOD_NAME, ROOT, check_jar, fail, jar_name, read_properties

CHECKSUMS = f"{MOD_IDS[0]}.jar.sha256"  # written by build.yml


def git(root, *args):
    return subprocess.run(["git", *args], cwd=root, check=True, capture_output=True, text=True).stdout


def releases_on(root):
    [switch] = read_properties((root / "distribution.properties").read_text(encoding="utf-8"), ["github_releases"])
    if switch not in ("enabled", "disabled"):
        fail(f"github_releases must be enabled or disabled, not {switch!r}")
    return switch == "enabled"


def next_release(root):
    """(version, notes) of what has collected in changelog.d since the last release, or None."""
    tag = last_release_tag.latest(last_release_tag.reachable_version_tags(root))
    if tag:
        names = git(root, "diff", "--name-only", "--diff-filter=A", tag, "HEAD", "--", "changelog.d")
    else:
        names = git(root, "ls-tree", "-r", "--name-only", "HEAD", "--", "changelog.d")
    names = [name for name in names.splitlines() if name.endswith(".md") and not name.endswith("/README.md")]
    texts = [git(root, "show", f"HEAD:{name}") for name in names]
    release = next_version.next_release(tag[1:] if tag else "0.0.0", texts)
    if release and git(root, "tag", "--list", f"v{release[0]}").strip():
        fail(f"the tag v{release[0]} already exists, on another branch or from a newer run. Nothing is published.")
    return release


def plan(root, environ):
    """(version, notes, publish). The version is empty when nothing new has collected."""
    on = releases_on(root)
    version, notes = next_release(root) or ("", "")
    push_to_main = environ.get("GITHUB_EVENT_NAME") == "push" and environ.get("GITHUB_REF") == "refs/heads/main"
    return version, notes, bool(version) and on and push_to_main


def describe(root, version, publish):
    if not version:
        return "Nothing new in changelog.d since the last release, so there is nothing to publish."
    if publish:
        return f"This run publishes {MOD_NAME} {version} on GitHub."
    if releases_on(root):
        return f"The next release would be {version}. Only a push to main publishes it, so this run doesn't."
    return (f"The next release would be {version}. GitHub releases are off (github_releases=disabled in "
            "distribution.properties), so nothing is built for release, tagged or published.")


def check(root, environ, version, folder):
    """The notes and the finished jar, once the plan still holds and the jar is whole and says this version."""
    planned, notes, publish = plan(root, environ)
    if not publish or planned != version:
        fail(f"the plan is no longer to publish {version}. Nothing was published.")
    jar = folder / jar_name(version)
    found = sorted(path.name for path in folder.iterdir())
    if found != sorted([jar.name, CHECKSUMS]):
        fail(f"expected only {jar.name} and {CHECKSUMS} from the build, found {', '.join(found) or 'nothing'}")
    data = jar.read_bytes()
    if (folder / CHECKSUMS).read_text(encoding="utf-8").split() != [hashlib.sha256(data).hexdigest(), jar.name]:
        fail(f"{jar.name} doesn't match the checksum written when it was built and tested")
    check_jar(data, version)
    return notes, jar


def main(argv, environ=os.environ, root=ROOT):
    if len(argv) == 4 and argv[0] == "check":
        notes, jar = check(root, environ, argv[1], Path(argv[3]))
        Path(argv[2]).write_text(notes + "\n", encoding="utf-8")
        print(jar)
        return
    if len(argv) == 3 and argv[0] == "jar":
        check_jar(Path(argv[2]).read_bytes(), argv[1])
        print(f"{argv[2]} says {MOD_NAME} {argv[1]}, Minecraft 1.21.1, and needs no other mod.")
        return
    if argv:
        fail("usage: plan_release.py [check <version> <notes file> <folder> | jar <version> <jar>]")
    version, notes, publish = plan(root, environ)
    said = describe(root, version, publish)
    print(said)
    if notes:
        print(f"\n{notes}")
    for variable, text in (("GITHUB_OUTPUT", f"version={version}\npublish={str(publish).lower()}\n"),
                           ("GITHUB_STEP_SUMMARY", f"{said}\n")):
        if environ.get(variable):
            with open(environ[variable], "a", encoding="utf-8") as file:
                file.write(text)


if __name__ == "__main__":
    main(sys.argv[1:])
