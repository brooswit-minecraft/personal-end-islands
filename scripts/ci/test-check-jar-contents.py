#!/usr/bin/env python3
"""Tests check-jar-contents.py on small made-up jars: a good one, and one per
way a jar can be wrong."""

import contextlib
import importlib.util
import io
import json
import pathlib
import unittest
import zipfile

SCRIPT = pathlib.Path(__file__).with_name("check-jar-contents.py")
spec = importlib.util.spec_from_file_location("check_jar_contents", SCRIPT)
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)

CLASS = checker.CLASS_MAGIC + b"rest"
DD_NAME = "dynamicdimensions-neoforge-0.10.0+1.jar"
BP_NAME = "badpackets-neo-0.8.2.jar"


def jar(files):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as out:
        for name, content in files.items():
            out.writestr(name, content)
    return data.getvalue()


class CheckJarContentsTest(unittest.TestCase):
    def setUp(self):
        self.dd = {"dev/galacticraft/dynamicdimensions/impl/A.class": CLASS}
        self.bp = {"lol/bai/badpackets/impl/B.class": CLASS}
        self.listed = [f"META-INF/jarjar/{DD_NAME}", f"META-INF/jarjar/{BP_NAME}"]
        self.extra = {}
        self.missing = []

    def problems(self, dd_in_ours=None, bp_sha256=None):
        dd, bp = jar(self.dd), jar(self.bp)
        ours = {
            "META-INF/neoforge.mods.toml": "",
            "com/brooswit/personalendislands/Mod.class": CLASS,
            f"META-INF/jarjar/{DD_NAME}": dd_in_ours or dd,
            f"META-INF/jarjar/{BP_NAME}": bp,
            "META-INF/jarjar/metadata.json": json.dumps({"jars": [{"path": p} for p in self.listed]}),
            **{name: "text" for name in checker.LICENSES},
            **self.extra,
        }
        for name in self.missing:
            del ours[name]
        with contextlib.redirect_stdout(io.StringIO()):
            return checker.check(("ours.jar", jar(ours)), (DD_NAME, dd), (BP_NAME, bp), bp_sha256 or checker.sha256(bp))

    def assert_one(self, text, **kwargs):
        problems = self.problems(**kwargs)
        self.assertEqual(1, len(problems), problems)
        self.assertIn(text, problems[0])

    def test_good_jar(self):
        self.assertEqual([], self.problems())

    def test_third_library(self):
        self.extra["META-INF/jarjar/other.jar"] = jar({})
        self.assert_one("unexpected file META-INF/jarjar/other.jar")

    def test_native_code(self):
        self.extra["natives/thing.so"] = b"\x7fELF"
        self.assert_one("unexpected file natives/thing.so")

    def test_jar_inside_a_library(self):
        self.dd["META-INF/jarjar/inner.jar"] = jar({})
        self.assert_one("unexpected file META-INF/jarjar/inner.jar")

    def test_foreign_class_inside_a_library(self):
        self.bp["org/other/C.class"] = CLASS
        self.assert_one("unexpected file org/other/C.class")

    def test_something_else_named_class(self):
        self.extra["com/brooswit/personalendislands/Fake.class"] = b"MZ"
        self.assert_one("is not a Java class")

    def test_changed_library(self):
        self.assert_one("differs from the original", dd_in_ours=jar({"x": "y"}))

    def test_other_file_published_under_the_same_name(self):
        self.assert_one("not the file its author published", bp_sha256="0" * 64)

    def test_missing_license(self):
        self.missing.append("META-INF/licenses/dynamicdimensions-MIT.txt")
        self.assert_one("missing META-INF/licenses/dynamicdimensions-MIT.txt")

    def test_library_missing_from_the_list(self):
        self.listed.pop()
        self.assert_one("the library list names")


if __name__ == "__main__":
    unittest.main()
