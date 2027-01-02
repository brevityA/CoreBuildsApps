#!/usr/bin/env python3
"""Build envelope regressions.

The point of this file is the mutant half. `tools/check_gradle_envelope.py`
exists because the AndroidX ignore rules in `dependabot.yml` were written once
(6434eabd), silently deleted when the file was restructured (9f5d266d), and the
four Dependabot PRs that followed all failed CI for the same three libraries.
A gate that nobody has watched fail is a gate nobody can trust, so each rule it
enforces is broken on purpose in a scratch copy of the repo here and the gate has
to notice.

Run: `python3 tests/test_gradle_envelope.py`
"""
from __future__ import annotations

import contextlib
import io
import json
import re
import shutil
import struct
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))

import check_gradle_envelope as gate  # noqa: E402
import extract_launcher_gradle_diagnostics as launcher_diagnostics  # noqa: E402

# What the scratch repo needs: enough of the tree for the gate to walk it, and
# none of the ~50k icon assets it does not look at.
COPY_GLOBS = [
    "**/settings.gradle.kts",
    "**/build.gradle.kts",
    "**/gradle.properties",
    "**/gradle/wrapper/gradle-wrapper.properties",
    ".github/dependabot.yml",
    ".github/workflows/*.yml",
    "tools/gradle_envelope.json",
]
SKIP_PARTS = {"node_modules", "build", ".git", "dist", "out"}


def wrapper_on_disk(root_dir: Path) -> str:
    """The Gradle version a root's wrapper properties name, read independently.

    Deliberately not gate._wrapper_version: a test that compared the gate's
    parser with itself would pass whatever the parser did.
    """
    text = (root_dir / "gradle" / "wrapper" / "gradle-wrapper.properties").read_text()
    for line in text.splitlines():
        if line.startswith("distributionUrl="):
            return line.rsplit("/gradle-", 1)[1].rsplit("-", 1)[0]
    raise AssertionError(f"no distributionUrl in {root_dir}")


def snapshot(dest: Path) -> None:
    """Copy the build-relevant slice of the repo into `dest`."""
    for pattern in COPY_GLOBS:
        for src in sorted(ROOT.glob(pattern)):
            if not src.is_file():
                continue
            rel = src.relative_to(ROOT)
            if SKIP_PARTS & set(rel.parts):
                continue
            target = dest / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, target)


class ScratchRepo:
    """A disposable copy of the repo with the gate repointed at it.

    Used as a context manager so the module globals are always restored — the
    gate reads ROOT from module scope, and leaving it patched would poison every
    later test in the run.
    """

    def __enter__(self) -> "ScratchRepo":
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        snapshot(self.root)
        self._saved = {
            name: getattr(gate, name)
            for name in ("ROOT", "ENVELOPE", "DEPENDABOT", "SUITE_CI", "WORKFLOWS")
        }
        gate.ROOT = self.root
        gate.ENVELOPE = self.root / "tools" / "gradle_envelope.json"
        gate.DEPENDABOT = self.root / ".github" / "dependabot.yml"
        gate.SUITE_CI = self.root / ".github" / "workflows" / "suite-ci.yml"
        gate.WORKFLOWS = self.root / ".github" / "workflows"
        return self

    def __exit__(self, *exc) -> None:
        for name, value in self._saved.items():
            setattr(gate, name, value)
        self._tmp.cleanup()

    # -- mutation helpers ---------------------------------------------------

    def path(self, rel: str) -> Path:
        return self.root / rel

    def edit(self, rel: str, old: str, new: str, everywhere: bool = False) -> None:
        target = self.path(rel)
        text = target.read_text(encoding="utf-8")
        if old not in text:
            raise AssertionError(f"{rel} does not contain {old!r} — fixture has drifted")
        replaced = text.replace(old, new) if everywhere else text.replace(old, new, 1)
        target.write_text(replaced, encoding="utf-8")

    def envelope(self) -> dict:
        return json.loads(gate.ENVELOPE.read_text(encoding="utf-8"))

    def write_envelope(self, table: dict) -> None:
        gate.ENVELOPE.write_text(json.dumps(table, indent=2), encoding="utf-8")

    def run(self) -> tuple[int, str]:
        gate.problems.clear()
        gate.receipt.clear()
        # The gate prints a receipt; 13 mutants would make the test output
        # unreadable, so it goes to a buffer and only surfaces in a failure.
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = gate.main()
        self.output = buffer.getvalue()
        return code, "\n".join(gate.problems)

    def assert_blocked(self, needle: str, context: str) -> None:
        # Raises rather than delegating to a TestCase: this helper is called from
        # inside a `with ScratchRepo()` block, and unittest reports a plain
        # AssertionError as a failure all the same.
        code, problems = self.run()
        if code != 1:
            raise AssertionError(f"{context}: expected the gate to fail, it passed\n{self.output}")
        if needle not in problems:
            raise AssertionError(
                f"{context}: the gate failed, but not for the expected reason "
                f"(wanted {needle!r}):\n{problems}"
            )


# ---------------------------------------------------------------------------
# version ordering
# ---------------------------------------------------------------------------

class VersionOrdering(unittest.TestCase):
    """Everything downstream depends on these comparing numerically."""

    def test_two_digit_components_are_not_lexicographic(self):
        # The single easiest way to get this wrong: "8.13.2" < "8.5.2" as text.
        self.assertTrue(gate.parse_version("8.13.2") > gate.parse_version("8.5.2"))
        self.assertTrue(gate.parse_version("1.19.0") > gate.parse_version("1.13.1"))
        self.assertTrue(gate.parse_version("2.4.20") > gate.parse_version("1.9.24"))

    def test_date_scheme_bom_orders_correctly(self):
        self.assertTrue(gate.parse_version("2026.09.00") > gate.parse_version("2024.06.00"))

    def test_prerelease_sits_below_its_release(self):
        self.assertTrue(gate.parse_version("1.4.0-alpha02") < gate.parse_version("1.4.0"))
        self.assertTrue(gate.parse_version("1.4.0-beta01") < gate.parse_version("1.4.0"))

    def test_a_bare_major_is_not_read_as_a_minor(self):
        # The rank element that puts alphas below releases would otherwise make
        # "10" parse as (10, 1) — i.e. 10.1 — and let the next breaking major
        # through an exclusive 10 cap.
        self.assertFalse(gate.parse_version("10.0.0") < gate.parse_version("10"))
        self.assertTrue(gate.parse_version("9.4.0") < gate.parse_version("10"))
        self.assertTrue(gate.parse_version("10.1.0") > gate.parse_version("10"))

    def test_within_is_inclusive_at_the_ceiling(self):
        self.assertTrue(gate.within("1.13.1", "1.13.1"))
        self.assertFalse(gate.within("1.15.0", "1.13.1"))


# ---------------------------------------------------------------------------
# gradle parsing
# ---------------------------------------------------------------------------

class GradleParsing(unittest.TestCase):
    def setUp(self):
        self.roots = {r.rel: r for r in gate.discover_roots()}

    def test_finds_every_gradle_root_in_the_repository(self):
        self.assertEqual(
            set(self.roots),
            {"", "ticker/android", "shift", "motion-plugin", "doctor", "coreeq", "launcher"},
        )

    def test_root_build_file_maps_to_two_modules(self):
        # The deliberate exception to "one app, one Gradle root": glyphs/
        # (the icon pack's square companion) is a further module on the
        # repo-root build, not a root of its own.
        self.assertEqual([m.name for m in self.roots[""].modules],
                         ["app", "glyphs"])

    def test_every_module_compiles_and_targets_api_37(self):
        for root in self.roots.values():
            for module in root.modules:
                self.assertEqual(module.compile_sdk, 37, module.path)
                self.assertEqual(module.target_sdk, 37, module.path)
        self.assertEqual(self.roots[""].modules[0].min_sdk, 21)
        self.assertEqual(self.roots["coreeq"].modules[0].min_sdk, 30)
        # Android 9 (API 28, Fire OS 7) to the latest, as the owner asked for the Fire TV beta.
        self.assertEqual(self.roots["launcher"].modules[0].min_sdk, 28)

    def test_reads_the_toolchain_versions(self):
        for rel, root in self.roots.items():
            self.assertEqual(root.agp, "9.4.0", f"{rel} AGP")
            self.assertEqual(root.wrapper, "9.7.0", f"{rel} wrapper")
            if rel == "motion-plugin":
                self.assertEqual(root.kotlin, "2.4.10")
                self.assertFalse(root.builtin_kotlin)
                self.assertRegex(root.properties, r"(?m)^android\.builtInKotlin=false$")
                self.assertRegex(root.properties, r"(?m)^android\.newDsl=false$")
            else:
                self.assertIsNone(root.kotlin, f"{rel} should use AGP built-in Kotlin")
                self.assertTrue(root.builtin_kotlin)
        self.assertEqual(
            self.roots["doctor"].kotlin_plugins["org.jetbrains.kotlin.plugin.serialization"],
            "2.2.10",
        )
        self.assertEqual(
            self.roots["doctor"].kotlin_plugins["org.jetbrains.kotlin.plugin.compose"],
            "2.2.10",
        )

    def test_dependencies_include_the_bom_and_test_configs(self):
        deps = self.roots["doctor"].modules[0].deps
        # `platform(...)` is not `implementation(...)`, and the BOM is the
        # coordinate that actually breaks doctor/ — missing it defeats the gate.
        self.assertIn("androidx.compose:compose-bom", deps)
        self.assertEqual(deps["androidx.compose:compose-bom"], "2024.06.00")
        self.assertEqual(deps["junit:junit"], "4.13.2")

    def test_sub_plugins_are_collected(self):
        self.assertIn("org.jetbrains.kotlin.plugin.serialization", self.roots["doctor"].plugin_deps)
        self.assertIn("org.jetbrains.kotlin.plugin.parcelize", self.roots["motion-plugin"].plugin_deps)

    def test_compose_wiring_is_visible(self):
        doctor = self.roots["doctor"].modules[0]
        self.assertTrue(doctor.compose_enabled)
        self.assertIsNone(doctor.compose_extension)
        self.assertIn("org.jetbrains.kotlin.plugin.compose", self.roots["doctor"].kotlin_plugins)
        self.assertFalse(self.roots[""].modules[0].compose_enabled)


class MatrixParsing(unittest.TestCase):
    def setUp(self):
        self.text = gate.read(gate.SUITE_CI)
        self.entries = [
            e for e in gate.parse_matrix_entries(self.text) if "gradle" in e and "workflow" in e
        ]

    def test_reads_exactly_the_matrix_entries(self):
        # Named, not merely counted: a bare count still passes if the parser
        # picks up a workflow step and drops a real entry. Seven since the
        # :app module's glyphs flavor (tv.corebuilds.glyphs) got an entry of
        # its own, so the standalone glyph app is compiled, linted and unit
        # tested on every PR and not only when a release is tagged. Core EQ is
        # the eighth: its own Gradle root on AGP 9.4.0 / API 37, wired here when
        # its updater landed so the suite gate compiles and tests it too.
        self.assertEqual(
            {e["name"] for e in self.entries},
            {"Icon Pack", "Core Builds Glyphs app", "Core Builds Glyphs",
             "Core Line", "Core Shift", "Core Doctor", "Core Motion plugin",
             "Core EQ"},
        )
        self.assertEqual(len(self.entries), 8)

    def test_step_names_are_not_mistaken_for_matrix_entries(self):
        # A whole-file search for `- name:` also matches every workflow step, and
        # a lazy match then pairs "Check suite truth" with a real gradle path.
        names = {e["name"] for e in self.entries}
        self.assertNotIn("Check suite truth", names)
        self.assertIn("Core Doctor", names)

    def test_every_entry_declares_a_compile_sdk(self):
        for entry in self.entries:
            self.assertIn("compileSdk", entry, f"{entry.get('name')} has no compileSdk")
            self.assertTrue(entry["compileSdk"].isdigit())


class DependabotParsing(unittest.TestCase):
    def setUp(self):
        self.entries = gate.parse_dependabot()
        self.gradle = {e.directory: e for e in self.entries if e.ecosystem == "gradle"}

    def test_reads_every_directory(self):
        self.assertEqual(
            set(self.gradle),
            {"/", "/ticker/android", "/shift", "/motion-plugin", "/doctor", "/coreeq", "/launcher"},
        )

    def test_non_gradle_ecosystems_survive(self):
        others = {e.directory: e.ecosystem for e in self.entries if e.ecosystem != "gradle"}
        self.assertEqual(others.get("/ticker"), "npm")
        self.assertIn("github-actions", {e.ecosystem for e in self.entries})

    def test_ignore_block_stops_at_the_next_key(self):
        # `groups:` sits at the same indent as `ignore:`. Reading past it would
        # swallow the group name as a dependency and hide a missing rule.
        ignores = self.gradle["/"].ignores
        self.assertNotIn("android-root", ignores)
        self.assertNotIn("patterns", ignores)

    def test_reads_both_ignore_shapes(self):
        # `versions:` is the toolchain shape (the wrapper rules); `update-types:`
        # is the ceiling shape. Both still have to parse.
        ignores = self.gradle["/"].ignores
        self.assertEqual(ignores["gradle-wrapper"], [">=9.6"])
        self.assertEqual(
            set(ignores["com.android.application"]),
            {
                "version-update:semver-patch",
                "version-update:semver-minor",
                "version-update:semver-major",
            },
        )
        self.assertEqual(
            set(ignores["androidx.core:core-ktx"]),
            {
                "version-update:semver-patch",
                "version-update:semver-minor",
                "version-update:semver-major",
            },
        )


# ---------------------------------------------------------------------------
# the committed envelope itself
# ---------------------------------------------------------------------------

class EnvelopeTable(unittest.TestCase):
    def setUp(self):
        self.table = json.loads((ROOT / "tools" / "gradle_envelope.json").read_text(encoding="utf-8"))
        self.roots = gate.discover_roots()
        self.declared = set()
        for root in self.roots:
            self.declared |= set(root.plugin_deps)
            for module in root.modules:
                self.declared |= set(module.deps)

    def test_every_ceiling_is_a_coordinate_the_suite_really_declares(self):
        # A cap on something nobody uses is worse than no cap: it silently stops
        # Dependabot proposing updates for a library, and reads as if the suite
        # were pinned by a decision nobody can find.
        dead = [c["coordinate"] for c in self.table["ceilings"] if c["coordinate"] not in self.declared]
        self.assertEqual(dead, [], f"ceilings with no declaring root: {dead}")

    def test_every_ceiling_says_why_and_cites_something(self):
        for ceiling in self.table["ceilings"]:
            coord = ceiling["coordinate"]
            self.assertGreater(len(ceiling["reason"]), 40, f"{coord} reason is too thin to act on")
            self.assertTrue(ceiling["evidence"], f"{coord} has no evidence link")
            # Patch included: every ceiling equals the version declared today,
            # and the gate rejects anything above a ceiling whichever digit
            # moved — so ignoring only minor+major leaves a live red-PR lane
            # (Kotlin sub-plugin 2.2.10 -> 2.2.11 is a patch).
            self.assertEqual(
                set(ceiling["blockedUpdateTypes"]),
                {
                    "version-update:semver-patch",
                    "version-update:semver-minor",
                    "version-update:semver-major",
                },
                f"{coord} must block patch+major+minor — the gate rejects a patch above the cap too",
            )

    def test_no_ceiling_is_below_what_the_suite_declares_today(self):
        # A cap tighter than the committed version would fail the gate on main.
        for root in self.roots:
            ceilings = {c["coordinate"]: c for c in self.table["ceilings"]}
            versions = dict(root.plugin_deps)
            for module in root.modules:
                versions.update(module.deps)
            for coord, version in versions.items():
                ceiling = ceilings.get(coord)
                if ceiling is None:
                    continue
                directory = "/" + root.rel if root.rel else "/"
                maximum = ceiling.get("maxByDirectory", {}).get(directory, ceiling["max"])
                self.assertTrue(
                    gate.within(version, maximum),
                    f"{root.label}: {coord} {version} is above its own ceiling {maximum}",
                )

    def test_agp9_toolchain_covers_every_root(self):
        agp = next(c for c in self.table["ceilings"] if c["coordinate"] == "com.android.application")
        self.assertEqual(agp["max"], "9.4.0")
        self.assertEqual(self.table["envelope"]["minGradleForAgp9"], "9.6.0")
        self.assertEqual(self.table["envelope"]["builtinKotlinVersionByAgp"]["9.4.0"], "2.2.10")
        self.assertIn("next suite-wide Android toolchain migration", agp["reason"])
        self.assertIn(
            "next suite-wide Android toolchain migration",
            agp["reasonByDirectory"]["/launcher"],
        )
        for root in self.roots:
            self.assertEqual(root.agp, "9.4.0", root.label)
            self.assertGreaterEqual(
                gate.parse_version(root.wrapper),
                gate.parse_version("9.6.0"),
                f"{root.label} is on AGP 9 but its wrapper is below the 9.6.0 floor",
            )

    def test_completed_migration_and_maintenance_boundaries_are_recorded(self):
        steps = self.table["migration"]["steps"]
        self.assertGreaterEqual(len(steps), 4)
        self.assertIn("target API 37", steps[0])
        self.assertIn("AGP 9.4.0", steps[1])


# ---------------------------------------------------------------------------
# the repo as it stands
# ---------------------------------------------------------------------------

class RepoIsInsideItsEnvelope(unittest.TestCase):
    def test_the_gate_passes(self):
        gate.problems.clear()
        gate.receipt.clear()
        with contextlib.redirect_stdout(io.StringIO()):
            code = gate.main()
        self.assertEqual(code, 0, "build envelope gate failed:\n" + "\n".join(gate.problems))

    def test_dependabot_yml_matches_its_generator(self):
        import build_dependabot

        self.assertEqual(
            gate.DEPENDABOT.read_text(encoding="utf-8"),
            build_dependabot.render(),
            "dependabot.yml has drifted — run: python tools/build_dependabot.py",
        )

    def test_min_sdk_21_modules_are_the_reason_appcompat_is_capped(self):
        table = json.loads((ROOT / "tools" / "gradle_envelope.json").read_text(encoding="utf-8"))
        appcompat = next(c for c in table["ceilings"] if c["coordinate"] == "androidx.appcompat:appcompat")
        self.assertIn("minSdk", appcompat["reason"])
        # The modules that both floor at 21 and declare appcompat. glyphs/ is
        # also minSdk 21 but has no dependencies at all, so it is not part of
        # why the cap exists.
        at_21 = sorted(
            m.path.relative_to(ROOT).as_posix()
            for r in gate.discover_roots()
            for m in r.modules
            if m.min_sdk == 21 and "androidx.appcompat:appcompat" in m.deps
        )
        self.assertEqual(at_21, ["app"])

    def test_doctor_is_the_only_compose_module(self):
        composing = [
            m.path.relative_to(ROOT).as_posix()
            for r in gate.discover_roots()
            for m in r.modules
            if m.compose_enabled
        ]
        self.assertEqual(composing, ["doctor/app"])


# ---------------------------------------------------------------------------
# mutants — each one breaks a rule the gate claims to enforce
# ---------------------------------------------------------------------------

class Mutants(unittest.TestCase):
    def test_control_scratch_copy_passes(self):
        with ScratchRepo() as repo:
            code, problems = repo.run()
            self.assertEqual(code, 0, f"scratch copy of a green repo should pass:\n{problems}")

    def test_bumping_core_ktx_past_its_ceiling_is_caught(self):
        with ScratchRepo() as repo:
            repo.edit("app/build.gradle.kts", "core-ktx:1.13.1", "core-ktx:1.19.0")
            repo.assert_blocked("core-ktx:1.19.0", "core-ktx above ceiling")

    def test_dropping_one_ignore_rule_is_caught(self):
        # This is the actual 9f5d266d regression: the rules vanish from the YAML
        # and nothing notices until four PRs go red.
        with ScratchRepo() as repo:
            repo.edit(
                ".github/dependabot.yml",
                '      - dependency-name: "androidx.core:core-ktx"\n'
                '        update-types: ["version-update:semver-patch", '
                '"version-update:semver-minor", "version-update:semver-major"]\n',
                "",
            )
            repo.assert_blocked("does not ignore androidx.core:core-ktx", "dropped ignore rule")

    def test_a_new_gradle_root_without_a_dependabot_entry_is_caught(self):
        with ScratchRepo() as repo:
            text = repo.path(".github/dependabot.yml").read_text(encoding="utf-8")
            start = text.index('  # shift')
            end = text.index("  # motion-plugin")
            repo.path(".github/dependabot.yml").write_text(text[:start] + text[end:], encoding="utf-8")
            repo.assert_blocked("no dependabot.yml entry", "unwatched gradle root")

    def test_a_suite_ci_platform_that_lies_is_caught(self):
        with ScratchRepo() as repo:
            repo.edit(
                ".github/workflows/suite-ci.yml",
                "gradle: doctor/app/build.gradle.kts\n            compileSdk: 37",
                "gradle: doctor/app/build.gradle.kts\n            compileSdk: 36",
            )
            repo.assert_blocked("declares compileSdk 36 but", "matrix compileSdk disagrees with the build file")

    def test_hard_coding_the_platform_install_again_is_caught(self):
        # The regression this replaced: one platform installed for all seven
        # matrix entries, including the one that compiles against a newer API.
        with ScratchRepo() as repo:
            repo.edit(
                ".github/workflows/suite-ci.yml",
                '"platforms;android-${{ matrix.platformId || matrix.compileSdk }}"',
                '"platforms;android-34"',
            )
            repo.assert_blocked("hard-coded Android platform", "platform install no longer follows the matrix")

    def test_a_platform_id_that_is_not_the_compile_sdk_is_caught(self):
        # The 37 entry states its package id as platformId because API 37
        # carries a minor version. That escape hatch must not let a job install
        # somebody else's platform while declaring compileSdk 37.
        with ScratchRepo() as repo:
            repo.edit(
                ".github/workflows/suite-ci.yml",
                "compileSdk: 37\n            platformId: 37.0",
                "compileSdk: 37\n            platformId: 36.1",
            )
            repo.assert_blocked("not a minor version of its compileSdk", "platformId drifts from compileSdk")

    def test_agp9_rejects_external_kotlin_android(self):
        with ScratchRepo() as repo:
            repo.edit(
                "doctor/build.gradle.kts",
                '    id("com.android.application") version "9.4.0" apply false\n',
                '    id("com.android.application") version "9.4.0" apply false\n'
                '    id("org.jetbrains.kotlin.android") version "2.2.10" apply false\n',
            )
            repo.assert_blocked("has built-in Kotlin; remove the external", "duplicate Kotlin plugin")

    def test_motion_external_kotlin_requires_the_explicit_builtin_opt_out(self):
        with ScratchRepo() as repo:
            repo.edit(
                "motion-plugin/gradle.properties",
                "android.builtInKotlin=false",
                "android.builtInKotlin=true",
            )
            repo.assert_blocked("external Kotlin is permitted only when gradle.properties", "Motion Kotlin opt-out")

    def test_motion_external_kotlin_requires_the_legacy_android_dsl(self):
        with ScratchRepo() as repo:
            repo.edit(
                "motion-plugin/gradle.properties",
                "android.newDsl=false",
                "android.newDsl=true",
            )
            repo.assert_blocked("requires android.newDsl=false", "Motion legacy DSL opt-out")

    def test_kotlin_2_with_the_old_compose_dsl_is_caught(self):
        with ScratchRepo() as repo:
            repo.edit(
                "doctor/app/build.gradle.kts",
                "    compileOptions {\n",
                '    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }\n\n'
                "    compileOptions {\n",
            )
            repo.assert_blocked("still sets kotlinCompilerExtensionVersion", "obsolete Compose DSL")

    def test_compose_without_its_compiler_plugin_is_caught(self):
        with ScratchRepo() as repo:
            repo.edit(
                "doctor/app/build.gradle.kts",
                '    id("org.jetbrains.kotlin.plugin.compose")\n',
                "",
            )
            repo.assert_blocked("needs `org.jetbrains.kotlin.plugin.compose` applied", "missing Compose plugin")

    def test_a_kotlin_sub_plugin_out_of_lockstep_with_builtin_is_caught(self):
        with ScratchRepo() as repo:
            repo.edit(
                "motion-plugin/build.gradle.kts",
                'id("org.jetbrains.kotlin.plugin.parcelize") version "2.4.10"',
                'id("org.jetbrains.kotlin.plugin.parcelize") version "2.4.11"',
            )
            table = repo.envelope()
            ceiling = next(c for c in table["ceilings"] if c["coordinate"] == "org.jetbrains.kotlin.plugin.parcelize")
            ceiling["maxByDirectory"]["/motion-plugin"] = "2.4.11"
            repo.write_envelope(table)
            repo.assert_blocked("must match Kotlin 2.4.10", "Parcelize out of lockstep")


    def test_agp_10_is_caught_everywhere(self):
        with ScratchRepo() as repo:
            repo.edit("build.gradle.kts", 'version "9.4.0"', 'version "10.0.0"')
            repo.assert_blocked("next breaking major", "AGP 10 on the repo root")

    def test_next_breaking_agp_major_is_caught(self):
        with ScratchRepo() as repo:
            repo.edit("build.gradle.kts", 'version "9.4.0"', 'version "10.0.0"')
            repo.assert_blocked("next breaking major", "AGP 10")

    def test_agp_beyond_the_tested_ceiling_is_caught(self):
        with ScratchRepo() as repo:
            repo.edit("shift/build.gradle.kts", 'version "9.4.0"', 'version "9.5.0"')
            repo.assert_blocked("above its ceiling 9.4.0", "AGP 9.5.0 beyond tested ceiling")

    def test_a_wrapper_below_the_agp_floor_is_caught(self):
        with ScratchRepo() as repo:
            props = "ticker/android/gradle/wrapper/gradle-wrapper.properties"
            repo.edit(
                props,
                f"gradle-{wrapper_on_disk(repo.root / 'ticker/android')}-bin.zip",
                "gradle-8.2-bin.zip",
            )
            repo.assert_blocked("below 9.6.0", "Gradle under the AGP 9.x floor")

    def test_a_dead_ceiling_is_caught(self):
        with ScratchRepo() as repo:
            table = repo.envelope()
            table["ceilings"].append({
                "coordinate": "com.example:unused",
                "max": "1.0.0",
                "blockedUpdateTypes": [
                    "version-update:semver-minor",
                    "version-update:semver-major",
                ],
                "reason": "A ceiling on something the suite does not declare.",
                "evidence": ["https://example.com"],
            })
            repo.write_envelope(table)
            repo.assert_blocked("no Gradle root declares it", "dead ceiling")

    def test_a_release_workflow_with_the_wrong_platform_is_caught(self):
        with ScratchRepo() as repo:
            # Core Doctor installs the API 37 platform in both jobs. Downgrade
            # both direct SDK-manager requests and fallbacks so one remaining
            # correct job cannot mask the regression.
            repo.edit(
                ".github/workflows/core-doctor-apk.yml",
                '"platforms;android-37.0" "build-tools;36.0.0"',
                '"platforms;android-36" "build-tools;36.0.0"',
                everywhere=True,
            )
            repo.assert_blocked("installs only", "doctor workflow platform mismatch")


class LauncherGradleDiagnosticExtraction(unittest.TestCase):
    def test_kotlin_warnings_do_not_mask_actual_build_errors(self):
        warning = "w: src/Main.kt:17: this warning mentions error: only as prose"
        selected = launcher_diagnostics.select_diagnostics([
            warning,
            "e: src/Main.kt:24: unresolved reference: missingSymbol",
            "FAILURE: Build failed with an exception.",
            "* What went wrong:",
            "> Task :app:compileDebugKotlin FAILED",
        ])
        self.assertNotIn(warning, selected)
        self.assertIn("e: src/Main.kt:24: unresolved reference: missingSymbol", selected)
        self.assertIn("FAILURE: Build failed with an exception.", selected)

    def test_a_failing_unit_test_is_named_with_its_exception(self):
        selected = launcher_diagnostics.select_diagnostics([
            "> Task :app:testDebugUnitTest",
            "",
            "HomeScreenTest > rowEndsHoldFocusAndUpFromTheTopReachesCustomise FAILED",
            "    org.junit.ComparisonFailure at HomeScreenTest.kt:121",
            "",
            "29 tests completed, 1 failed",
            "",
            "> Task :app:testDebugUnitTest FAILED",
            "FAILURE: Build failed with an exception.",
            "* What went wrong:",
            "Execution failed for task ':app:testDebugUnitTest'.",
            "> There were failing tests. See the report at: file:///report/index.html",
        ])
        self.assertIn("HomeScreenTest > rowEndsHoldFocusAndUpFromTheTopReachesCustomise FAILED", selected)
        self.assertIn("org.junit.ComparisonFailure at HomeScreenTest.kt:121", selected)
        self.assertLess(
            selected.index("HomeScreenTest > rowEndsHoldFocusAndUpFromTheTopReachesCustomise FAILED"),
            selected.index("FAILURE: Build failed with an exception."),
        )

    def test_warning_only_log_falls_back_without_emitting_a_warning_annotation(self):
        warning = "w: src/Main.kt:17: this warning mentions error: only as prose"
        self.assertEqual(
            launcher_diagnostics.select_diagnostics([warning]),
            [launcher_diagnostics.GENERIC_FAILURE],
        )


class PrivateLauncherPrototypeContract(unittest.TestCase):
    """Source and manifest invariants of the launcher prototype (0.3).

    Behaviour - what the remote reaches, that focus never drops or jumps, that
    panels trap focus, that favourites keep their order and survive uninstalls,
    that settings persist - is checked on the real activity by the Robolectric
    suite in launcher/app/src/test (HomeScreenTest, HomeOpensTest, ModelTest),
    which the launcher CI job runs before lint and assemble. These checks pin
    what must never change regardless of how the screen is drawn.
    """

    ANDROID = "http://schemas.android.com/apk/res/android"
    SRC = ROOT / "launcher/app/src/main/java/tv/corebuilds/launcher"
    MANIFEST = ROOT / "launcher/app/src/main/AndroidManifest.xml"
    ACTIVITY = SRC / "LauncherActivity.kt"
    APPS = SRC / "LauncherApps.kt"
    PREFERENCES = SRC / "LauncherPreferences.kt"
    UI = SRC / "LauncherUi.kt"
    PACKS = SRC / "IconPacks.kt"
    TESTS = ROOT / "launcher/app/src/test/java/tv/corebuilds/launcher"

    def setUp(self):
        self.manifest = ET.parse(self.MANIFEST).getroot()

    def test_registers_home_tv_and_standard_launcher_entry_points(self):
        activity = next(
            node for node in self.manifest.findall("./application/activity")
            if node.get(f"{{{self.ANDROID}}}name") == ".LauncherActivity"
        )
        filters = []
        for node in activity.findall("intent-filter"):
            values = {
                child.get(f"{{{self.ANDROID}}}name")
                for child in list(node)
                if child.tag in {"action", "category"}
            }
            filters.append(values)
        self.assertIn(
            {
                "android.intent.action.MAIN",
                "android.intent.category.HOME",
                "android.intent.category.DEFAULT",
            },
            filters,
        )
        self.assertIn(
            {"android.intent.action.MAIN", "android.intent.category.LEANBACK_LAUNCHER"},
            filters,
        )
        self.assertIn(
            {"android.intent.action.MAIN", "android.intent.category.LAUNCHER"},
            filters,
        )

    def test_mockups_are_disclosed_design_illustrations_not_device_captures(self):
        note = (ROOT / "docs/mockups/README.md").read_text(encoding="utf-8")
        self.assertIn("NOT A SCREENSHOT", note)
        self.assertIn("not screenshots from an APK or Android TV device", note)
        self.assertIn("vendor logos or invented substitutes", note)
        for filename in ("core-launcher-home.png", "core-launcher-all-apps.png"):
            image = (ROOT / "docs/mockups" / filename).read_bytes()
            self.assertEqual(image[:8], b"\x89PNG\r\n\x1a\n")
            self.assertEqual(struct.unpack(">II", image[16:24]), (1920, 1080))

    def test_a_test_tag_only_builds_in_a_workflow_that_keeps_it_apart(self):
        import os
        if "-test" in os.environ.get("TAG", ""):
            self.assertEqual(
                os.environ.get("TEST_CHANNEL"), "launcher-test",
                "this copy of the release workflow would offer a test build to everyone: run it from the tag's own branch",
            )

    def test_release_lane_is_dispatch_only_beta_build_and_prerelease(self):
        workflow = (ROOT / ".github/workflows/core-launcher-release.yml").read_text(encoding="utf-8")
        readme = (ROOT / "launcher/README.md").read_text(encoding="utf-8")
        suite = (ROOT / "suite.json").read_text(encoding="utf-8")

        # suite.json owns every tag trigger in the repo (check_suite_truth.py),
        # and the launcher is deliberately not a suite app.
        self.assertIn("workflow_dispatch:", workflow)
        self.assertNotRegex(workflow, r"(?m)^\s*tags:")
        # A client holding only contents:write can start the lane without actions:write.
        self.assertIn("repository_dispatch:", workflow)
        self.assertIn("types: [launcher-release]", workflow)
        self.assertIn("github.event.client_payload.tag", workflow)
        self.assertNotIn("tv.corebuilds.launcher", suite)
        # Nothing publishes unless a human asks for it, and only as a pre-release.
        self.assertIn("publish:", workflow)
        self.assertIn("default: false", workflow)
        self.assertIn("--prerelease", workflow)
        self.assertIn("--verify-tag", workflow)
        self.assertIn("launcher-v[0-9]*", workflow)
        # A `-test` tag has its own release and feed: nobody on the normal beta is offered it.
        self.assertIn('[[ "$TAG" == *-test* ]] && channel=launcher-test', workflow)
        self.assertNotRegex(workflow, r"gh release (?:view|upload|create) launcher ")
        self.assertIn('feeds=("Latestrelease/$CHANNEL-version.json")', workflow)
        # The beta build type (not debuggable, its own package), signed with the
        # suite release key so betas install over each other and the in-app
        # updater's signature check passes; a run without the key refuses, and a
        # debug-signed APK is refused before anything publishes. Tests run first.
        self.assertIn(":app:testDebugUnitTest", workflow)
        self.assertNotIn("continue-on-error", workflow)  # a failing test stops the release
        self.assertIn(":app:assembleBeta", workflow)
        self.assertIn("tv.corebuilds.launcher.prototype.beta", workflow)
        self.assertNotIn("assembleRelease", workflow)
        self.assertIn("secrets.KEYSTORE_BASE64", workflow)
        self.assertIn("refusing to publish a differently signed launcher beta", workflow)
        self.assertIn('grep -q "CN=Android Debug"', workflow)
        self.assertLess(workflow.index("decode the release keystore"), workflow.index("Assemble beta APK"))
        # Installed betas poll Latestrelease/launcher-version.json, which may only
        # name an APK already on the floating `launcher` release.
        self.assertIn("releases/download/$CHANNEL/core-builds-launcher.apk", workflow)
        self.assertIn("--prerelease --latest=false", workflow)
        self.assertLess(workflow.index("Publish the floating launcher release"), workflow.index("Publish the updater manifest"))
        self.assertIn('generate_release_metadata.py "$CHANNEL"', workflow)
        updates = (self.SRC / "Updates.kt").read_text(encoding="utf-8")
        self.assertIn("Latestrelease/launcher-version.json", updates)
        self.assertIn("PackageManager.GET_SIGNING_CERTIFICATES", updates)
        self.assertIn('packageName.endsWith(".beta")', updates)
        # The gates run before a tag can ship anything.
        self.assertIn("tools/check_suite_truth.py", workflow)
        self.assertIn("tools/check_gradle_envelope.py", workflow)
        self.assertIn("tests/test_gradle_envelope.py", workflow)
        self.assertIn("BUILD_COMMIT.txt", workflow)
        # The asset is named for the version, not the tag, and a re-run repairs
        # an existing release instead of failing on it.
        self.assertIn('version="${TAG#launcher-v}"', workflow)
        # The release body states the build's own version and Android floor, read
        # from the tagged source, and a tag that disagrees with versionName is refused.
        # (launcher-v0.1.0's body was hand-written; 0.2 moved the floor to API 30.)
        self.assertIn('if [ "${TAG#launcher-v}" != "$version_name" ]', workflow)
        self.assertIn("(version $VERSION_NAME)", workflow)
        self.assertIn("minSdk $MIN_SDK, targetSdk $TARGET_SDK", workflow)
        self.assertNotIn("0.1.0-private", workflow)
        self.assertNotRegex(workflow, r"minSdk \d")
        # gh names an asset from the file itself (`path#label` only sets the
        # display label), so the APK is copied to the version-named file, and the
        # release body records that exact file's hash.
        self.assertIn(
            'apk="launcher/app/build/outputs/apk/beta/core-builds-launcher-$version-beta.apk"',
            workflow,
        )
        self.assertIn('cp launcher/app/build/outputs/apk/beta/app-beta.apk "$apk"', workflow)
        self.assertIn('apk_sha="$(sha256sum "$apk"', workflow)
        self.assertIn('"$apk"', workflow)
        self.assertNotIn("app-beta.apk#core-builds-launcher", workflow)
        # A re-run repairs an existing release instead of failing on it.
        self.assertIn('if gh release view "$TAG"', workflow)
        self.assertIn("--clobber", workflow)
        self.assertIn("Private pre-release lane", readme)
        self.assertIn("gh workflow run core-launcher-release.yml", readme)
        # The record must name the published artifact and admit which build the
        # device pass actually covered; a tag cut after the test cannot inherit it.
        self.assertIn("Tested build vs shipped tag", readme)
        self.assertIn("releases/tag/launcher-v", readme)
        self.assertRegex(readme, r"APK SHA-256 `[0-9a-f]{64}`")
        self.assertIn("not covered by the Google TV pass", readme)

    def test_offline_preview_dpad_uses_rendered_columns_and_crosses_up_from_first_row(self):
        generator = (ROOT / "tools/build_launcher_offline_preview.py").read_text(encoding="utf-8")
        preview = (ROOT / "docs/mockups/core-launcher-offline.html").read_text(encoding="utf-8")
        expected = (
            "const columns = items.filter(item => item.offsetTop === items[0].offsetTop).length || 1;",
            'const next = index + (direction === "up" ? -columns : columns);',
            'if (direction === "down") return;',
            'const nextGroupIndex = groupIndex + (direction === "up" ? -1 : 1);',
        )
        move = preview[preview.index("function move(direction)"):preview.index("function focusSelected()")]
        for snippet in expected:
            self.assertIn(snippet, generator)
            self.assertIn(snippet, move)
        self.assertNotIn('direction === "up" ? -6 : 6', move)

    def test_offline_html_preview_is_self_contained_and_disclosed(self):
        preview = (ROOT / "docs/mockups/core-launcher-offline.html").read_text(encoding="utf-8")
        self.assertIn("DESIGN ILLUSTRATION · NOT A SCREENSHOT", preview)
        self.assertIn("data:image/webp;base64,", preview)
        self.assertIn("no network requests", preview)
        self.assertIn("connect-src 'none'", preview)
        self.assertNotRegex(preview.lower(), r"<script[^>]+src\s*=")
        self.assertNotRegex(preview.lower(), r"<link[^>]+href\s*=")
        self.assertNotIn("fonts.googleapis.com", preview)
        self.assertNotIn("http://", preview)
        self.assertNotIn("https://", preview)
        self.assertNotIn("fetch(", preview)
        preview_readme = (ROOT / "docs/mockups/README.md").read_text(encoding="utf-8")
        self.assertIn("rendered column count", preview_readme)
        self.assertIn("not evidence of Android remote behavior", preview_readme)

    def test_app_visibility_and_permissions_are_narrow(self):
        query_pairs = set()
        for node in self.manifest.findall("queries/intent"):
            action = node.find("action")
            category = node.find("category")
            query_pairs.add((
                action.get(f"{{{self.ANDROID}}}name") if action is not None else None,
                category.get(f"{{{self.ANDROID}}}name") if category is not None else None,
            ))
        # Launchable activities, icon packs through the open launcher contract,
        # home feeds (docs/core-home-feed.md) and the keystone settings page.
        self.assertEqual(query_pairs, {
            ("android.intent.action.MAIN", "android.intent.category.LEANBACK_LAUNCHER"),
            ("android.intent.action.MAIN", "android.intent.category.LAUNCHER"),
            ("org.adw.launcher.THEMES", None),
            ("org.adw.launcher.icons.ACTION_PICK_ICON", None),
            ("tv.corebuilds.action.HOME_FEED", None),
            ("com.android.tv.settings.action.KEYSTONE_SETTING", None),
            # The TV's own Home: setup reads whether Core is it; Core Keys opens Core in its place.
            ("android.intent.action.MAIN", "android.intent.category.HOME"),
            # Customise > System > Core on this TV names other apps that filter the remote's keys.
            ("android.accessibilityservice.AccessibilityService", None),
            # Wallpaper plugins written for Projectivy's published plugin API (0.4.0).
            ("tv.projectivy.plugin.WALLPAPER_PROVIDER", None),
            # File pickers, so Core can leave out Google TV's "not supported" stub (0.4.2).
            ("android.intent.action.GET_CONTENT", "android.intent.category.OPENABLE"),
            ("android.intent.action.OPEN_DOCUMENT", "android.intent.category.OPENABLE"),
            # Live TV's Play with list: apps that open an http video stream (0.9.2).
            ("android.intent.action.VIEW", None),
            # Media apps' libraries as Home rows (MediaRows.kt, 0.9.2).
            ("android.media.browse.MediaBrowserService", None),
            # Apps that offer Android widgets (AndroidWidgets.kt, 0.9.2).
            ("android.appwidget.action.APPWIDGET_UPDATE", None),
            # The Assistant shortcut, found as Core's voice search finds it (Shortcuts.kt, 0.13.0).
            ("android.speech.action.WEB_SEARCH", None),
            ("android.intent.action.VOICE_ASSIST", None),
        })
        view_types = {d.get(f"{{{self.ANDROID}}}mimeType") for node in self.manifest.findall("queries/intent")
                      if node.find("action").get(f"{{{self.ANDROID}}}name") == "android.intent.action.VIEW"
                      for d in node.findall("data")}
        # Only video players: never every app that opens a link.
        self.assertEqual(view_types, {"video/*", "application/vnd.apple.mpegurl"})
        packages = {node.get(f"{{{self.ANDROID}}}name") for node in self.manifest.findall("queries/package")}
        # System > Core Builds apps sees the suite's own packages, and no others (CoreApps.kt, 0.4.3).
        suite = {"tv.corebuilds.iconpack", "tv.corebuilds.iconpack.play", "tv.corebuilds.glyphs", "dev.corebuilds.line",
                 "dev.corebuilds.shift", "dev.corebuilds.doctor", "tv.corebuilds.motion"}
        self.assertEqual(packages, {"tv.corebuilds.eq", "com.mediatek.tv.oneworld.tvcenter", "${applicationId}.keys"} | suite)
        permissions = {
            node.get(f"{{{self.ANDROID}}}name")
            for node in self.manifest.findall("uses-permission")
        }
        # Network and Watch Next only: no QUERY_ALL_PACKAGES, uninstall,
        # process-killing or overlay permission.
        # REQUEST_INSTALL_PACKAGES is the beta's updater: Android's own installer,
        # which asks the user to confirm every install.
        # WRITE_SECURE_SETTINGS (0.3.2) is a development permission Android never
        # grants on install: only the user's own `adb shell pm grant` gives it,
        # and Core uses it for one thing, checked below.
        # RECEIVE_BOOT_COMPLETED (0.4.4) runs BootRepair once per restart: it only
        # calls Bridge.restoreKeys, under the same rules as on resume.
        # UPDATE_PACKAGES_WITHOUT_USER_ACTION (0.4.4) lets App updates skip Android's
        # confirmation, which Android allows only for apps Core itself installed last.
        # ACCESS_NETWORK_STATE (0.4.4) is the top bar's network icon: an install-time
        # permission that reads the connection type and Wi-Fi strength, nothing more.
        # POST_NOTIFICATIONS (0.4.4) is one notice after a restart when Home could not be
        # repaired (RepairNotice.kt); asked for only from Status, when the user turns it on.
        self.assertEqual(permissions, {
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.INTERNET",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.READ_TV_LISTINGS",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
            "android.permission.WRITE_SECURE_SETTINGS",
        })
        receivers = self.manifest.findall("application/receiver")
        self.assertEqual([r.get(f"{{{self.ANDROID}}}name") for r in receivers], [".BootRepair", ".LiveReminders$Receiver", ".Updates$ResultReceiver"])
        # Live TV reminders' fallback alarm and the installer's answer: reached only through
        # Core's own PendingIntents, so not exported and with no filter anything could match.
        for r in receivers[1:]:
            self.assertEqual(r.get(f"{{{self.ANDROID}}}exported"), "false")
            self.assertEqual(r.findall("intent-filter"), [])
        # BootRepair is exported only because BOOT_COMPLETED is a system broadcast; it
        # listens for that and for Core's own update (MY_PACKAGE_REPLACED, which only
        # Android sends, and only to the updated app), and ignores anything else sent to it.
        boot = receivers[0]
        self.assertEqual([a.get(f"{{{self.ANDROID}}}name") for a in boot.findall("intent-filter/action")],
                         ["android.intent.action.BOOT_COMPLETED", "android.intent.action.MY_PACKAGE_REPLACED"])
        repair = (self.SRC / "BootRepair.kt").read_text(encoding="utf-8")
        self.assertIn("intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return", repair)
        self.assertIn("Bridge.restoreKeys(context)", repair)
        # Google Play Protect blocks a sideloaded app that declares an accessibility
        # service or a notification listener ("App blocked to protect your device",
        # seen on Google TV for 0.3.1), so both live in the Core Keys add-on (keys/),
        # checked below. The launcher has exactly two services (0.9.2), each bound only
        # by the system through its BIND_ permission: the screensaver and the refresh job.
        services = {s.get(f"{{{self.ANDROID}}}name"): s for s in self.manifest.findall("application/service")}
        self.assertEqual(set(services), {".CoreDream", ".CoreRefresh"})
        self.assertEqual(services[".CoreDream"].get(f"{{{self.ANDROID}}}permission"), "android.permission.BIND_DREAM_SERVICE")
        self.assertEqual([a.get(f"{{{self.ANDROID}}}name") for a in services[".CoreDream"].findall("intent-filter/action")],
                         ["android.service.dreams.DreamService"])
        self.assertEqual(services[".CoreRefresh"].get(f"{{{self.ANDROID}}}permission"), "android.permission.BIND_JOB_SERVICE")
        self.assertEqual(services[".CoreRefresh"].get(f"{{{self.ANDROID}}}exported"), "false")
        for s in services.values():
            self.assertIsNone(s.find("meta-data[@{%s}name='android.accessibilityservice']" % self.ANDROID))
        # The add-on's way in: one provider, behind a signature permission this manifest declares.
        providers = self.manifest.findall("application/provider")
        self.assertEqual([p.get(f"{{{self.ANDROID}}}name") for p in providers], [".BridgeProvider"])
        self.assertEqual(providers[0].get(f"{{{self.ANDROID}}}permission"), "${applicationId}.permission.BRIDGE")
        declared = {p.get(f"{{{self.ANDROID}}}name"): p.get(f"{{{self.ANDROID}}}protectionLevel") for p in self.manifest.findall("permission")}
        self.assertEqual(declared, {"${applicationId}.permission.BRIDGE": "signature"})
        bridge = (self.SRC / "Bridge.kt").read_text(encoding="utf-8")
        # call() is not covered by the provider's permission attribute: it checks the caller itself.
        self.assertIn("checkCallingPermission(Bridge.permission(ctx))", bridge)
        self.assertIn("callingPackage != Bridge.addonPackage(ctx)", bridge)

    def test_core_keys_addon_carries_only_the_two_services(self):
        addon = ET.parse(ROOT / "launcher/keys/src/main/AndroidManifest.xml").getroot()
        services = {node.get(f"{{{self.ANDROID}}}name"): node for node in addon.findall("application/service")}
        self.assertEqual(set(services), {".MediaListener", ".CoreKeysService"})
        self.assertEqual(
            services[".MediaListener"].get(f"{{{self.ANDROID}}}permission"),
            "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
        )
        # The add-on compiles the launcher's Kotlin: without kotlin.srcDir AGP's built-in Kotlin
        # leaves it out and the services crash with ClassNotFoundException (0.3.2, emulator).
        gradle = (ROOT / "launcher/keys/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('kotlin.srcDir("../app/src/main/java")', gradle)
        workflow = (ROOT / ".github/workflows/core-launcher-release.yml").read_text(encoding="utf-8")
        self.assertIn("Verify the add-on carries its two services", workflow)
        keys = services[".CoreKeysService"]
        self.assertEqual(keys.get(f"{{{self.ANDROID}}}permission"), "android.permission.BIND_ACCESSIBILITY_SERVICE")
        self.assertEqual(keys.get(f"{{{self.ANDROID}}}exported"), "false")
        access = (ROOT / "launcher/app/src/main/res/xml/core_access.xml").read_text(encoding="utf-8")
        self.assertIn('android:canRetrieveWindowContent="false"', access)
        # Nothing else: no activity, receiver or provider, no network, no installs.
        for kind in ("activity", "receiver", "provider"):
            self.assertEqual(addon.findall(f"application/{kind}"), [], kind)
        self.assertEqual(
            {n.get(f"{{{self.ANDROID}}}name") for n in addon.findall("uses-permission")},
            {"${launcherId}.permission.BRIDGE"},
        )
        # Same version as the launcher, and a build type for each of the launcher's.
        app = (ROOT / "launcher/app/build.gradle.kts").read_text(encoding="utf-8")
        gradle = (ROOT / "launcher/keys/build.gradle.kts").read_text(encoding="utf-8")
        import re as _re
        for key in ("versionCode", "versionName"):
            self.assertEqual(_re.search(key + r" = (\S+)", app)[1], _re.search(key + r" = (\S+)", gradle)[1], key)
        for suffix, launcher in ((".beta.keys", "prototype.beta"), (".xgimi.keys", "prototype.xgimi")):
            self.assertIn(f'applicationIdSuffix = "{suffix}"', gradle)
            self.assertIn(f'"tv.corebuilds.launcher.{launcher}"', gradle)
        self.assertIn('include(":keys")', (ROOT / "launcher/settings.gradle.kts").read_text(encoding="utf-8"))

    def test_network_is_https_and_limited_to_named_features(self):
        users = sorted(
            p.name for p in self.SRC.glob("*.kt")
            if "HttpURLConnection" in p.read_text(encoding="utf-8")
        )
        # Posters, weather, the wallpaper feed (CoreMotion fetches through
        # WallpaperStore), the beta's updater, and pictures a wallpaper plugin
        # names (https only, redirects checked, 25 MB cap), and the Core Builds
        # apps' feeds, read from the same Latestrelease folder as the updater's.
        # App updates reads the latest release of the catalog's repositories from api.github.com,
        # and downloads only that repository's own release assets (AppUpdateRules.isAssetOf).
        # Live TV (LiveTv.kt, and channel logos in LiveGuide.kt) talks only to the provider the
        # user typed in, and the logo links its list names: http or https, as IPTV panels serve.
        # Scores (Scores.kt) reads ESPN's public scoreboard, https only, that host only, no redirects,
        # and only once switched on under Customise › Scores.
        # TopLists.kt reads the lists a feed app names, https only, once one is a row on Home;
        # RadioStations.kt asks Radio Browser, that host only, no redirects, when the user searches.
        self.assertEqual(users, ["AppUpdates.kt", "ContinueWatching.kt", "CoreApps.kt", "LiveGuide.kt", "LiveTv.kt", "RadioStations.kt", "Scores.kt", "TopBarWidgets.kt", "TopLists.kt", "Updates.kt", "WallpaperPlugins.kt", "WallpaperStore.kt"])
        scores = (self.SRC / "Scores.kt").read_text(encoding="utf-8")
        self.assertIn('require(target.protocol == "https" && target.host == HOST)', scores)
        self.assertIn("conn.instanceFollowRedirects = false", scores)
        self.assertIn('fun enabled(context: Context) = prefs(context).getBoolean("on", false)', scores)
        live = (self.SRC / "LiveTv.kt").read_text(encoding="utf-8")
        self.assertIn('if (u.protocol != "http" && u.protocol != "https")', live)
        guide = (self.SRC / "LiveGuide.kt").read_text(encoding="utf-8")
        self.assertIn('if (target.protocol != "http" && target.protocol != "https") return null', guide)
        # Cleartext is allowed for that alone (res/xml/network_security_config.xml), so every
        # other fetch holds itself to https: fixed https prefixes, checked redirects, and an
        # http poster link upgraded before it is fetched.
        manifest = (self.SRC.parents[3] / "AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertIn('android:networkSecurityConfig="@xml/network_security_config"', manifest)
        core = (self.SRC / "Updates.kt").read_text(encoding="utf-8")
        self.assertIn('const val MANIFEST_PREFIX = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/"', core)
        self.assertIn('const val APK_PREFIX = "https://github.com/brevityA/CoreBuildsApps/releases/download/"', core)
        self.assertIn('check(next.protocol == "https" && next.host in UpdateRules.ALLOWED_HOSTS)', core)
        posters = (self.SRC / "ContinueWatching.kt").read_text(encoding="utf-8")
        self.assertIn('if (uri.startsWith("http://")) "https://" + uri.removePrefix("http://") else uri', posters)
        updates = (self.SRC / "AppUpdates.kt").read_text(encoding="utf-8")
        self.assertIn("AppUpdateRules.isAssetOf(source.repo, release.apkUrl)", updates)
        self.assertIn("theirs.intersect(mine).isNotEmpty()", updates)
        apps = (self.SRC / "CoreApps.kt").read_text(encoding="utf-8")
        self.assertIn("UpdateRules.isApprovedManifestUrl(url)", apps)
        self.assertIn("UpdateRules.isApprovedApkUrl(apk)", apps)
        # 0.13.3: the lists a feed app names stay on https; the radio directory is asked by name only.
        lists = (self.SRC / "TopLists.kt").read_text(encoding="utf-8")
        self.assertIn('require(target.protocol == "https")', lists)
        radio = (self.SRC / "RadioStations.kt").read_text(encoding="utf-8")
        self.assertIn('require(target.protocol == "https" && target.host == HOST)', radio)
        plugins = (self.SRC / "WallpaperPlugins.kt").read_text(encoding="utf-8")
        self.assertIn('require(target.protocol == "https")', plugins)
        sources = "".join(p.read_text(encoding="utf-8") for p in self.SRC.glob("*.kt"))
        import re as _re
        hosts = set(_re.findall(r'"https://([^/"?]+)', sources))
        self.assertEqual(hosts, {"raw.githubusercontent.com", "github.com", "api.github.com", "geocoding-api.open-meteo.com", "api.open-meteo.com", "site.api.espn.com", "all.api.radio-browser.info"})
        # The published list of servers names every one of them, so the doc cannot fall behind the code.
        doc = (self.SRC.parents[6] / "docs" / "NETWORK.md").read_text(encoding="utf-8")
        for host in hosts:
            self.assertIn("| `" + host + "` |", doc)
        # Core Keys compiles the launcher's sources, so what keeps it offline is its manifest: no INTERNET.
        keys = (self.SRC.parents[6] / "keys/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertNotIn("android.permission.INTERNET", keys)

    def test_the_phone_link_is_off_until_started_and_stays_on_the_home_network(self):
        # The one port Core opens: PhoneServer.kt, started only from Customise or Quick settings › Phone.
        both = {p.name: p.read_text(encoding="utf-8") for p in self.SRC.glob("*.kt")}
        self.assertEqual([n for n, s in both.items() if "ServerSocket(" in s], ["PhoneServer.kt"])
        self.assertEqual(sorted(n for n, s in both.items() if "PhoneLink.start(" in s), ["PhonePages.kt"])
        server = both["PhoneServer.kt"]
        self.assertIn("a is Inet4Address && a.isSiteLocalAddress", server)
        self.assertIn("if (!homeAddress(s.inetAddress)", server)
        self.assertIn("default-src 'none'", server)
        link = both["PhoneLink.kt"]
        self.assertIn("const val IDLE_MS = 30 * 60_000L", link)
        self.assertIn("if (Bridge.isAddon(app)) return false", link)
        # Typed words never reach the log, and the phone names a button, never a key code or a command.
        for name in ("PhoneLink.kt", "PhoneServer.kt", "PhoneInput.kt"):
            for line in both[name].splitlines():
                if "Log." in line:
                    self.assertNotRegex(line, r"\$(text|ask|plain|typed|link|url)|e\.message|, e\)", name)
        self.assertIn('Regex("[A-Za-z0-9 @._+:/,?=#-]{1,500}")', both["PhoneInput.kt"])
        # Core Keys may type into the field with the keyboard, only while the link is on, and never reads it.
        keys = both["CoreKeysService.kt"]
        self.assertIn("if (on) info.flags or bit else info.flags and bit.inv()", keys)
        for reading in ("getSurroundingText", "getTextBeforeCursor", "getSelectedText", "rootInActiveWindow", "takeScreenshot"):
            self.assertNotIn(reading, "".join(both.values()))
        access = (ROOT / "launcher/app/src/main/res/xml/core_access.xml").read_text(encoding="utf-8")
        self.assertIn('android:accessibilityFlags="flagRequestFilterKeyEvents"', access)
        doc = (ROOT / "launcher/docs/NETWORK.md").read_text(encoding="utf-8")
        self.assertIn("## Your phone, on the home network", doc)

    def test_home_never_forces_default_home_or_removes_apps(self):
        sources = "".join(p.read_text(encoding="utf-8") for p in self.SRC.glob("*.kt"))
        # The Home role is the user's choice: hand off to Android's settings.
        self.assertIn("Settings.ACTION_HOME_SETTINGS", sources)
        # Core may read whether it holds the Home role (adb commands page), never ask for it.
        for forbidden in ("createRequestRoleIntent", "addRoleHolder"):
            self.assertNotIn(forbidden, sources)
        role_lines = [l.strip() for l in sources.splitlines() if "RoleManager" in l]
        self.assertTrue(all("isRoleHeld(android.app.role.RoleManager.ROLE_HOME)" in l for l in role_lines), role_lines)
        # App actions are local: App info through Android Settings, no uninstall or kill.
        self.assertIn("Settings.ACTION_APPLICATION_DETAILS_SETTINGS", sources)
        self.assertIn('Uri.fromParts("package", app.packageName, null)', sources)
        for forbidden in ("Intent.ACTION_DELETE", "ACTION_UNINSTALL_PACKAGE", "killBackgroundProcesses", "Runtime.getRuntime().exec"):
            self.assertNotIn(forbidden, sources)
        # Secure settings, only ever with the user's own adb grant:
        # - Bridge.kt puts Core Keys back in the accessibility list after a
        #   force-stop (Keep Core Keys on), takes an idle one off and back on
        #   for KeysPark (0.11.2), and writes a per-app scene's two
        #   settings for the add-on, which holds no settings permission itself;
        # - TuneBox.kt (0.4.1, Tune this box) changes the five settings its Knob
        #   enum names, each remembered for Undo;
        # - AdbWireless.kt (0.6.0) switches Wireless debugging (adb_wifi_enabled)
        #   on for one command after a restart turned it off, and off again after.
        # - CoreDream.kt (0.9.2) sets Core as the screensaver from its On/Off
        #   switch, and puts the one from before back when it is switched off.
        import re as _re
        writers = sorted(p.name for p in self.SRC.glob("*.kt") if _re.search(r"Settings\.(Secure|Global|System)\.put", p.read_text(encoding="utf-8")))
        self.assertEqual(writers, ["AdbWireless.kt", "Bridge.kt", "CoreDream.kt", "TuneBox.kt"])
        dream = (self.SRC / "CoreDream.kt").read_text(encoding="utf-8")
        self.assertEqual(sorted(set(_re.findall(r"Settings\.(\w+)\.put\w+\(resolver, (\w+)", dream))), [("Secure", "ENABLED"), ("Secure", "KEY")])
        self.assertIn('private const val KEY = "screensaver_components"', dream)
        self.assertIn('private const val ENABLED = "screensaver_enabled"', dream)
        # Only the user's switch turns it on: never the adb run-all or the after-update repair.
        self.assertNotIn("DreamChoice", (self.SRC / "AdbWireless.kt").read_text(encoding="utf-8"))  # AdbCommands lives here
        wireless = (self.SRC / "AdbWireless.kt").read_text(encoding="utf-8")
        self.assertEqual(_re.findall(r"Settings\.Global\.put\w+\(context\.contentResolver, (\w+)", wireless), ["ADB_WIFI"])
        self.assertIn('private const val ADB_WIFI = "adb_wifi_enabled"', wireless)
        selfadb = (self.SRC / "SelfAdb.kt").read_text(encoding="utf-8")
        self.assertIn("if (switched) AdbWireless.setOn(context, false)", selfadb)
        bridge = (self.SRC / "Bridge.kt").read_text(encoding="utf-8")
        self.assertEqual(
            sorted(set(_re.findall(r"Settings\.Secure\.put\w+\(cr, Settings\.Secure\.(\w+)", bridge))),
            ["ACCESSIBILITY_ENABLED", "ENABLED_ACCESSIBILITY_SERVICES"],
        )
        self.assertIn("(list + keysComponent(context))", bridge)
        self.assertIn('val SCENE_KEYS = setOf("sleep_timeout", "match_content_frame_rate")', bridge)
        self.assertIn('require(key in SCENE_KEYS)', bridge)
        tune = (self.SRC / "TuneBox.kt").read_text(encoding="utf-8")
        self.assertEqual(
            sorted(_re.findall(r'Table\.(?:SECURE|GLOBAL), "(\w+)"', tune)),
            ["animator_duration_scale", "match_content_frame_rate", "sleep_timeout", "transition_animation_scale", "window_animation_scale"],
        )
        self.assertIn("knob.key", tune)

    def test_android_9_is_the_floor_and_the_old_crash_stays_fixed(self):
        build = (ROOT / "launcher/app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn("minSdk = 28", build)
        # The feed says so too: the updater holds back a build a TV's Android cannot install.
        meta = (ROOT / "tools/generate_release_metadata.py").read_text(encoding="utf-8")
        self.assertEqual(re.findall(r"^  'launcher(?:-test)?':.*'minSdk':(\d+)", meta, re.M), ["28", "28"])
        # What Core says each of the other apps needs is what each one is built with.
        apps = (self.SRC / "CoreApps.kt").read_text(encoding="utf-8")
        said = dict(re.findall(r'App\("(\w+)".*?-release\.apk", (\d+)\)', apps, re.S))
        roots = {"iconpack": "app", "eq": "coreeq/app", "line": "ticker/android/app", "shift": "shift/app", "doctor": "doctor/app", "motion": "motion-plugin/app"}
        self.assertEqual(said, {k: re.search(r"minSdk = (\d+)", (ROOT / d / "build.gradle.kts").read_text(encoding="utf-8"))[1] for k, d in roots.items()})
        ui = self.UI.read_text(encoding="utf-8")
        # 0.1.0 called window.insetsController before setContentView() and closed on open on API 30+.
        self.assertIn("window.decorView.windowInsetsController", ui)
        self.assertNotIn("window.insetsController", ui)
        opens = (self.TESTS / "HomeScreenTest.kt").read_text(encoding="utf-8")
        self.assertIn("sdk = [30, 31, 32, 33, 34, 35]", opens)
        workflow = (ROOT / ".github/workflows/core-launcher-prototype-ci.yml").read_text(encoding="utf-8")
        self.assertIn(":app:testDebugUnitTest", workflow)

    def test_catalog_skips_entries_this_launcher_has_no_permission_to_start(self):
        apps = self.APPS.read_text(encoding="utf-8")
        load = apps[apps.index("fun load(context: Context"):apps.index("internal fun canStart(")]
        # The guard runs before an entry can be kept, so a guarded LEANBACK entry
        # gives way to the package's startable LAUNCHER entry.
        self.assertLess(load.index("canStart(pm, context.packageName, activity.permission)"),
                        load.index("val previous = chosen[packageName]"))
        self.assertIn("pm.checkPermission(permission, ownPackage) == PackageManager.PERMISSION_GRANTED", apps)
        # Package art is the app's own unless the user picked an icon pack.
        self.assertIn("activity.loadBanner(pm)", apps)
        self.assertIn("resolved.loadIcon(pm)", apps)

    def test_favourites_keep_their_order_and_an_uninstalled_choice(self):
        preferences = self.PREFERENCES.read_text(encoding="utf-8")
        self.assertIn('KEY_FAVOURITES = "favourite_order"', preferences)
        # 0.1's unordered set migrates once, in the order 0.1 showed it.
        self.assertIn('KEY_LEGACY_PINS = "pinned_packages"', preferences)
        self.assertIn(".remove(KEY_LEGACY_PINS)", preferences)
        self.assertIn("Keep a user's choice while an app is uninstalled; never show it.", preferences)
        self.assertIn("they keep their saved slots", preferences)
        model = (self.TESTS / "ModelTest.kt").read_text(encoding="utf-8")
        self.assertIn("fun a01FavouriteSetMigratesInTheOrder01ShowedItAndKeepsUninstalledOnes()", model)
        self.assertIn("fun reorderingKeepsAnUninstalledFavouritesSlot()", model)

    def test_recent_history_is_bounded_local_and_never_repeats_a_favourite(self):
        preferences = self.PREFERENCES.read_text(encoding="utf-8")
        activity = self.ACTIVITY.read_text(encoding="utf-8")
        self.assertIn('KEY_RECENTS = "recent_packages"', preferences)
        self.assertIn("RECENTS_LIMIT = 5", preferences)
        self.assertIn("exclude = favourites.toSet() + hidden", preferences)
        self.assertIn("LauncherPreferences.recordLaunch(applicationContext, app.packageName)", activity)
        self.assertIn("No account, network sync, or analytics", preferences)

    def test_the_scan_reads_preferences_off_the_main_thread_and_coalesces(self):
        activity = self.ACTIVITY.read_text(encoding="utf-8")
        refresh = activity[activity.index(" fun refreshApps("):activity.index(" fun renderKey()")]
        callback = refresh[refresh.index("runOnUiThread {"):]
        destroy = activity[activity.index("override fun onDestroy()"):activity.index("public override fun onNewIntent(")]
        self.assertLess(refresh.index("LauncherPreferences.snapshot"), refresh.index("runOnUiThread"))
        self.assertLess(refresh.index("IconPacks.load"), refresh.index("runOnUiThread"))
        self.assertIn("private var rescanRequested = false", activity)
        self.assertIn("if (scanning) {", refresh)
        self.assertLess(callback.index("if (isFinishing || isDestroyed)"), callback.index("if (rescanRequested)"))
        self.assertLess(callback.index("renderShelves()"), callback.index("if (rescanRequested)"))
        self.assertIn("catch (_: RejectedExecutionException)", refresh)
        self.assertLess(destroy.index("rescanRequested = false"), destroy.index("appLoader.shutdown()"))
        # Installs and removals while Home is showing refresh it.
        self.assertIn("Intent.ACTION_PACKAGE_ADDED", activity)
        self.assertIn("Intent.ACTION_PACKAGE_REMOVED", activity)

    def test_back_never_leaves_home(self):
        activity = self.ACTIVITY.read_text(encoding="utf-8")
        self.assertIn("registerOnBackInvokedCallback", activity)
        self.assertIn('@SuppressLint("GestureBackNavigation")', activity)
        handle = activity[activity.index(" fun handleBack()"):activity.index(" fun goToTop()")]
        self.assertNotIn("finish()", handle)
        self.assertNotIn("super.onBackPressed", activity)

    def test_icon_packs_use_the_open_appfilter_contract(self):
        packs = self.PACKS.read_text(encoding="utf-8")
        self.assertIn('THEMES_ACTION = "org.adw.launcher.THEMES"', packs)
        # Every build of the icon pack counts as Core Builds banners. The Play build is
        # a separate package (`.play`), and a Google TV with only that one installed
        # got app art by default until both ids were listed here.
        pack_gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        glyphs_gradle = (ROOT / "glyphs/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('applicationId = "tv.corebuilds.iconpack"', pack_gradle)
        self.assertIn('applicationId = "tv.corebuilds.glyphs"', pack_gradle)
        self.assertIn('applicationIdSuffix = ".play"', pack_gradle)
        self.assertIn('applicationId = "tv.corebuilds.iconpack.glyphs"', glyphs_gradle)
        self.assertIn('applicationIdSuffix = ".play"', glyphs_gradle)
        self.assertIn(
            'CORE_BUILDS_BANNERS = listOf("tv.corebuilds.iconpack", "tv.corebuilds.iconpack.play")',
            packs,
        )
        self.assertIn(
            'CORE_BUILDS_GLYPHS = listOf("tv.corebuilds.glyphs", "tv.corebuilds.iconpack.glyphs", '
            '"tv.corebuilds.iconpack.glyphs.play")',
            packs,
        )
        self.assertIn('getIdentifier("appfilter", "xml", packageName)', packs)
        self.assertIn('assets.open("appfilter.xml")', packs)
        # A broken pack never takes the home screen down with it.
        self.assertIn("A malformed appfilter means no pack art, never a crashed home screen.", packs)

    def test_launcher_branding_starts_from_core_builds_icon_pack_assets(self):
        application = self.manifest.find("application")
        # 0.3 draws its own mark (a hexagon round 2 x 2 app tiles) beside the pack's.
        self.assertEqual(application.get(f"{{{self.ANDROID}}}icon"), "@drawable/core_launcher_mark")
        self.assertEqual(application.get(f"{{{self.ANDROID}}}banner"), "@drawable/core_launcher_banner")
        self.assertTrue((ROOT / "launcher/app/src/main/res/drawable-nodpi/core_launcher_mark.webp").is_file())
        self.assertTrue((ROOT / "launcher/app/src/main/res/drawable-nodpi/core_launcher_banner.webp").is_file())
        self.assertTrue((ROOT / "launcher/app/src/main/res/drawable-nodpi/core_builds_mark.webp").is_file())
        self.assertTrue((ROOT / "launcher/app/src/main/res/drawable-nodpi/core_builds_banner.webp").is_file())
        colors = ET.parse(ROOT / "launcher/app/src/main/res/values/colors.xml").getroot()
        palette = {node.get("name"): node.text for node in colors.findall("color")}
        # 0.3 takes the Core Builds configurator's tokens (brevitya.github.io/Core-Builds/configurator).
        self.assertEqual(palette["cb_background"], "#0A0D10")
        self.assertEqual(palette["cb_night"], "#11161B")
        self.assertEqual(palette["cb_panel"], "#182129")
        self.assertEqual(palette["cb_cyan"], "#22D3EE")
        # Outfit, the brand face Core EQ ships, under its licence.
        self.assertTrue((ROOT / "launcher/app/src/main/res/font/outfit.xml").is_file())
        self.assertTrue((ROOT / "launcher/app/src/main/assets/licenses/Outfit-OFL.txt").is_file())

    def test_documentation_links_implementation_and_hardware_signoff_record(self):
        readme = (ROOT / "launcher/README.md").read_text(encoding="utf-8")
        for source in (
            "LauncherActivity.kt",
            "LauncherApps.kt",
            "LauncherPreferences.kt",
            "IconPacks.kt",
            "SidePanel.kt",
            "HomeScreenTest.kt",
        ):
            self.assertIn(source, readme)
        self.assertIn("test_gradle_envelope.py", readme)
        self.assertIn("API level", readme)
        self.assertIn("single source of truth", readme)
        self.assertIn("**Validation owner:**", readme)
        self.assertIn("**Target completion date:**", readme)


if __name__ == "__main__":
    unittest.main()
