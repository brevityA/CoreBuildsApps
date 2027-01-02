"""Source-level contracts for the Core Shift content update path."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHIFT = ROOT / "shift" / "app" / "src" / "main"


def read(relative: str) -> str:
    return (SHIFT / relative).read_text(encoding="utf-8")


def test_shift_merges_remote_prequels_with_bundled_fallback():
    catalog = read("java/dev/corebuilds/shift/LiveEntry.kt")
    remote = read("java/dev/corebuilds/shift/RemoteLiveCatalog.kt")
    activity = read("java/dev/corebuilds/shift/MainActivity.kt")
    assert "loadCachedPrequels" in catalog
    assert "fun merge" in catalog
    assert "PREQUEL_FEED_URL" in remote
    assert "prequel_feed_json" in catalog
    assert "LiveCatalog.merge" in activity
    assert "refreshContent()" in activity


def test_remote_content_is_separate_from_apk_update():
    activity = read("java/dev/corebuilds/shift/MainActivity.kt")
    remote = read("java/dev/corebuilds/shift/RemoteLiveCatalog.kt")
    assert "UpdateChecker.check" in activity
    assert "networkSucceeded" in remote
    # The version pair is checked as agreement with the registry, not against a
    # literal. A test that names "the current release" has to be edited on every
    # release, and it fails for shipping a newer one — which is exactly how this
    # one ended up stale (2.3.4/10, while shift shipped 2.3.5/11) invisible: the
    # file had no runner. suite.json is the registry, and
    # tools/check_suite_truth.py already holds Gradle to it.
    suite = json.loads((ROOT / "suite.json").read_text())["apps"]["shift"]
    gradle = (ROOT / "shift/app/build.gradle.kts").read_text()
    assert f'versionName = "{suite["versionName"]}"' in gradle, \
        "shift Gradle versionName disagrees with suite.json"
    assert f'versionCode = {suite["versionCode"]}' in gradle, \
        "shift Gradle versionCode disagrees with suite.json"
    # Installed copies poll this file, and the tag workflow writes it once the
    # APK is published. It may lag Gradle, never lead it (audit_contract.py):
    # stamping it in the version-bump commit announces an APK nobody can get.
    update = json.loads((ROOT / "Latestrelease/shift-version.json").read_text())
    assert update["versionCode"] <= suite["versionCode"], \
        "shift update manifest is ahead of the build"
    if update["versionCode"] == suite["versionCode"]:
        assert update["versionName"] == suite["versionName"], \
            "shift update manifest names another version at the same code"
    assert "content_banner" in (SHIFT / "res/layout/activity_main.xml").read_text()
    assert "motion-prequels/prequel-feed.json" in remote


def test_app_has_immediate_procedural_seed_catalog_and_stage():
    seeds = SHIFT / "assets/manifest/prequels.json"
    stage = read("java/dev/corebuilds/shift/CoreMotionPreviewView.kt")
    activity = read("java/dev/corebuilds/shift/ProceduralPreviewActivity.kt")
    layout = (SHIFT / "res/layout/activity_main.xml").read_text()
    import json
    data = json.loads(seeds.read_text())
    assert len(data) == 16
    assert {entry["scene"] for entry in data} == set(range(16))
    assert "drawOrbitals" in stage and "drawHorizon" in stage
    assert "setScene" in activity
    assert "motion_stage" in layout
    assert "stage_title" in layout


def test_library_focus_path_is_explicit():
    activity = read("java/dev/corebuilds/shift/MainActivity.kt")
    layout = (SHIFT / "res/layout/activity_main.xml").read_text()
    assert "requestInitialFocus" in activity
    assert "requestFocus" in activity
    assert "descendantFocusability=\"afterDescendants\"" in layout
    # A held Down outruns the list, and Android's own search then lands in the
    # menu: rows pick the next row by position, and the menu ends at its end.
    adapter = read("java/dev/corebuilds/shift/LiveAdapter.kt")
    assert "moveRow" in adapter and "focusRow" in adapter
    assert 'nextFocusDown="@id/content_btn"' in layout
    # A ScrollView is focusable whatever its layout says.
    assert "R.id.rail_scroll).isFocusable = false" in activity


def test_focused_buttons_stay_readable():
    """Up to 2.3.5 the app drew focused labels in the background's own colour."""
    res = SHIFT / "res"
    for name in ("btn_text", "chip_text", "cta_text", "download_text"):
        text = (res / f"color/{name}.xml").read_text(encoding="utf-8")
        assert "state_focused" not in text, f"{name} changes its text colour on focus"
    for layout in (res / "layout").glob("*.xml"):
        text = layout.read_text(encoding="utf-8")
        assert "monospace" not in text, f"{layout.name} is not in the family's lettering"
        assert text.count("<Button") == text.count('style="@style/Shift.'  ) - text.count('style="@style/Shift.Label"'), (
            f"{layout.name} has a button without the shared style"
        )


def test_all_preview_and_quality_buttons_are_wired():
    activity = read("java/dev/corebuilds/shift/MainActivity.kt")
    procedural = read("java/dev/corebuilds/shift/ProceduralPreviewActivity.kt")
    for token in ("speed_slow", "speed_normal", "speed_fast", "length_10", "length_20", "length_30", "quality_1080", "quality_4k"):
        assert token in activity
    for token in ("proc_speed_slow", "proc_speed_normal", "proc_speed_fast", "proc_length_10", "proc_length_20", "proc_length_30"):
        assert token in procedural
    assert "setControls" in procedural and "setPreviewMotion" in activity


def test_quality_selector_is_wired_to_both_delivery_tiers():
    quality = read("java/dev/corebuilds/shift/QualityTier.kt")
    adapter = read("java/dev/corebuilds/shift/LiveAdapter.kt")
    downloader = read("java/dev/corebuilds/shift/LiveDownloader.kt")
    layout = (SHIFT / "res/layout/activity_main.xml").read_text()
    seeds = (SHIFT / "assets/manifest/prequels.json").read_text()
    assert "HD_1080" in quality and "UHD_4K" in quality
    assert "url4k" in quality and "urlFor" in downloader
    assert "setQuality" in adapter and "quality_1080" in layout and "quality_4k" in layout
    assert seeds.count('"url_4k"') == 16


def test_remote_posters_are_bounded_and_recycled_safely():
    loader = read("java/dev/corebuilds/shift/RemoteThumbLoader.kt")
    adapter = read("java/dev/corebuilds/shift/LiveAdapter.kt")
    assert "MAX_BYTES" in loader
    assert "readBounded" in loader or "total <= MAX_BYTES" in loader
    assert "RemoteThumbLoader.load" in adapter
    assert "holder.thumb.tag == loadedUrl" in adapter


def test_downloads_have_progress_bounded_integrity_and_retry_states():
    downloader = read("java/dev/corebuilds/shift/LiveDownloader.kt")
    adapter = read("java/dev/corebuilds/shift/LiveAdapter.kt")
    activity = read("java/dev/corebuilds/shift/MainActivity.kt")
    assert "MAX_VIDEO_BYTES" in downloader
    assert "StatFs" in downloader
    assert "isMp4" in downloader
    assert "onProgress" in downloader and "download_progress_fmt" in activity
    assert "retrying" in adapter and "R.string.retry" in adapter


def test_video_preview_uses_tv_transport_controls():
    activity = read("java/dev/corebuilds/shift/PreviewActivity.kt")
    layout = (SHIFT / "res/layout/activity_preview.xml").read_text()
    gradle = (ROOT / "shift/app/build.gradle.kts").read_text()
    assert "ExoPlayer" in activity and "MediaSession" in activity
    assert "KEEP_SCREEN_ON" in activity
    assert "PlayerView" in layout and "use_controller" in layout
    assert "media3-exoplayer" in gradle and "media3-session" in gradle


def test_feed_and_asset_hosts_are_not_arbitrary_relays():
    remote = read("java/dev/corebuilds/shift/RemoteLiveCatalog.kt")
    loader = read("java/dev/corebuilds/shift/RemoteThumbLoader.kt")
    for source in (remote, loader):
        assert "ALLOWED_" in source
        assert "protocol == \"https\"" in source
        assert "allowlisted" in source


def test_bundled_live_set_is_the_shipped_feed():
    """Core Shift lists its live set from the APK alone (LiveCatalog.load), so
    its copy of the feed has to be the feed. 2.3.5 still carried the 1.9.x
    copy after 2.4.0 replaced the set: ten rows (01-10) whose MP4s are gone,
    21 rows with no bundled poster, and none of loops 32-58.
    tools/build_motion_feed.py writes this copy; nothing else should."""
    bundled = SHIFT / "assets" / "manifest" / "live-feed.json"
    source = ROOT / "Motion" / "live-feed.json"
    assert bundled.read_bytes() == source.read_bytes(), (
        "shift's bundled live-feed.json differs from Motion/live-feed.json - "
        "run python tools/build_motion_feed.py"
    )
    feed = json.loads(source.read_text(encoding="utf-8"))
    live = ROOT / "Motion" / "live"
    thumbs = SHIFT / "assets" / "live_thumbs"
    posters = set()
    for entry in feed:
        clip = entry["url_1080p"].rsplit("/", 1)[1]
        assert (live / clip).is_file(), f"feed row {clip} has no MP4 in Motion/live/"
        poster = entry["url_img"].rsplit("/", 1)[1]
        posters.add(poster)
        bundled_poster = thumbs / poster
        assert bundled_poster.is_file(), f"shift has no bundled poster for {clip}"
        assert bundled_poster.read_bytes() == (live / "thumbs" / poster).read_bytes(), (
            f"shift's bundled poster {poster} is not the current one"
        )
    strays = sorted(p.name for p in thumbs.glob("*") if p.name not in posters)
    assert not strays, f"shift bundles posters for loops the feed no longer lists: {strays}"


def main() -> int:
    """Run every ``test_*`` in this module and report.

    This file used to be a list of bare test functions with no runner, so
    `python tests/<this file>` exited 0 having asserted nothing — every
    expectation inside it could rot silently, and some of them had.
    Discovering the functions here means a new test cannot escape the run.
    """
    tests = [(n, f) for n, f in sorted(globals().items())
             if n.startswith("test_") and callable(f)]
    failed = 0
    for name, fn in tests:
        try:
            fn()
            print(f"ok  {name}")
        except Exception as exc:
            failed += 1
            print(f"FAIL {name}: {exc!r}")
    print(f"{len(tests) - failed}/{len(tests)} passed")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
