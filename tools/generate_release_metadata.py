#!/usr/bin/env python3
from __future__ import annotations
import argparse, hashlib, json, re
from datetime import date, timezone, datetime
from pathlib import Path

APPS = {
  # 'source' is the build's own manifest: the release publishes its notes, not
  # the previous release's (Latestrelease/ lags until this runs).
  'iconpack': {'gradle':'app/build.gradle.kts','metadata':'Latestrelease/version.json','source':'app/src/main/assets/version.json','apk':'iconpack-release.apk','tag':'iconpack','minSdk':21},
  'coreline': {'gradle':'ticker/android/app/build.gradle.kts','metadata':'Latestrelease/coreline-version.json','apk':'coreline-release.apk','tag':'coreline','minSdk':24},
  'coreshift': {'gradle':'shift/app/build.gradle.kts','metadata':'Latestrelease/shift-version.json','apk':'coreshift-release.apk','tag':'shift','minSdk':26},
  # Core EQ keeps its own changelog, so its release highlights are read from
  # the section this tag is publishing - never from the previous entry, which
  # is what the icon pack gets from app/src/main/assets/version.json.
  'coreeq': {'gradle':'coreeq/app/build.gradle.kts','metadata':'Latestrelease/coreeq-version.json','apk':'coreeq-release.apk','tag':'coreeq','notesTag':'coreeq-v','minSdk':30,'changelog':'coreeq/CHANGELOG.md'},
  # The launcher beta is not a suite app (no suite.json row), but its installs
  # update the same way: a floating `launcher` release and this feed.
  'launcher': {'gradle':'launcher/app/build.gradle.kts','metadata':'Latestrelease/launcher-version.json','apk':'core-builds-launcher.apk','tag':'launcher','notesTag':'launcher-v','minSdk':28,'changelog':'launcher/CHANGELOG.md','addonApk':'core-keys.apk'},
  # Test builds (`launcher-v*-test*`): the same APKs on their own release and feed.
  'launcher-test': {'gradle':'launcher/app/build.gradle.kts','metadata':'Latestrelease/launcher-test-version.json','apk':'core-builds-launcher.apk','tag':'launcher-test','notesTag':'launcher-v','minSdk':28,'changelog':'launcher/CHANGELOG.md','addonApk':'core-keys.apk'},
}

MAX_HIGHLIGHTS = 8
# The launcher's prompt shows new and fixed side by side. In 0.13.1 and older
# it grows with its notes: four a side push Update now and Later off a 1080p
# screen, and OK does nothing. So write the most important three first.
MAX_NOTES = 3
BULLET_LEAD = re.compile(r'^- \*\*(.+?)\*\*', re.M)
RELEASED_HEADING = re.compile(r'^## \[(?P<label>[^\]]+)\] — (?P<date>\d{4}-\d{2}-\d{2})\s*$', re.M)

def changelog_highlights(path, version):
    """The leads of the newest released section, in the order it was written.

    Core EQ's changelog is its own file, so the icon pack's stamper
    (tools/prepare_release.py) cannot be pointed at it - and its [Unreleased]
    block is empty by the time a tag build runs. This reads the section the tag
    names instead: `## [1.1.1] — 2026-10-05`. A missing file, a missing section
    or a section with no bold leads yields no highlights, which the updater
    treats as "no bullets", never as a failure.
    """
    try:
        text = Path(path).read_text(encoding='utf-8')
    except OSError:
        return []
    heading = None
    for match in RELEASED_HEADING.finditer(text):
        if match.group('label') == version:
            heading = match.end()
            break
    if heading is None:
        return []
    rest = text[heading + 1:]
    next_heading = re.search(r'^## ', rest, re.M)
    section = rest[:next_heading.start()] if next_heading else rest
    return [lead.strip() for lead in BULLET_LEAD.findall(section)][:MAX_HIGHLIGHTS]

BULLET = re.compile(r'^- \*\*(?P<lead>.+?)\*\*(?P<rest>.*)$', re.M)
SUBHEADING = re.compile(r'^### +(?P<name>.+?)\s*$', re.M)
MAX_DETAIL = 160

def _section(path, version):
    try:
        text = Path(path).read_text(encoding='utf-8')
    except OSError:
        return None
    for match in RELEASED_HEADING.finditer(text):
        if match.group('label') == version:
            rest = text[match.end() + 1:]
            nxt = re.search(r'^## ', rest, re.M)
            return rest[:nxt.start()] if nxt else rest
    return None

def _detail(rest):
    plain = re.sub(r'[`*]', '', rest).strip()
    m = re.match(r'(.+?[.!?])(?:\s|$)', plain)
    sentence = (m.group(1) if m else plain).strip()
    if len(sentence) > MAX_DETAIL:
        sentence = sentence[:MAX_DETAIL - 1].rsplit(' ', 1)[0] + '…'
    return sentence

def changelog_notes(path, version):
    """The section's bullets as {title, detail}, split into new and fixed.

    Bullets under a `### Fixed` heading are fixes; every other bold-led
    bullet (under `### New`, or with no heading, as before 0.3.3) is new.
    The detail is the first sentence after the bold lead, which the in-app
    prompt shows under it. At most MAX_NOTES of each, the first ones written.
    """
    section = _section(path, version)
    if section is None:
        return [], []
    new, fixed = [], []
    marks = [(m.start(), m.group('name').strip().lower()) for m in SUBHEADING.finditer(section)]
    for m in BULLET.finditer(section):
        heading = next((name for at, name in reversed(marks) if at < m.start()), '')
        note = {'title': m.group('lead').strip().rstrip('.'), 'detail': _detail(m.group('rest'))}
        (fixed if heading.startswith('fix') else new).append(note)
    return new[:MAX_NOTES], fixed[:MAX_NOTES]

def gradle_value(text, name):
    m=re.search(rf'{name}\s*=\s*(?:"([^"]+)"|(\d+))', text)
    if not m: raise SystemExit(f'missing {name}')
    return m.group(1) or m.group(2)

def sha256(path):
    h=hashlib.sha256()
    with open(path,'rb') as f:
        for chunk in iter(lambda:f.read(1024*1024), b''):
            h.update(chunk)
    return h.hexdigest()

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument('app', choices=APPS)
    ap.add_argument('--apk', required=True)
    ap.add_argument('--out')
    # The launcher's Core Keys add-on (launcher/keys/): same version, its own asset on the same release.
    ap.add_argument('--addon-apk')
    args=ap.parse_args()
    cfg=APPS[args.app]
    gradle=Path(cfg['gradle']).read_text()
    current={}
    meta_path=Path(cfg.get('source') or cfg['metadata'])
    if meta_path.exists(): current=json.loads(meta_path.read_text())
    version_name = gradle_value(gradle,'versionName')
    data={
      **current,
      'versionCode': int(gradle_value(gradle,'versionCode')),
      'versionName': version_name,
      'releaseDate': datetime.now(timezone.utc).date().isoformat(),
      'apkUrl': f"https://github.com/brevityA/CoreBuildsApps/releases/download/{cfg['tag']}/{cfg['apk']}",
      'apkSha256': sha256(args.apk),
      # Per-app: the icon pack's tags are plain `v*`, Core EQ's are
      # `coreeq-v*`, and a wrong tag in this URL is a 404 for the user.
      'releaseNotesUrl': (
        f"https://github.com/brevityA/CoreBuildsApps/releases/tag/{cfg['notesTag']}{version_name}"
        if cfg.get('notesTag')
        else 'https://github.com/brevityA/CoreBuildsApps/releases'
      ),
      'minSdk': cfg['minSdk'],
    }
    if cfg.get('addonApk'):
      # Rewritten every time like the highlights: never a stale add-on hash.
      data.pop('addon', None)
      if args.addon_apk:
        data['addon'] = {
          'versionCode': data['versionCode'],
          'versionName': version_name,
          'apkUrl': f"https://github.com/brevityA/CoreBuildsApps/releases/download/{cfg['tag']}/{cfg['addonApk']}",
          'apkSha256': sha256(args.addon_apk),
        }
    elif args.addon_apk:
      ap.error(f'{args.app} has no add-on')
    if cfg.get('changelog'):
      # Stale highlights would show the previous release's notes, so this key
      # is always rewritten - to the new section's leads, or to nothing.
      data['highlights'] = changelog_highlights(cfg['changelog'], version_name)
      if args.app in ('launcher', 'launcher-test'):
        # 0.3.3 and later show these in the update prompt; older betas read highlights.
        data['new'], data['fixed'] = changelog_notes(cfg['changelog'], version_name)
    out=Path(args.out or cfg['metadata'])
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(data, indent=2)+'\n')
    print(f'wrote {out}: {data["versionName"]} code {data["versionCode"]} sha {data["apkSha256"]}')
if __name__ == '__main__': main()
