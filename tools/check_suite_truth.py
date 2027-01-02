#!/usr/bin/env python3
"""Suite truth gate.

One registry (`suite.json`) owns app names, versions, package IDs, release tags,
Downloader codes, and Gradle paths. This check keeps README/agent docs/catalog/
update metadata from drifting back to stale release numbers.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
README_START = "<!-- suite-stamp:start -->"
README_END = "<!-- suite-stamp:end -->"


def fail(message: str) -> None:
    print(f"::error::{message}")
    raise AssertionError(message)


def read(path: str) -> str:
    p = ROOT / path
    if not p.exists():
        fail(f"missing {path}")
    return p.read_text(encoding="utf-8")


def gradle_value(source: str, name: str) -> str:
    match = re.search(rf"{name}\s*=\s*(?:\"([^\"]+)\"|(\d+))", source)
    if not match:
        fail(f"missing {name} in Gradle file")
    return match.group(1) or match.group(2)


def readme_stamp(suite: dict) -> str:
    from build_readme_badge import block
    return block(suite)


def check_suite_json() -> None:
    suite = json.loads(read("suite.json"))
    apps = suite.get("apps", {})
    expected = ["iconpack", "line", "shift", "motion", "doctor", "eq"]
    if list(apps.keys()) != expected:
        fail(f"suite.json apps must be in order {expected}")
    for key, app in apps.items():
        gradle = read(app["gradle"])
        version_name = gradle_value(gradle, "versionName")
        version_code = int(gradle_value(gradle, "versionCode"))
        if app["versionName"] != version_name:
            fail(f"suite.json {key}.versionName {app['versionName']} != Gradle {version_name}")
        if app["versionCode"] != version_code:
            fail(f"suite.json {key}.versionCode {app['versionCode']} != Gradle {version_code}")
        if f'applicationId = "{app["applicationId"]}"' not in gradle:
            fail(f"suite.json {key}.applicationId does not match {app['gradle']}")
    return suite


def check_iconpack_truth(suite: dict) -> None:
    icon = suite["apps"]["iconpack"]
    catalog = json.loads(read("tools/catalog.json"))
    # The build's own manifest tracks Gradle; the published one may lag it
    # until the release is tagged (see validate.py 5j), never lead it.
    latest = json.loads(read("app/src/main/assets/version.json"))
    published = json.loads(read("Latestrelease/version.json"))
    icons = catalog.get("icons", [])
    icon_count = len(icons)
    component_count = sum(len(row.get("components", [])) for row in icons)
    if catalog.get("meta", {}).get("version") != icon["versionName"]:
        fail("tools/catalog.json meta.version must match Icon Pack Gradle/suite versionName")
    if catalog.get("meta", {}).get("count") != icon_count:
        fail("tools/catalog.json meta.count must equal len(icons)")
    if icon.get("iconCount") != icon_count or icon.get("componentCount") != component_count:
        fail("suite.json iconpack counts must match catalog")
    if latest.get("versionName") != icon["versionName"] or latest.get("versionCode") != icon["versionCode"]:
        fail("app/src/main/assets/version.json must match Icon Pack suite/Gradle version")
    if latest.get("iconCount") != icon_count or latest.get("componentCount") != component_count:
        fail("app/src/main/assets/version.json counts must match catalog")
    if published.get("versionCode", 0) > icon["versionCode"]:
        fail("Latestrelease/version.json is ahead of the Icon Pack build")
    icon_list = read("docs/IconPackList.md")
    if f"`{icon_count}` icons" not in icon_list or f"pack v{icon['versionName']}" not in icon_list:
        fail("docs/IconPackList.md header drifted from suite/catalog")


def check_readme_stamp(suite: dict) -> None:
    readme = read("README.md")
    if README_START not in readme or README_END not in readme:
        fail("README suite table must be generated inside suite-stamp comments")
    current = readme[readme.index(README_START):readme.index(README_END) + len(README_END)]
    expected = readme_stamp(suite)
    if current != expected:
        fail("README suite-stamp block is stale; run python tools/build_readme_badge.py")


def check_stale_claims() -> None:
    files = ["README.md", "AGENTS.md", "docs/IconPackList.md", "tools/catalog.json"]
    # Core EQ's own version is never on this list: the list is for claims that have
    # gone stale, and the release being prepared is by definition current (1.7.1 and
    # 1.8.0 both had to be removed on their way in). catalog.json carries "v1.7.0"
    # legitimately as icon-pack mapping provenance, which a naive add would trip.
    stale = ["pack v1.8.1", "`921 icons`", "921 transparent icons", "40 icons", "78 components", "Four Android apps", "four apps"]
    for file in files:
        text = read(file)
        for needle in stale:
            # Version-shaped needles need a trailing boundary: "pack v1.8.1"
            # is stale, but "pack v1.8.10" merely contains it. Without the
            # lookahead, every 1.8.1x release trips its own staleness guard.
            pattern = re.escape(needle)
            if re.fullmatch(r"(?:pack )?v\d+\.\d+\.\d+", needle):
                pattern += r"(?!\d)"
            if re.match(r"^\d+ ", needle):
                # Count-shaped needles ("40 icons") must not trip on a larger
                # current count that merely ends in them ("940 icons").
                pattern = r"(?<!\d)" + pattern
            if re.search(pattern, text):
                fail(f"stale suite truth in {file}: {needle}")
    for old in ["CLAUDE.md", "START_HERE_CLAUDE.md", "patches/START_HERE_CLAUDE.md", "README-EXTRACT.txt"]:
        if (ROOT / old).exists():
            fail(f"stale agent/extract file must be removed or archived: {old}")


def check_line_v_trap() -> None:
    allowed = {"AGENTS.md", "docs/SUITE-POLISH-PLAN.md", "tools/check_suite_truth.py"}
    offenders: list[str] = []
    for path in [ROOT / ".github", ROOT / "docs", ROOT / "README.md"]:
        paths = [path] if path.is_file() else list(path.rglob("*"))
        for p in paths:
            if not p.is_file():
                continue
            rel = str(p.relative_to(ROOT))
            if rel in allowed or rel.startswith("docs/archive/"):
                continue
            try:
                text = p.read_text(encoding="utf-8")
            except UnicodeDecodeError:
                continue
            if re.search(r"(?<!core)line-v", text):
                offenders.append(rel)
    if offenders:
        fail("line-v* release prefix trap present outside docs warning: " + ", ".join(sorted(set(offenders))))


WORKFLOWS = ROOT / ".github" / "workflows"


def workflow_tag_globs(text: str) -> list[str]:
    """Every tag glob a workflow triggers on, from either YAML shape in use:
    `tags: ['v*']` and a block list of `- 'coreline-v*'` items."""
    globs: list[str] = []
    for inline in re.findall(r"^\s*tags:\s*\[([^\]]*)\]", text, flags=re.M):
        globs += [g.strip().strip("'\"") for g in inline.split(",") if g.strip()]
    for block in re.findall(r"^\s*tags:\s*\n((?:\s*-\s.+\n?)+)", text, flags=re.M):
        globs += [m.group(1).strip().strip("'\"")
                  for m in re.finditer(r"^\s*-\s*(.+?)\s*$", block, flags=re.M)]
    return [g for g in globs if g]


def check_release_tag_wiring(suite: dict) -> None:
    """A tag prefix is a release contract, and the two halves of it have drifted
    before: suite.json declared Icon Pack's prefix as bare `v` while
    `suite-release.yml` still triggered on `iconpack-v*` - a dead trigger that,
    if a tag ever used it, would publish a versioned release without moving the
    floating tag or shipping the Downloader assets. Hold every workflow trigger
    to a declared prefix, and require each declared prefix to have a trigger.
    """
    declared = {key: app["tagPrefix"] for key, app in suite["apps"].items()}
    seen: dict[str, list[str]] = {}
    for wf in sorted(WORKFLOWS.glob("*.yml")):
        for glob in workflow_tag_globs(wf.read_text(encoding="utf-8")):
            if not glob.endswith("*"):
                fail(f"{wf.name} triggers on tag pattern {glob!r}, which is not a "
                     f"`<prefix>*` release glob; suite.json tagPrefix must own it")
            prefix = glob[:-1]
            seen.setdefault(prefix, []).append(wf.name)
    matched = {key: prefix for key, prefix in declared.items() if prefix in seen}
    for key, prefix in declared.items():
        if key not in matched:
            fail(f"suite.json {key}.tagPrefix {prefix!r} has no workflow trigger; "
                 f"no workflow builds a release from a `{prefix}*` tag")
    for prefix, files in sorted(seen.items()):
        if prefix not in declared.values():
            fail(f"{', '.join(files)} triggers on tag {prefix}*, a prefix no app "
                 f"declares in suite.json (declared: {', '.join(sorted(set(declared.values())))})")


def check_agents_guide(suite: dict) -> None:
    """AGENTS.md is outside the README stamp, so its suite table and wallpaper
    count can rot without any other gate noticing. Hold them to suite.json and
    Wallpapers/manifest.json the same way the README stamp is held."""
    agents = read("AGENTS.md")
    by_id = {app["applicationId"]: (key, app["versionName"])
             for key, app in suite["apps"].items()}
    seen: set[str] = set()
    for pkg, ver in re.findall(
        r"^\| [^|\n]+\| [^|\n]+\| `([a-zA-Z0-9._]+)` \| `([^`]+)` \|",
        agents,
        flags=re.M,
    ):
        if pkg not in by_id:
            fail(f"AGENTS.md suite table has unknown package {pkg}")
        key, expected = by_id[pkg]
        if ver != expected:
            fail(f"AGENTS.md suite table {key} version {ver} != suite.json {expected}")
        seen.add(pkg)
    missing = [key for key, app in suite["apps"].items()
               if app["applicationId"] not in seen]
    if missing:
        fail("AGENTS.md suite table missing apps: " + ", ".join(missing))
    count = json.loads(read("Wallpapers/manifest.json"))["count"]
    if not re.search(rf"currently has {count} entries", agents):
        fail(f"AGENTS.md must state classic wallpaper count as 'currently has {count} entries'")


SUITE_HUB_RES = ROOT / "app" / "src" / "main" / "res" / "values" / "suite_hub.xml"


def suite_hub_xml(suite: dict) -> str:
    """The companion-app table the in-app suite hub reads.

    suite.json is a build-time registry and is not bundled into the APK, so
    the hub gets its own generated resource instead: names, applicationIds
    (the `<queries>` targets and launch probes) and Downloader codes, in
    name order so the file is diff-stable. A code the registry still holds
    as `[USER TO SUPPLY]` becomes an empty item - a hub that printed the
    placeholder would be sending people to type nonsense into Downloader.
    A retired app is left out: the hub is a list of things to install.
    """
    rows = sorted(
        (app.get("name", key), app.get("applicationId", ""),
         app.get("downloader", ""))
        for key, app in suite["apps"].items()
        if key != "iconpack" and not app.get("retired")
    )

    def escape(value: str) -> str:
        return (value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;"))

    def array(name: str, values: list) -> str:
        items = "".join(f"        <item>{escape(v)}</item>\n" for v in values)
        return f'    <string-array name="{name}">\n{items}    </string-array>\n'

    codes = ["" if code.startswith("[") else code for _, _, code in rows]
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Generated by tools/check_suite_truth.py in write mode. "
        "Do not edit by hand. -->\n"
        "<resources>\n"
        + array("suite_hub_names", [n for n, _, _ in rows])
        + array("suite_hub_pkgs", [p for _, p, _ in rows])
        + array("suite_hub_codes", codes)
        + "</resources>\n"
    )


def check_suite_hub(suite: dict) -> None:
    expected = suite_hub_xml(suite)
    write = "--write" in sys.argv
    if not SUITE_HUB_RES.is_file():
        if write:
            SUITE_HUB_RES.write_text(expected, encoding="utf-8")
            print(f"wrote {SUITE_HUB_RES.relative_to(ROOT)}")
            return
        fail("suite hub resource missing; run "
             "python tools/check_suite_truth.py --write")
    if SUITE_HUB_RES.read_text(encoding="utf-8") != expected:
        if write:
            SUITE_HUB_RES.write_text(expected, encoding="utf-8")
            print(f"refreshed {SUITE_HUB_RES.relative_to(ROOT)}")
            return
        fail("suite hub resource is stale against suite.json; run "
             "python tools/check_suite_truth.py --write")


def main() -> int:
    suite = check_suite_json()
    check_iconpack_truth(suite)
    check_readme_stamp(suite)
    check_stale_claims()
    check_line_v_trap()
    check_release_tag_wiring(suite)
    check_agents_guide(suite)
    check_suite_hub(suite)
    print("suite truth checks passed")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except AssertionError:
        raise SystemExit(1)
