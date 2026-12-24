"""Checks that a push to main publishes nothing until releases are turned on, and then only the tested jar."""
import hashlib
import io
import json
import re
import subprocess
import tempfile
import unittest
import zipfile
from contextlib import redirect_stdout
from pathlib import Path

import distribution
import plan_release as pr
from test_curseforge_release import make_jar, needs

ROOT = Path(__file__).resolve().parent.parent
WORKFLOWS = ROOT / ".github/workflows"
PUSH = {"GITHUB_EVENT_NAME": "push", "GITHUB_REF": "refs/heads/main"}
MINOR = "bump: minor\n\n### Added\n- a thing\n"
PATCH = "bump: patch\n\n### Fixed\n- a bug\n"


class Repository(unittest.TestCase):
    """A throwaway repository with releases on and one unreleased change."""
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.git("init", "-q", "-b", "main")
        self.write("changelog.d/README.md", "bump: major\n")
        self.switch("enabled")
        self.write("changelog.d/first.md", MINOR)

    def git(self, *args):
        subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false",
                        "-c", "tag.gpgsign=false", *args], cwd=self.root, check=True, capture_output=True)

    def write(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
        self.git("add", name)
        self.git("commit", "-q", "--allow-empty", "-m", name)

    def switch(self, value):
        self.write("distribution.properties", f"github_releases={value}\n")

    def plan(self, environ=PUSH):
        return pr.plan(self.root, environ)

    def assertStops(self, words, call, *args):
        with self.assertRaisesRegex(SystemExit, words):
            call(*args)


class PlanTest(Repository):
    def test_on_a_push_to_main_with_something_new_is_published(self):
        self.assertEqual(self.plan(), ("0.1.0", "### Added\n- a thing", True))

    def test_nothing_is_published_while_releases_are_off(self):
        self.switch("disabled")
        self.assertEqual(self.plan(), ("0.1.0", "### Added\n- a thing", False))

    def test_only_a_push_to_main_publishes(self):
        for environ in ({}, {**PUSH, "GITHUB_EVENT_NAME": "pull_request"}, {**PUSH, "GITHUB_REF": "refs/heads/other"},
                        {**PUSH, "GITHUB_EVENT_NAME": "workflow_dispatch"}):
            self.assertFalse(self.plan(environ)[2], environ)

    def test_a_missing_doubled_or_unknown_switch_stops(self):
        for text in ("", "github_releases=\n", "github_releases=yes\n", "github_releases=enabled\n" * 2):
            self.write("distribution.properties", text or "# nothing\n")
            self.assertStops("github_releases", self.plan)

    def test_only_what_was_added_since_the_last_release_counts(self):
        self.git("tag", "v0.1.0")
        self.write("changelog.d/first.md", MINOR + "- reworded\n")
        self.assertEqual(self.plan(), ("", "", False))
        self.write("changelog.d/second.md", PATCH)
        self.assertEqual(self.plan(), ("0.1.1", "### Fixed\n- a bug", True))

    def test_a_tag_that_exists_elsewhere_is_never_reused(self):
        self.git("checkout", "-q", "-b", "other")
        self.write("other", "other")
        self.git("tag", "v0.1.0")
        self.git("checkout", "-q", "main")
        self.assertStops("already exists", self.plan)

    def test_files_that_are_not_committed_do_not_count(self):
        (self.root / "changelog.d/loose.md").write_text("bump: minor\n\n- loose\n")
        self.assertNotIn("loose", self.plan()[1])

    def test_what_github_is_told(self):
        for value in ("enabled", "disabled"):
            self.switch(value)
            output, summary = self.root / f"output-{value}", self.root / f"summary-{value}"
            with redirect_stdout(io.StringIO()) as said:
                pr.main([], {**PUSH, "GITHUB_OUTPUT": str(output), "GITHUB_STEP_SUMMARY": str(summary)}, self.root)
            self.assertEqual(output.read_text(),
                             f"version=0.1.0\npublish={'true' if value == 'enabled' else 'false'}\n")
            self.assertIn(summary.read_text(), said.getvalue())


class CheckTest(Repository):
    """The last look before publishing."""
    def setUp(self):
        super().setUp()
        self.folder = Path(tempfile.mkdtemp(dir=self.root))
        self.fill(make_jar("0.1.0"))

    def fill(self, data):
        self.jar = self.folder / distribution.jar_name("0.1.0")
        self.jar.write_bytes(data)
        self.sums = self.folder / pr.CHECKSUMS
        self.sums.write_text(f"{hashlib.sha256(data).hexdigest()}  {self.jar.name}\n")

    def check(self, version="0.1.0"):
        return pr.check(self.root, PUSH, version, self.folder)

    def test_the_tested_jar_passes_and_the_notes_are_written(self):
        notes = self.root / "notes.md"
        with redirect_stdout(io.StringIO()) as said:
            pr.main(["check", "0.1.0", str(notes), str(self.folder)], PUSH, self.root)
        self.assertEqual((notes.read_text(), said.getvalue()), ("### Added\n- a thing\n", f"{self.jar}\n"))

    def test_a_changed_plan_stops(self):
        self.assertStops("no longer to publish 0.2.0", self.check, "0.2.0")
        self.git("tag", "v0.1.0")
        self.assertStops("no longer to publish 0.1.0", self.check)

    def test_releases_turned_off_stops(self):
        self.switch("disabled")
        self.assertStops("no longer to publish", self.check)

    def test_a_changed_missing_or_extra_file_stops(self):
        self.jar.write_bytes(self.jar.read_bytes() + b"x")
        self.assertStops("doesn't match the checksum", self.check)
        self.fill(make_jar("0.1.0"))
        (self.folder / "personalendislands-0.1.0-slim.jar").write_bytes(b"x")
        self.assertStops("expected only", self.check)
        (self.folder / "personalendislands-0.1.0-slim.jar").unlink()
        self.sums.unlink()
        self.assertStops("expected only", self.check)

    def test_a_jar_that_says_another_version_stops(self):
        self.fill(make_jar("0.0.0"))
        self.assertStops("0.0.0", self.check)


class BundledModTest(unittest.TestCase):
    """The jar may name Dynamic Dimensions only when it really carries it."""
    def jar(self, carries):
        jar = make_jar("0.1.0", extra=needs("personalendislands", "dynamicdimensions", "[0.10.0,)"))
        if carries is None:
            return jar
        inner = io.BytesIO()
        with zipfile.ZipFile(inner, "w") as archive:
            if carries:
                archive.writestr("META-INF/neoforge.mods.toml", f'[[mods]]\nmodId="{carries}"\n')
        out = io.BytesIO(jar)
        with zipfile.ZipFile(out, "a") as archive:
            archive.writestr("META-INF/jarjar/library.jar", inner.getvalue())
            archive.writestr("META-INF/jarjar/metadata.json",
                             json.dumps({"jars": [{"path": "META-INF/jarjar/library.jar"}]}))
        return out.getvalue()

    def test_a_carried_library_needs_no_page_of_its_own(self):
        self.assertEqual(distribution.check_jar(self.jar("dynamicdimensions"), "0.1.0"), [])

    def test_a_jar_without_it_is_refused(self):
        for carries in (None, "", "badpackets"):
            with self.subTest(carries=carries), self.assertRaisesRegex(SystemExit, "doesn't carry it"):
                distribution.check_jar(self.jar(carries), "0.1.0")


class JarTest(unittest.TestCase):
    def test_every_build_can_check_its_own_jar(self):
        with tempfile.TemporaryDirectory() as folder:
            jar = Path(folder) / distribution.jar_name("0.0.0")
            jar.write_bytes(make_jar("0.0.0"))
            with redirect_stdout(io.StringIO()):
                pr.main(["jar", "0.0.0", str(jar)])
            with self.assertRaisesRegex(SystemExit, "0.0.0"):
                pr.main(["jar", "0.1.0", str(jar)])


class CheckedInTest(unittest.TestCase):
    """What this repository itself does today. Turning a switch on is a deliberate change here too."""
    def test_every_switch_is_off(self):
        text = (ROOT / "distribution.properties").read_text()
        self.assertFalse(pr.releases_on(ROOT))
        for site in distribution.SITE_SETTINGS:
            self.assertEqual(distribution.site_settings(site, text)[f"{site}_publishing"], "disabled")

    def test_a_push_to_main_with_these_files_publishes_nothing(self):
        self.assertFalse(pr.plan(ROOT, PUSH)[2])

    def test_only_the_publish_job_may_write_and_only_when_the_plan_says_so(self):
        text = (WORKFLOWS / "release.yml").read_text()
        head, jobs = text.split("\njobs:\n", 1)
        self.assertIn("\non:\n  push:\n    branches: [main]\n\npermissions:\n  contents: read\n", head)
        parts = re.split(r"^  ([a-z]+):\n", jobs, flags=re.M)
        jobs = dict(zip(parts[1::2], parts[2::2]))
        self.assertEqual(list(jobs), ["plan", "build", "publish"])
        for name, job in jobs.items():
            self.assertEqual("write" in job.split("\n  # ")[0], name == "publish", name)
            self.assertEqual("gh release create" in job, name == "publish", name)
            if name != "plan":
                self.assertIn("    if: needs.plan.outputs.publish == 'true'", job)
        self.assertNotIn("secrets", text)
        self.assertNotIn("always()", text)

    def test_no_other_workflow_can_write_code_tags_or_releases(self):
        for path in WORKFLOWS.glob("*.yml"):
            if path.name != "release.yml":
                text = path.read_text()
                self.assertNotRegex(text, r"contents: write|write-all|gh release create|git push", path.name)
                self.assertRegex(text, r"(?m)^permissions:", path.name)

    def test_modrinth_is_not_set_up(self):
        for path in [*WORKFLOWS.glob("*.yml"), ROOT / "distribution.properties"]:
            self.assertNotIn("modrinth", path.read_text().lower(), path.name)


if __name__ == "__main__":
    unittest.main()
