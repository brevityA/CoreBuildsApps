#!/usr/bin/env python3
"""
New tests for Core Builds Icon Pack v1.5.1.

These are the contracts added in the robustness pass. They do not replace
tools/validate.py (12k+ catalog/PNG/appfilter checks). Run from anywhere:

    python3 tests/test_v151_robustness.py

Walks up from this file until it finds tools/catalog.json.
"""
from __future__ import annotations

import json
import re
import sys
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path


def find_root() -> Path:
    here = Path(__file__).resolve().parent
    for p in [here, *here.parents]:
        if (p / "tools" / "catalog.json").exists():
            return p
    raise SystemExit("could not find repo root (tools/catalog.json)")


ROOT = find_root()
RES = ROOT / "app" / "src" / "main" / "res"
KT = ROOT / "app" / "src" / "main" / "java" / "tv" / "corebuilds" / "iconpack"


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


class ManifestUpdaterTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mf = read("app/src/main/AndroidManifest.xml")

    def test_request_install_packages_declared(self):
        self.assertIn(
            "android.permission.REQUEST_INSTALL_PACKAGES",
            self.mf,
            "without this the system installer cannot be opened",
        )

    def test_file_provider_class(self):
        self.assertIn(
            "androidx.core.content.FileProvider",
            self.mf,
            "UpdateInstaller.install() crashes if the provider is missing",
        )

    def test_file_provider_authority(self):
        self.assertIn(
            'android:authorities="${fileProviderAuthority}"',
            self.mf,
        )

    def test_file_provider_not_exported(self):
        block = self.mf.split("FileProvider", 1)[1][:800]
        self.assertIn('android:exported="false"', block)
        self.assertIn('android:grantUriPermissions="true"', block)

    def test_file_paths_exposes_cache_updates(self):
        p = RES / "xml" / "file_paths.xml"
        self.assertTrue(p.exists(), "xml/file_paths.xml missing")
        body = p.read_text(encoding="utf-8")
        self.assertIn('name="updates"', body)
        self.assertIn('path="updates/"', body)

    def test_monet_and_at4k_are_queryable(self):
        for pkg in ("com.klevico.monet", "com.overdevs.at4k"):
            self.assertIn(
                f'<package android:name="{pkg}"',
                self.mf,
                f"API 30+ cannot see {pkg} without <queries>",
            )


class UpdateInstallerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = read(
            "app/src/main/java/tv/corebuilds/iconpack/UpdateInstaller.kt"
        )

    def test_authority_matches_manifest(self):
        # AUTHORITY is BuildConfig-supplied so the FileProvider authority
        # always matches the installed package. The contract is a chain:
        # the Gradle buildConfigField must equal the manifest authority,
        # and the code must defer to BuildConfig rather than hardcode it.
        self.assertIn(
            "val AUTHORITY: String = BuildConfig.UPDATE_AUTHORITY",
            self.src,
            "AUTHORITY must come from BuildConfig (per-pack), not a literal",
        )
        manifest = read("app/src/main/AndroidManifest.xml")
        authority = re.search(r'android:authorities="([^"]+)"', manifest)
        self.assertIsNotNone(authority, "FileProvider authority missing")
        gradle = read("app/build.gradle.kts")
        if authority.group(1) == "${fileProviderAuthority}":
            self.assertIn(
                'manifestPlaceholders["fileProviderAuthority"] = "tv.corebuilds.iconpack.update"',
                gradle,
                "production FileProvider placeholder must have the production authority",
            )
        else:
            self.assertIn(
                f'\\"{authority.group(1)}\\"',
                gradle,
                "UPDATE_AUTHORITY buildConfigField must equal the manifest authority",
            )

    def test_github_hosts_allowlisted(self):
        for host in (
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
        ):
            self.assertIn(host, self.src, f"missing allowlisted host {host}")

    def test_https_only(self):
        self.assertIn('protocol != "https"', self.src)

    def test_rejects_non_apk_magic(self):
        self.assertIn("0x50.toByte()", self.src)
        self.assertIn("0x4B.toByte()", self.src)
        self.assertIn("not a ZIP/APK", self.src)

    def test_min_apk_size_is_not_tiny(self):
        m = re.search(r"MIN_APK_BYTES\s*=\s*([\d_]+)L?", self.src)
        self.assertIsNotNone(m, "MIN_APK_BYTES missing")
        self.assertGreaterEqual(int(m.group(1).replace("_", "")), 200_000)


class PickerTests(unittest.TestCase):
    def test_always_returns_icon_resource(self):
        src = read("app/src/main/java/tv/corebuilds/iconpack/IconPicker.kt")
        self.assertIn("EXTRA_SHORTCUT_ICON_RESOURCE", src)
        self.assertIn("ShortcutIconResource.fromContext", src)
        self.assertIn("EXTRA_SHORTCUT_ICON", src)

    def test_pick_default_follows_the_stored_shape(self):
        src = read("app/src/main/java/tv/corebuilds/iconpack/MainActivity.kt")
        # Without a companion (the candidate build) the shipped default is
        # the banner (matching the appfilter); the picker opens on whatever
        # shape the user last delivered and the chips can still carve the
        # banner drawable out of the glyph name. With a companion the pack decides;
        # tests/test_glyphs_pack.py covers that side.
        self.assertIn("Prefs.pickerPrefersBanners(this)", src)
        self.assertIn("Prefs.set(this, Prefs.KEY_PICK_BANNERS, pickBanners)", src)
        self.assertIn("${item.drawable}_banner", src)
        self.assertIn("PICK_BANNER", src)
        self.assertIn("PICK_SQUARE", src)

    def test_install_retries_once_after_permission(self):
        src = read("app/src/main/java/tv/corebuilds/iconpack/MainActivity.kt")
        self.assertIn("installOffered", src)
        self.assertIn("UpdateInstaller.canInstall", src)
        self.assertIn("startInstall(file)", src)

    def test_installer_is_marked_offered_before_it_opens(self):
        # Ready resets installOffered and calls startInstall. If the flag is
        # still false when the installer opens, cancelling it resumes the
        # activity and onResume opens it again, in a loop.
        for name in ("MainActivity", "AboutActivity"):
            with self.subTest(name):
                src = read(f"app/src/main/java/tv/corebuilds/iconpack/{name}.kt")
                body = src[src.index("private fun startInstall(file: File)"):]
                body = body[:body.index("\n    private fun ")]
                self.assertRegex(
                    body,
                    r"installOffered = true\s*(//[^\n]*\s*)*try \{\s*UpdateInstaller\.install\(this, file\)",
                )


class ApplyTests(unittest.TestCase):
    def test_projectivy_contract_unchanged(self):
        src = read("app/src/main/java/tv/corebuilds/iconpack/ApplyIconPack.kt")
        self.assertIn("com.spocky.projengmenu.APPLY_ICONPACK", src)
        self.assertIn("com.spocky.projengmenu.extra.ICONPACK_PACKAGENAME", src)

    def test_monet_has_no_invented_apply_extra(self):
        src = read("app/src/main/java/tv/corebuilds/iconpack/ApplyIconPack.kt")
        self.assertIn("com.klevico.monet", src)
        self.assertIn("no incoming apply extra", src)
        self.assertNotRegex(
            src,
            r"com\.klevico\.monet\.APPLY_ICONPACK",
            "do not invent a Monet apply action — 1.0.76 has none",
        )


class MatchingTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        data = json.loads((ROOT / "tools" / "catalog.json").read_text())
        cls.twitch = next(i for i in data["icons"] if i["drawable"] == "twitch")
        cls.af = (RES / "xml" / "appfilter.xml").read_text(encoding="utf-8")

    def test_twitch_maps_starshot(self):
        self.assertIn(
            "tv.twitch.android.app/tv.twitch.starshot64.app.StarshotActivity",
            self.twitch["components"],
        )

    def test_twitch_maps_tv_landing(self):
        self.assertIn(
            "tv.twitch.android.app/tv.twitch.android.apps.TVLandingActivity",
            self.twitch["components"],
        )

    def test_twitch_appfilter_points_at_banner(self):
        for comp in (
            "tv.twitch.android.app/tv.twitch.starshot64.app.StarshotActivity",
            "tv.twitch.android.app/tv.twitch.android.apps.TVLandingActivity",
        ):
            self.assertIn(
                f'ComponentInfo{{{comp}}}" drawable="twitch_banner"',
                self.af,
            )

    def test_appfilter_default_is_banners(self):
        root = ET.parse(RES / "xml" / "appfilter.xml").getroot()
        for item in root.findall("item"):
            d = item.get("drawable") or ""
            self.assertTrue(
                d.endswith("_banner"),
                f"{item.get('component')} maps to {d} — banners are the "
                "icon pack's default since 1.9.5; glyphs are Core Builds Glyphs'",
            )


class VersionAndCiTests(unittest.TestCase):
    def test_gradle_and_version_json_agree(self):
        gradle = read("app/build.gradle.kts")
        ver = json.loads(read("app/src/main/assets/version.json"))
        catalog = json.loads(read("tools/catalog.json"))
        g_code = int(re.search(r"versionCode\s*=\s*(\d+)", gradle).group(1))
        g_name = re.search(r'versionName\s*=\s*"([^"]+)"', gradle).group(1)
        # The two sources must agree (the updater would otherwise advertise a
        # build that doesn't exist). Compare against each other, not a pinned
        # number, so a version bump doesn't break this test — only a mismatch does.
        self.assertEqual(ver["versionCode"], g_code)
        self.assertEqual(ver["versionName"], g_name)
        self.assertEqual(ver["iconCount"], catalog["meta"]["count"])
        self.assertEqual(
            ver["apkUrl"],
            "https://github.com/brevityA/CoreBuildsApps/releases/download/iconpack/iconpack-release.apk",
        )

    def test_ci_runs_build_banners(self):
        wf = read(".github/workflows/build.yml")
        self.assertIn("python tools/build_banners.py", wf)

    def test_iconpack_release_keeps_both_download_names(self):
        wf = read(".github/workflows/build.yml")
        self.assertIn("dist/iconpack-release.apk", wf)
        self.assertIn("dist/app-release.apk", wf)
        self.assertIn("git tag -f iconpack", wf)
        # The floating release must be created on the iconpack tag so the
        # stable URL (apkUrl in version.json) and Downloader 5270601 keep
        # resolving. Publish flow is draft-first (immutable release assets
        # cannot be patched after publish), asserted as its contract:
        self.assertIn("gh release create iconpack", wf)
        versioned = wf.split("- name: Publish versioned release", 1)[1]
        self.assertIn("--latest", versioned.split("- name:", 1)[0])
        stable = wf.split("- name: Publish stable Downloader release", 1)[1]
        self.assertIn("--latest=false", stable)

    def test_core_line_never_becomes_repository_latest(self):
        # Suite release publishes both Core Line releases (see the next test).
        wf = read(".github/workflows/suite-release.yml")
        self.assertIn("gh release edit \"$TAG\" --draft=false --latest=false", wf)
        self.assertIn("gh release edit coreline --draft=false --latest=false", wf)
        self.assertNotIn("--latest ", wf)  # bare --latest would claim Latest

    def test_core_line_has_one_publisher_and_the_feed_goes_last(self):
        # 1.5.0: two workflows each built and published, so the floating APK
        # the feed points at was not the file whose checksum the feed carried,
        # and every in-app update failed its checksum.
        apk = read(".github/workflows/core-line-apk.yml")
        self.assertNotIn("gh release", apk)
        self.assertNotIn("git push", apk)
        suite = read(".github/workflows/suite-release.yml")
        versioned = suite.index("- name: Publish GitHub Release assets")
        floating = suite.index("- name: Publish the floating Core Line release")
        feed = suite.index("- name: Sync updater metadata back to main")
        self.assertLess(versioned, feed)
        self.assertLess(floating, feed)
        self.assertIn("dist/coreline-release.apk", suite[floating:feed])

    def test_core_shift_has_one_publisher_and_the_feed_goes_last(self):
        # Core Shift kept the 1.5.0 wiring above until 2.3.7.
        apk = read(".github/workflows/core-shift-apk.yml")
        self.assertNotIn("gh release", apk)
        self.assertNotIn("git push", apk)
        suite = read(".github/workflows/suite-release.yml")
        floating = suite.index("- name: Publish the floating Core Shift release")
        feed = suite.index("- name: Sync updater metadata back to main")
        self.assertLess(suite.index("- name: Publish GitHub Release assets"), floating)
        self.assertLess(floating, feed)
        self.assertIn("dist/coreshift-release.apk", suite[floating:feed])
        self.assertIn("gh release edit shift --draft=false --latest=false", suite)


class MappingAndFocusTests(unittest.TestCase):
    def test_weatherbug_is_not_streamflix(self):
        catalog = json.loads(read("tools/catalog.json"))
        by = {i["drawable"]: i for i in catalog["icons"]}
        self.assertIn("weatherbug", by)
        self.assertEqual(
            by["weatherbug"]["components"],
            ["com.weatherbug.firetv/com.weatherbug.firetv.MainActivity"],
        )
        joined = " ".join(by["streamflix_2"]["components"])
        self.assertNotIn("weatherbug", joined)

    def test_seven_plus_maps_the_live_play_store_package(self):
        catalog = json.loads(read("tools/catalog.json"))
        by = {i["drawable"]: i for i in catalog["icons"]}
        comps = by["seven_plus"]["components"]
        self.assertIn("com.swm.live/au.com.seven.inferno.MainActivity", comps)
        self.assertIn("com.swm.live/.MainActivity", comps)



if __name__ == "__main__":
    print(f"repo {ROOT}", file=sys.stderr)
    suite = unittest.defaultTestLoader.loadTestsFromModule(sys.modules[__name__])
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(0 if result.wasSuccessful() else 1)
