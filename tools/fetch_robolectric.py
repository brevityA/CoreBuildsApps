#!/usr/bin/env python3
"""Fetch the Android jars Robolectric runs the launcher's tests on, before the tests start.

Robolectric downloads them itself, about 1 GB from Maven Central, in the middle of the tests
and with no second try, so one dropped download fails whichever test asked first. This puts
them where Robolectric looks (~/.m2), tries each one five times, and checks its SHA-512.
Files already there and whole are kept, so CI can cache the folder.

A version missing from the list costs nothing: Robolectric still downloads it for itself.
When Robolectric is updated, read the new list from ~/.m2 after a test run and change the
cache key in core-launcher-prototype-ci.yml and core-launcher-release.yml.
"""
from __future__ import annotations

import hashlib
import os
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ARTIFACT = "android-all-instrumented"
VERSIONS = (  # Robolectric 4.17
    "11-robolectric-6757853-i7",
    "12-robolectric-7732740-i7",
    "12.1-robolectric-8229987-i7",
    "13-robolectric-9030017-i7",
    "14-robolectric-10818077-i7",
    "15-robolectric-13954326-i7",
    "17-robolectric-15733970-i7",
)
CENTRAL = "https://repo1.maven.org/maven2"
TRIES = 5


def sha512(path: Path) -> str:
    digest = hashlib.sha512()
    with path.open("rb") as file:
        while block := file.read(1 << 20):
            digest.update(block)
    return digest.hexdigest()


def whole(path: Path) -> bool:
    """The file and its .sha512 are both there and agree."""
    side = path.with_name(path.name + ".sha512")
    return path.is_file() and side.is_file() and side.read_text().split()[:1] == [sha512(path)]


def download(url: str, target: Path) -> None:
    part = target.with_name(target.name + ".part")
    with urllib.request.urlopen(url, timeout=60) as reply, part.open("wb") as out:
        while block := reply.read(1 << 20):
            out.write(block)
    os.replace(part, target)


def fetch(repo: Path, base: str, relative: str, wait: float = 5) -> str:
    """Make one file whole; what happened, or an OSError after the last try."""
    path = repo / relative
    if whole(path):
        return f"kept     {path.name}"
    path.parent.mkdir(parents=True, exist_ok=True)
    problem = ""
    for attempt in range(1, TRIES + 1):
        try:
            download(f"{base}/{relative}.sha512", path.with_name(path.name + ".sha512"))
            download(f"{base}/{relative}", path)
            if whole(path):
                return f"fetched  {path.name}" + (f" (try {attempt})" if attempt > 1 else "")
            problem = "its SHA-512 does not match"
        except OSError as error:  # URLError, timeouts and dropped connections
            problem = str(error) or type(error).__name__
        if attempt < TRIES:
            time.sleep(wait * attempt)
    path.unlink(missing_ok=True)
    raise OSError(f"{path.name}: {problem}, after {TRIES} tries")


def main(repo: Path | None = None, base: str = CENTRAL, wait: float = 5) -> int:
    repo = repo or Path.home() / ".m2" / "repository"
    files = [
        f"org/robolectric/{ARTIFACT}/{version}/{ARTIFACT}-{version}.{kind}"
        for version in VERSIONS for kind in ("pom", "jar")
    ]
    failed = 0
    with ThreadPoolExecutor(4) as pool:
        for job in [pool.submit(fetch, repo, base, name, wait) for name in files]:
            try:
                print(job.result())
            except OSError as error:
                failed += 1
                print(f"::error title=Robolectric download::{error}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
