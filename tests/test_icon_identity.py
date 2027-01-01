#!/usr/bin/env python3
"""Offline regressions for Core Builds style, colour parity and APK evidence.

Run after the generators: python tests/test_icon_identity.py
No downloaded APK, device, network, or optional APK parser is needed.
"""
from __future__ import annotations

import copy
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))

import brandmarks
from build_banners import render, render_glyph_only
from build_icons import validate
from drawable_art import art_path, read_aliases
from glyphs import (GLYPHS, declared_paints, monoline, render_svg, secondary_color,
                    secondary_errors, tertiary_color)
from icon_style import (CARD, CORE_MONOLINE, CORE_STROKES, LIGHT_INK, MIN_CONTRAST,
                        core_monoline_errors, contrast, display_accent)
from inspect_icon_apk import activity_name, launcher_components, resource_path
from svg_renderer import svg2png
from PIL import Image
from fontTools.pens.boundsPen import BoundsPen
from fontTools.svgLib.path import parse_path

CATALOG = json.loads((ROOT / "tools/catalog.json").read_text())
ICONS = CATALOG["icons"]
NODPI = ROOT / "app/src/main/res/drawable-nodpi"
ALIASES = read_aliases(ROOT / "app/src/main/res/values")
BY_ID = {i["drawable"]: i for i in ICONS}
NS = "http://schemas.android.com/apk/res/android"


class IdentityTests(unittest.TestCase):
    def test_catalog_accepts_every_icon(self):
        self.assertEqual(validate(ICONS, CATALOG["artwork"]), [])

    def test_glyphs_apps_keep_their_native_mark_when_the_pack_is_applied(self):
        import build_glyphs_branding as branding

        main = BY_ID["corebuilds"]
        for drawable in ("corebuilds_glyphs", "corebuilds_glyphs_pack"):
            icon = BY_ID[drawable]
            with self.subTest(drawable=drawable):
                self.assertEqual(icon["brand"], "corebuilds_glyphs")
                self.assertEqual(icon["style"], CORE_MONOLINE)
                self.assertEqual(icon["color"], "#A366FF")
                self.assertEqual(icon["color"], branding.ACCENT)
                self.assertIs(GLYPHS[icon["glyph"]], branding.glyph_mark)
                self.assertNotEqual(icon["glyph"], main["glyph"])
                self.assertNotEqual(icon["color"], main["color"])
                # Check the resolved art too: a bad alias could undo a correct
                # catalog and appfilter, for squares as well as banners.
                for suffix in ("", "_banner"):
                    with Image.open(art_path(NODPI, drawable + suffix, ALIASES)) as glyphs, \
                         Image.open(art_path(NODPI, main["drawable"] + suffix, ALIASES)) as pack:
                        self.assertNotEqual(glyphs.convert("RGBA").tobytes(),
                                            pack.convert("RGBA").tobytes())
                        self.assertNotEqual(glyphs.convert("RGBA").getchannel("A").tobytes(),
                                            pack.convert("RGBA").getchannel("A").tobytes(),
                                            "the glyphs apps must differ by shape, not only colour")

    def test_october_requests_use_reviewed_marks_not_generic_letter_shells(self):
        expected = {
            "sport_fm_tv": ("sportfm_crest", "#CE1039", "#E6EDF3", [1]),
            "tvlok": ("tvlok_play_tiles", "#17A5DF", "#8E46AE", [0]),
        }
        for drawable, (glyph, accent, second, parts) in expected.items():
            with self.subTest(drawable=drawable):
                self.assertTrue(drawable in BY_ID, f"missing requested icon: {drawable}")
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                self.assertEqual(icon["style"], CORE_MONOLINE)
                self.assertEqual(icon["color"], accent)
                self.assertEqual(icon["color_reviewed"], "2026-10-26")
                self.assertEqual(icon["secondary"]["color"], second)
                self.assertEqual(icon["secondary"]["parts"], parts)
                self.assertFalse(secondary_errors(icon))
                self.assertNotIn("mark", icon)
                self.assertNotIn("gradient", icon)
                self.assertIn("tools/reference/", icon["glyph_source"])

    def test_request_references_are_hash_pinned_and_not_runtime_art(self):
        for directory in ("sportfm-tv", "tvlok", "plezy", "streamfc", "radio-france",
                          "aurora-player", "blackout", "prism", "tvcalendar", "jellywatch",
                          "tivideck", "xtra-tv", "bitchord", "nightjar", "vypn",
                          "linkstreams", "ipvio-stream", "haven", "st-tv", "filmbox-stream",
                          "realjf", "electric-eel", "nuvio-reseq",
                          "cinaura", "xbplayer", "alaraby-plus", "rts-planeta", "anis-fm",
                          "tinycam-pro", "cinema-hq", "retro-weather", "backwhen-tv",
                          "nos-tv", "reezn", "grayjay", "imd-tv", "spelunkr", "sportzfy",
                          "vespertv", "vesper-home", "sofadrop", "birdytv"):
            root = ROOT / "tools/reference" / directory
            evidence = json.loads((root / "visual-references.json").read_text())
            self.assertTrue(evidence["usage"].startswith("reference-only"))
            for reference in evidence["references"]:
                with self.subTest(directory=directory, path=reference["path"]):
                    path = root / reference["path"]
                    self.assertEqual(hashlib.sha256(path.read_bytes()).hexdigest(),
                                     reference["sha256"])
                    if "size" in reference:
                        with Image.open(path) as image:
                            self.assertEqual(list(image.size), reference["size"])
                    if "source_resource" in reference:
                        receipt = json.loads((root / "receipt.json").read_text())
                        original = next(r for r in receipt["resources"]
                                        if r["path"] == reference["source_resource"])
                        self.assertEqual(original["export_sha256"], reference["source_sha256"])
            self.assertFalse(list(root.glob("*.apk")), "vendor APKs must not be committed")

    def test_november_requests_are_reviewed_marks(self):
        # 2.7.0 (14 November): every accent is the colour its hashed reference
        # really holds in the recorded box, and so is TiviDeck's blue T.
        from collections import Counter

        def sampled(ref, sample):
            with Image.open(ROOT / "tools/reference" / ref / sample["path"]) as image:
                pixels = [p for p in image.convert("RGB").crop(tuple(sample["box"])).getdata()
                          if not min(p) > 200 and max(p) > 60]
            return "#{:02X}{:02X}{:02X}".format(*Counter(pixels).most_common(1)[0][0])

        expected = {
            "tivideck": ("tivideck_td", "#0DE391", "tivideck", "#003CCF"),
            "xtra_tv": ("xtratv_x", "#9C68FF", "xtra-tv", LIGHT_INK),
            "bitchord": ("bitchord_strokes", "#FB4E66", "bitchord", None),
            "nightjar": ("nightjar_bird", "#F2A93B", "nightjar", None),
        }
        for drawable, (glyph, accent, ref, second) in expected.items():
            with self.subTest(drawable=drawable):
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                self.assertEqual(icon["style"], CORE_MONOLINE)
                self.assertEqual(icon["color"], accent)
                self.assertEqual(icon["color_reviewed"], "2026-11-14")
                self.assertIn(f"tools/reference/{ref}/", icon["glyph_source"])
                self.assertNotIn("unverified", icon, "a scanner-reported component is verified")
                evidence = json.loads((ROOT / "tools/reference" / ref
                                       / "visual-references.json").read_text())
                samples = evidence.get("color_samples") or [evidence["color_sample"]]
                self.assertEqual(sampled(ref, samples[0]), accent)
                self.assertEqual(samples[0]["color"], accent)
                if second is None:
                    self.assertNotIn("secondary", icon)
                else:
                    self.assertEqual(icon["secondary"]["color"], second)
                    self.assertEqual(icon["secondary"]["parts"], [0])
                    self.assertFalse(secondary_errors(icon))
                    if len(samples) > 1:
                        self.assertEqual(sampled(ref, samples[1]), second)

        # Core Motion joins the Core family: the suite accent, the hexagon.
        motion = BY_ID["coremotion"]
        self.assertEqual((motion["glyph"], motion["color"], motion["category"]),
                         ("coremotion_waves", "#00D4FF", "CORE"))
        self.assertEqual(motion["components"], ["tv.corebuilds.motion/tv.corebuilds.motion.SettingsActivity"])

        # VYPN's mark has no colour: the pack palette assigns one, and the
        # requester's component waits for a TV to confirm it.
        vypn = BY_ID["vypn"]
        self.assertEqual(vypn["glyph"], "vypn_wm")
        self.assertEqual(vypn["color_source"], "core-builds palette (no published brand colour found)")
        self.assertEqual(vypn["unverified"], vypn["components"])

        # Nuvio + IPTV (#484): all twelve launcher entries map to Nuvio TV, and
        # each one is in the receipt read from the fork's own manifests, which
        # is the evidence the original com.nuvio.tv set rests on, so none is
        # flagged. The receipt is the pin: twelve launchers, exactly the
        # catalog's twelve, the two device reports named, every file hashed.
        nuvio = BY_ID["nuvio"]
        livetv = [c for c in nuvio["components"] if c.startswith("com.nuvio.livetv/")]
        self.assertEqual(len(livetv), 12)
        self.assertFalse(set(livetv) & set(nuvio.get("unverified", [])))
        self.assertIn("tools/reference/nuvio-iptv/", nuvio["mapping_source"])
        receipt = json.loads((ROOT / "tools/reference/nuvio-iptv/receipt.json").read_text())
        self.assertEqual((receipt["application_id"], receipt["namespace"], receipt["ref"]),
                         ("com.nuvio.livetv", "com.nuvio.tv", "e4d3d6e"))
        self.assertEqual(sorted(l["component"] for l in receipt["launchers"]), sorted(livetv))
        self.assertEqual({l["component"].rsplit(".", 1)[1]: l["device_reported"]
                          for l in receipt["launchers"] if "device_reported" in l},
                         {"IptvIconDefault": "#358", "IptvIconGraphite": "#484"})
        for f in receipt["files"]:
            self.assertRegex(f["sha256"], r"^[0-9a-f]{64}$")

    def test_december_requests_are_reviewed_marks(self):
        # December 2026 batch (#535 #532 #533 #525 #521 #516 #515 #514 #513):
        # every accent is the colour its hashed reference really holds in the
        # recorded box, and so is each sampled second colour; Alaraby Plus's
        # off-white is the Brand Guide ink for the logo's white letters.
        from collections import Counter

        def sampled(ref, sample):
            with Image.open(ROOT / "tools/reference" / ref / sample["path"]) as image:
                pixels = [p for p in image.convert("RGB").crop(tuple(sample["box"])).getdata()
                          if not min(p) > 200 and max(p) > 60]
            return "#{:02X}{:02X}{:02X}".format(*Counter(pixels).most_common(1)[0][0])

        expected = {
            # drawable: (glyph, accent, reference, (second, parts, sampled?) or None, issue)
            "cinaura": ("cinaura_c", "#F83C03", "cinaura", None, 535),
            "xbplayer": ("xbplayer_pad", "#B3F318", "xbplayer", None, 532),
            "alaraby_plus": ("alarabyplus_canopy", "#0073FF", "alaraby-plus", ("#E6EDF3", [1, 2], False), 533),
            "rts_planeta": ("rtsplaneta_ring", "#ED2724", "rts-planeta", None, 525),
            "anis_fm": ("anisfm_mic", "#0285FD", "anis-fm", None, 521),
            "tinycam_pro": ("tinycam_cctv", "#CA2117", "tinycam-pro", None, 516),
            "cinema_hq": ("cinemahq_wm", "#3973A2", "cinema-hq", None, 515),
            "retro_weather": ("retroweather_cloud", "#FFD700", "retro-weather", ("#6897CA", [1, 2], True), 514),
            "backwhen_tv": ("backwhentv_set", "#FE0AFE", "backwhen-tv", ("#FEF301", [1], True), 513),
        }
        for drawable, (glyph, accent, ref, second, issue) in expected.items():
            with self.subTest(drawable=drawable):
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                self.assertEqual(icon.get("style"), CORE_MONOLINE)
                self.assertEqual(icon["color"], accent)
                self.assertEqual(icon["color_reviewed"], "2026-12-10")
                self.assertIn(f"tools/reference/{ref}/", icon["glyph_source"])
                self.assertIn(f"issue #{issue} (device-reported", icon["mapping_source"])
                self.assertIn("pack 2.7.1", icon["mapping_source"])
                self.assertNotIn("unverified", icon)
                samples = json.loads((ROOT / "tools/reference" / ref
                                      / "visual-references.json").read_text())["color_samples"]
                self.assertEqual(sampled(ref, samples[0]), accent)
                self.assertEqual(samples[0]["color"], accent)
                if second is None:
                    self.assertNotIn("secondary", icon)
                    continue
                color, parts, from_art = second
                self.assertEqual((icon["secondary"]["color"], icon["secondary"]["parts"]), (color, parts))
                self.assertFalse(secondary_errors(icon))
                if from_art:
                    self.assertEqual(sampled(ref, samples[1]), color)
                else:
                    self.assertEqual(color, LIGHT_INK)

        # Retro Weather: the scanned launcher is the only one its source declares.
        evidence = json.loads((ROOT / "tools/reference/retro-weather/visual-references.json").read_text())
        manifest = evidence["source_manifest"]
        self.assertEqual(f"{manifest['applicationId']}/{manifest['applicationId']}{manifest['launcher_activity']}",
                         BY_ID["retro_weather"]["components"][0])

        # No wordmark here sets letters outside the type band, and Alaraby
        # Plus, which could not (ALARABY came out 30 px), is a drawn mark.
        self.assertIsNone(getattr(GLYPHS["alarabyplus_canopy"], "wm", None))
        self.assertEqual(GLYPHS["cinemahq_wm"].wm, ("CHQ", None))

    def test_late_december_requests_are_reviewed_marks(self):
        # Folded into 2.7.3 (#546 #540 #543 #548 #537 #541 #549 #547 #544
        # #542). Raster samples are the most common opaque pixel in the
        # recorded box of the hashed reference, light colours included
        # (Vesper Home's cream would fall to the older sampler's white
        # filter); a vector sample is a quoted line of a hashed reference
        # file. NOS TV is black on white, so it takes the pack's off-white.
        from collections import Counter

        def sampled(ref, sample):
            path = ROOT / "tools/reference" / ref / sample["path"]
            if "match" in sample:
                self.assertIn(sample["match"], path.read_text())
                hexes = re.findall(r"[0-9A-Fa-f]{6}(?![0-9A-Fa-f])", sample["match"])
                return "#" + hexes[-1].upper()
            with Image.open(path) as image:
                pixels = [p[:3] for p in image.convert("RGBA").crop(tuple(sample["box"])).getdata()
                          if p[3] == 255]
            return "#{:02X}{:02X}{:02X}".format(*Counter(pixels).most_common(1)[0][0])

        expected = {
            # drawable: (glyph, accent, reference, issue, category)
            "nos_tv": ("nostv_burst", LIGHT_INK, "nos-tv", 546, "LIVE"),
            "reezn": ("reezn_r", "#EE1A24", "reezn", 540, "STREAM"),
            "grayjay": ("grayjay_bird", "#01C9E6", "grayjay", 543, "VIDEO"),
            "imd_tv": ("imdtv_chevron", "#8FB0FF", "imd-tv", 548, "LIVE"),
            "spelunkr": ("spelunkr_s", "#FFFF00", "spelunkr", 537, "LIVE"),
            "sportzfy": ("sportzfy_s", "#01CAFD", "sportzfy", 541, "SPORT"),
            "vespertv": ("vespertv_v", "#F0C75E", "vespertv", 549, "LIVE"),
            "vesper_home": ("vesperhome_star", "#F8EDDC", "vesper-home", 547, "LAUNCHER"),
            "sofadrop": ("sofadrop_sofa", "#F23E4B", "sofadrop", 544, "APP"),
            "birdytv": ("birdytv_bird", "#F72C39", "birdytv", 542, "VIDEO"),
        }
        for drawable, (glyph, accent, ref, issue, category) in expected.items():
            with self.subTest(drawable=drawable):
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                self.assertEqual(icon.get("style"), CORE_MONOLINE)
                self.assertEqual(icon["color"], accent)
                self.assertEqual(icon["category"], category)
                self.assertEqual(icon["color_reviewed"], "2026-12-22")
                self.assertIn(f"tools/reference/{ref}/", icon["glyph_source"])
                self.assertIn(f"tools/reference/{ref}/", icon["color_source"])
                self.assertIn(f"issue #{issue} (device-reported", icon["mapping_source"])
                self.assertIn("pack 2.7.1", icon["mapping_source"])
                self.assertIn(icon["components"][0], icon["mapping_source"])
                self.assertEqual(len(icon["components"]), 1)
                self.assertNotIn("unverified", icon)
                self.assertNotIn("secondary", icon)
                self.assertIsNone(getattr(GLYPHS[glyph], "wm", None))
                samples = json.loads((ROOT / "tools/reference" / ref
                                      / "visual-references.json").read_text())["color_samples"]
                for sample in samples:
                    self.assertEqual(sampled(ref, sample), sample["color"])
                if accent == LIGHT_INK:
                    # A black-on-white brand: the mark's sample is neutral.
                    r, g, b = (int(samples[0]["color"][i:i + 2], 16) for i in (1, 3, 5))
                    self.assertEqual(max(r, g, b) - min(r, g, b), 0)
                    self.assertIn("monochrome brand", icon["color_source"])
                else:
                    self.assertEqual(samples[0]["color"], accent)

        # The sunburst keeps NOS TV apart from the Dutch broadcaster NOS.
        self.assertNotEqual(BY_ID["nos_tv"]["glyph"], BY_ID["nos"]["glyph"])

    def test_late_november_requests_are_reviewed_marks(self):
        # 2.7.1 (27 November): every accent is the colour its hashed reference
        # really holds in the recorded box, and so is each second colour.
        from collections import Counter

        def sampled(ref, sample):
            with Image.open(ROOT / "tools/reference" / ref / sample["path"]) as image:
                pixels = [p for p in image.convert("RGB").crop(tuple(sample["box"])).getdata()
                          if not min(p) > 200 and max(p) > 60]
            return "#{:02X}{:02X}{:02X}".format(*Counter(pixels).most_common(1)[0][0])

        expected = {
            # drawable: (glyph, accent, reference, (second, parts) or None, monoline)
            "linkstreams": ("linkstreams_bands", "#DFFF62", "linkstreams", None, True),
            "ipvio_stream": ("ipvio_stream_wm", "#64FC17", "ipvio-stream", None, False),
            "haven": ("haven_h", "#FA5F04", "haven", ("#015DFA", [1]), True),
            "st_tv": ("sttv_play", "#FF0000", "st-tv", None, True),
            "filmbox_stream": ("filmbox_stream_wm", "#C64171", "filmbox-stream", None, False),
            "electric_eel": ("electriceel_play", "#005AFB", "electric-eel", ("#FFC70C", [1, 2]), True),
            "nuvio_reseq": ("nuvioreseq_loop", "#0169F2", "nuvio-reseq", ("#9429F3", [2]), True),
        }
        for drawable, (glyph, accent, ref, second, monoline) in expected.items():
            with self.subTest(drawable=drawable):
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                # Stroke-letter wordmarks with a solid cue carry no style, as VYPN's.
                self.assertEqual(icon.get("style"), CORE_MONOLINE if monoline else None)
                self.assertEqual(icon["color"], accent)
                self.assertEqual(icon["color_reviewed"], "2026-11-27")
                self.assertIn(f"tools/reference/{ref}/", icon["glyph_source"])
                self.assertNotIn("unverified", icon)
                evidence = json.loads((ROOT / "tools/reference" / ref
                                       / "visual-references.json").read_text())
                samples = evidence["color_samples"]
                self.assertEqual(sampled(ref, samples[0]), accent)
                self.assertEqual(samples[0]["color"], accent)
                if second is None:
                    self.assertNotIn("secondary", icon)
                else:
                    self.assertEqual((icon["secondary"]["color"], icon["secondary"]["parts"]), second)
                    self.assertFalse(secondary_errors(icon))
                    self.assertEqual(sampled(ref, samples[1]), second[0])

        # RealJF's art is a grey wordmark: the palette assigns its accent.
        realjf = BY_ID["realjf"]
        self.assertEqual(realjf["glyph"], "realjf_r")
        self.assertEqual(realjf["color_source"], "core-builds palette (no published brand colour found)")
        self.assertNotIn("color_samples",
                         json.loads((ROOT / "tools/reference/realjf/visual-references.json").read_text()))

        # Linkstreams and RealJF: the launcher was read off the APK itself.
        for drawable, ref in (("linkstreams", "linkstreams"), ("realjf", "realjf")):
            with self.subTest(receipt=ref):
                receipt = json.loads((ROOT / "tools/reference" / ref / "receipt.json").read_text())
                self.assertRegex(receipt["apk_sha256"], r"^[0-9a-f]{64}$")
                self.assertEqual([l["component"] for l in receipt["launchers"]],
                                 BY_ID[drawable]["components"])
                self.assertIn(f"tools/reference/{ref}/receipt.json", BY_ID[drawable]["mapping_source"])

        # ST TV is Sattrakt's app, not STV Player: two icons, two packages.
        self.assertNotEqual(BY_ID["st_tv"]["components"], BY_ID["stv_player"]["components"])

        # Nuvio ReSeq (#509) and Nuvio Legacy (#498): every launcher entry in
        # each fork's own manifest maps to one icon, none flagged; the receipt
        # holds exactly the catalog's sixteen and names both device reports.
        # Legacy shares Nuvio TV's icon; ReSeq has a logo of its own, and so
        # an icon of its own (2.7.1, by the owner's choice).
        receipt = json.loads((ROOT / "tools/reference/nuvio-forks/receipt.json").read_text())
        forks = {f["application_id"]: f for f in receipt["forks"]}
        self.assertEqual(set(forks), {"io.github.abbaskip.nuvioreseq", "space.nuvio.nativelegacy"})
        self.assertEqual(len(forks["io.github.abbaskip.nuvioreseq"]["launchers"]), 6)
        self.assertEqual(len(forks["space.nuvio.nativelegacy"]["launchers"]), 10)
        self.assertEqual({a: f["maps_to"] for a, f in forks.items()},
                         {"io.github.abbaskip.nuvioreseq": "nuvio_reseq",
                          "space.nuvio.nativelegacy": "nuvio"})
        self.assertFalse([c for c in BY_ID["nuvio"]["components"]
                          if c.startswith("io.github.abbaskip.nuvioreseq/")])
        for app_id, fork in forks.items():
            with self.subTest(fork=app_id):
                icon = BY_ID[fork["maps_to"]]
                self.assertIn("tools/reference/nuvio-forks/", icon["mapping_source"])
                mapped = [c for c in icon["components"] if c.startswith(app_id + "/")]
                self.assertEqual(sorted(l["component"] for l in fork["launchers"]), sorted(mapped))
                self.assertFalse(set(mapped) & set(icon.get("unverified", [])))
                self.assertEqual(len([l for l in fork["launchers"] if "device_reported" in l]), 1)
                self.assertRegex(fork["commit"], r"^[0-9a-f]{40}$")
                for f in fork["files"]:
                    self.assertRegex(f["sha256"], r"^[0-9a-f]{64}$")

    def test_late_october_requests_are_reviewed_monoline_marks(self):
        expected = {
            "plezy": ("plezy_play_waves", "#EB7450", None, "plezy"),
            "streamfc": ("streamfc_ball", "#3396D3", None, "streamfc"),
            "radio_france": ("radiofrance_ring", "#D000AB", ["#D000AB", "#FE0000"], "radio-france"),
        }
        from collections import Counter
        for drawable, (glyph, accent, gradient, ref) in expected.items():
            with self.subTest(drawable=drawable):
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                self.assertEqual(icon["style"], CORE_MONOLINE)
                self.assertEqual(icon["color"], accent)
                self.assertEqual(icon.get("gradient"), gradient)
                self.assertEqual(icon["color_reviewed"], "2026-10-29")
                self.assertNotIn("mark", icon)
                self.assertIn(f"tools/reference/{ref}/", icon["glyph_source"])
                evidence = json.loads((ROOT / "tools/reference" / ref
                                       / "visual-references.json").read_text())
                samples = evidence.get("color_samples") or [evidence["color_sample"]]
                for sample in samples:
                    with Image.open(ROOT / "tools/reference" / ref / sample["path"]) as image:
                        pixels = [p for p in image.convert("RGB").crop(tuple(sample["box"])).getdata()
                                  if not min(p) > 200 and max(p) > 60]
                    colour = "#{:02X}{:02X}{:02X}".format(*Counter(pixels).most_common(1)[0][0])
                    self.assertEqual(colour, sample["color"])
                # The accent (and both gradient stops) are the recorded samples.
                self.assertEqual([s["color"] for s in samples], gradient or [accent])

    def test_scanner_photo_requests_are_reviewed_monoline_marks(self):
        # 31 October: the accent is sampled from the app's own launcher icon as
        # the pack's scanner showed it in the reporter's photo.
        # Both are drawn through a top-to-bottom gradient. Aurora Player's two
        # stops are both pixel samples; Blackout's icon is flat two-colour, so
        # its sampled amber stem runs into the ring's white as Core light ink.
        expected = {
            "aurora_player": ("aurora_player_a", ["#C074F0", "#30AAF2"], 2, "aurora-player"),
            "blackout": ("blackout_power", ["#F9C05E", LIGHT_INK], 1, "blackout"),
        }
        from collections import Counter
        for drawable, (glyph, gradient, sampled, ref) in expected.items():
            with self.subTest(drawable=drawable):
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                self.assertEqual(icon["style"], CORE_MONOLINE)
                self.assertEqual(icon["gradient"], gradient)
                self.assertEqual(icon["color"], gradient[0])
                self.assertEqual(icon["color_reviewed"], "2026-10-31")
                self.assertNotIn("mark", icon)
                self.assertNotIn("secondary", icon)
                self.assertIn(f"tools/reference/{ref}/", icon["glyph_source"])
                evidence = json.loads((ROOT / "tools/reference" / ref
                                       / "visual-references.json").read_text())
                samples = evidence.get("color_samples") or [evidence["color_sample"]]
                for sample in samples:
                    with Image.open(ROOT / "tools/reference" / ref / sample["path"]) as image:
                        pixels = [p for p in image.convert("RGB").crop(tuple(sample["box"])).getdata()
                                  if not min(p) > 200 and max(p) > 60]
                    colour = "#{:02X}{:02X}{:02X}".format(*Counter(pixels).most_common(1)[0][0])
                    self.assertEqual(colour, sample["color"])
                self.assertEqual([s["color"] for s in samples], gradient[:sampled])

    def test_november_requests_are_reviewed_monoline_marks(self):
        # 6 November (2.6.0): three Missing-icons scanner requests. Each accent
        # is a pixel sample from the app's own art; Prism and TVcalendar carry
        # their white parts as Core light ink through a declared secondary.
        expected = {
            "prism": ("prism_spectrum", "#3DDC97", [0], "prism",
                      "com.prism.music/com.prism.music.TvActivity"),
            "tvcalendar": ("tvcalendar_page", "#FD7B54", [2, 3], "tvcalendar",
                           "clapps.be.tvcalendar/clapps.be.tvcalendar.ui.MainActivity"),
            "jellywatch": ("jellywatch_jelly", "#7751C9", None, "jellywatch",
                           "com.jellywatch.tv/com.jellywatch.tv.MainActivity"),
        }
        from collections import Counter
        for drawable, (glyph, accent, parts, ref, component) in expected.items():
            with self.subTest(drawable=drawable):
                icon = BY_ID[drawable]
                self.assertEqual(icon["glyph"], glyph)
                self.assertEqual(icon["style"], CORE_MONOLINE)
                self.assertEqual(icon["color"], accent)
                self.assertEqual(icon["components"], [component])
                self.assertNotIn("unverified", icon)
                self.assertEqual(icon["color_reviewed"], "2026-11-06")
                self.assertNotIn("mark", icon)
                self.assertNotIn("gradient", icon)
                if parts is None:
                    self.assertNotIn("secondary", icon)
                else:
                    self.assertEqual(icon["secondary"]["color"], LIGHT_INK)
                    self.assertEqual(icon["secondary"]["parts"], parts)
                    self.assertFalse(secondary_errors(icon))
                self.assertIn(f"tools/reference/{ref}/", icon["glyph_source"])
                sample = json.loads((ROOT / "tools/reference" / ref
                                     / "visual-references.json").read_text())["color_sample"]
                with Image.open(ROOT / "tools/reference" / ref / sample["path"]) as image:
                    pixels = [p for p in image.convert("RGB").crop(tuple(sample["box"])).getdata()
                              if not min(p) > 200 and max(p) > 60]
                colour = "#{:02X}{:02X}{:02X}".format(*Counter(pixels).most_common(1)[0][0])
                self.assertEqual(colour, sample["color"])
                self.assertEqual(sample["color"], accent)

    def test_shizuku_plus_takes_shizukus_mark(self):
        # #425: Shizuku+ keeps upstream Shizuku's launcher art with a plus
        # badge, so its TV component joins Shizuku rather than a new icon.
        icon = BY_ID["shizuku"]
        self.assertIn("af.shizuku.plus.api/af.shizuku.manager.TvActivity", icon["components"])
        self.assertIn("issue #425", icon["mapping_source"])
        self.assertNotIn("unverified", icon)

    def test_requested_accents_reproduce_the_recorded_pixel_samples(self):
        from collections import Counter
        from statistics import median

        root = ROOT / "tools/reference/sportfm-tv"
        sample = json.loads((root / "visual-references.json").read_text())["color_sample"]
        with Image.open(root / sample["path"]) as image:
            pixels = image.convert("RGB").crop(tuple(sample["box"])).getdata()
            rgb = Counter(p for p in pixels if p[0] > 180 and p[1] < 64 and p[2] < 96).most_common(1)[0][0]
        colour = "#{:02X}{:02X}{:02X}".format(*rgb)
        self.assertEqual(colour, sample["color"])
        self.assertEqual(BY_ID["sport_fm_tv"]["color"], colour)

        root = ROOT / "tools/reference/tvlok"
        for sample in json.loads((root / "visual-references.json").read_text())["color_samples"]:
            with self.subTest(part=sample["part"]):
                with Image.open(root / sample["path"]) as image:
                    pixels = image.convert("RGB").crop(tuple(sample["box"])).getdata()
                    rgb = tuple(round(median(values)) for values in zip(*pixels))
                colour = "#{:02X}{:02X}{:02X}".format(*rgb)
                self.assertEqual(colour, sample["color"])
                actual = (BY_ID["tvlok"]["color"] if sample["part"] == "front"
                          else BY_ID["tvlok"]["secondary"]["color"])
                self.assertEqual(actual, colour)

    def test_same_brand_must_not_drift_in_colour_or_glyph(self):
        for field, wrong in (("color", "#FF0000"), ("glyph", "tile_N")):
            rows = copy.deepcopy([BY_ID["ninenow"], BY_ID["ninenow_2"]])
            rows[1][field] = wrong
            self.assertTrue(any("inconsistent glyph/colour" in e for e in validate(rows)))

    def test_known_variants_are_in_the_same_identity_group(self):
        groups = [
            ("iplayer", "bbc_iplayer", "bbciplayer"),
            ("ninenow", "ninenow_2"),
            ("sevenplus", "seven_plus"),
            ("adguard", "adguard_2"),
            ("discovery", "discoveryplus"),
            ("syncler", "syncler_2", "syncler_beta"),
            ("weyd", "weyd_2"),
            ("smarttube", "smarttubenext"),
            ("ott", "cbs", "tve"),
            ("tvquickactions", "tv_quick_actions"),
            ("intigral", "jawwy_tv"),
            ("ertflix", "ertflix_2"),
            ("bet_plus", "shows"),
            ("rezka", "falcofemoralis"),
        ]
        for group in groups:
            with self.subTest(group=group):
                rows = [BY_ID[d] for d in group]
                self.assertEqual(len({r["brand"] for r in rows}), 1)
                self.assertEqual(len({(r["glyph"], r["color"]) for r in rows}), 1)

    def test_unrelated_homonyms_keep_distinct_marks(self):
        """Same display name, different products → different (glyph, colour).
        Same-product package variants belong in a brand group instead."""
        from collections import defaultdict
        by_name = defaultdict(list)
        for icon in ICONS:
            by_name[icon["name"].casefold()].append(icon)
        for name, rows in by_name.items():
            brands = {r.get("brand") for r in rows}
            if len(brands) == 1 and None not in brands:
                continue
            marks = {(r["glyph"], r["color"]) for r in rows}
            self.assertEqual(len(marks), len(rows), name)

    def test_dig_is_not_labelled_daijishou(self):
        self.assertEqual(BY_ID["digdroid"]["name"], "DIG")
        self.assertEqual(BY_ID["magneticchen"]["name"], "Daijishou")
        self.assertNotEqual(BY_ID["digdroid"]["glyph"], BY_ID["magneticchen"]["glyph"])

    def test_wholphin_is_not_damontes_letter_tile(self):
        self.assertEqual(BY_ID["damontecres_2"]["name"], "Wholphin")
        self.assertEqual(BY_ID["damontecres_2"]["glyph"], "wholphin_arc")
        self.assertNotEqual(BY_ID["damontecres"]["glyph"], "wholphin_arc")
        self.assertEqual(BY_ID["damontecres_2"].get("style"), CORE_MONOLINE)

    def test_yettel_selfcare_is_not_yettel_tv(self):
        self.assertEqual(BY_ID["selfcare"]["name"], "Yettel Selfcare")
        self.assertEqual(BY_ID["yettel_tv"]["name"], "Yettel TV")

    def test_tanasi_streamflix_is_not_the_reborn_f(self):
        self.assertEqual(BY_ID["streamflix"]["glyph"], "flix_f")
        self.assertEqual(BY_ID["streamflix_2"]["glyph"], "stream_window")
        self.assertNotEqual(BY_ID["streamflix"]["color"], BY_ID["streamflix_2"]["color"])

    def test_redraw_tranche_uses_source_cues_without_mapping_changes(self):
        expected = {
            "airscreen": ("airscreen_as", "com.ionitech.airscreen/com.ionitech.airscreen.ui.activity.welcome.StreamAssistantIndexActivity"),
            "aerialviews": ("aerial_views_sun_dunes", "com.neilturner.aerialviews/com.neilturner.aerialviews.ui.MainActivity"),
            "anydeskandroid": ("anydesk_chevrons", "com.anydesk.anydeskandroid/com.anydesk.anydeskandroid.gui.activity.HubActivity"),
            "dw": ("dw_circles", "dw.com.androidtv.live/com.dw.app.dwforsmarttv.MainActivity"),
        }
        for drawable, (glyph, component) in expected.items():
            with self.subTest(drawable=drawable):
                self.assertEqual(BY_ID[drawable]["glyph"], glyph)
                self.assertIn(component, BY_ID[drawable]["components"])
                self.assertIn(glyph, GLYPHS)

    def test_reference_accents_are_not_random_palette_colours(self):
        expected = {"spotify": "#1ED760", "crunchyroid": "#FF5E00",
                    "netflix": "#E50914", "kodi": "#17B2E7",
                    "deezer": "#A238FF", "stremio": "#685CEE",
                    "iplayer": "#FF4C98", "bbc_iplayer": "#FF4C98",
                    "bbciplayer": "#FF4C98"}
        for name, colour in expected.items():
            self.assertEqual(BY_ID[name]["color"], colour, name)

    def test_every_classic_accent_is_legible_and_idempotent(self):
        for icon in ICONS:
            with self.subTest(icon=icon["name"]):
                colour = display_accent(icon["color"])
                self.assertGreaterEqual(contrast(colour, CARD), MIN_CONTRAST)
                self.assertEqual(display_accent(colour.lower()), colour)

    def test_source_accents_remain_unchanged_for_sibling_packs(self):
        before = copy.deepcopy(ICONS)
        self.assertEqual(display_accent("#000000"), LIGHT_INK)
        self.assertEqual(BY_ID["mubi"]["color"], "#000000")
        for icon in ICONS:
            display_accent(icon["color"])
        self.assertEqual(ICONS, before)

    def test_square_banner_and_mark_only_share_colour_policy(self):
        for icon in (BY_ID["mubi"], BY_ID["spotify"], BY_ID["nobuffr"]):
            mono = icon.get("color_note") == "monochrome"
            colour = display_accent(icon["color"], monochrome=mono)
            for svg in (render_svg(icon["glyph"], icon["color"], monochrome=mono),
                        render(icon["name"], icon["glyph"], icon["color"], monochrome=mono),
                        render_glyph_only(icon["glyph"], icon["color"], monochrome=mono)):
                self.assertIn(f'stroke="{colour}"', svg)

    def test_banner_glyph_override_carries_a_real_banner_mark(self):
        """banner_glyph (TizenTube) splits the square from the 16:9 card:
        the committed banner must be that mark, and the square keeps the
        icon glyph."""
        from build_banners import recentre
        for icon in ICONS:
            bg = icon.get("banner_glyph")
            if not bg:
                continue
            with self.subTest(icon=icon["name"]):
                self.assertIn(bg, GLYPHS, icon["name"])
                self.assertNotEqual(bg, icon["glyph"], icon["name"])
                expected = recentre(render(icon.get("banner_name", icon["name"]), bg, icon["color"],
                                            icon.get("category", ""),
                                            gradient=icon.get("gradient"),
                                            mark=icon.get("mark"),
                                            style=icon.get("mark_style")))
                self.assertEqual(
                    (ROOT / "assets/banners" / f"{icon['drawable']}.svg").read_text(),
                    expected, icon["name"])
                self.assertEqual(
                    (ROOT / "assets/svg" / f"{icon['drawable']}.svg").read_text(),
                    render_svg(icon["glyph"], icon["color"],
                               gradient=icon.get("gradient"),
                               mark=icon.get("mark"),
                               style=icon.get("mark_style")), icon["name"])

    def test_adaptive_marks_fit_their_shell_and_counter_floor(self):
        """The adaptive font keeps its promise: marks only ever set on
        category monograms, inside that shell's own type budget, at or above
        the cap floor where a counter survives a 48dp tile. A styled
        mark is measured as it actually renders (lower, not its cap-token)."""
        from glyphs import family_glyph_for, stroke_lockup_cap as lockup_cap
        from typeface import MIN_LOCKUP_CAP
        marked = 0
        for icon in ICONS:
            mark = icon.get("mark")
            if not mark:
                continue
            marked += 1
            with self.subTest(icon=icon["name"]):
                budget = family_glyph_for(icon["glyph"])
                self.assertIsNotNone(budget,
                                     f"mark '{mark}' sits on {icon['glyph']}")
                _, cap_h, _, max_w = budget
                shown = mark.lower() if icon.get("mark_style") == "lower" else mark
                self.assertGreaterEqual(lockup_cap(shown, cap_h, max_w),
                                        MIN_LOCKUP_CAP)
        self.assertGreater(
            marked, 0,
            "no adaptive wordmark monograms — the fallback voice reverted "
            "to one letter for every app")

    def test_mark_styles_are_shipped_researched_and_styled_as_rendered(self):
        """A mark_style is tranche work: it must name a shipped treatment,
        carry its research note, and only ever sit on a styled mark."""
        from build_icons import MARK_STYLES
        styled = 0
        for icon in ICONS:
            style = icon.get("mark_style")
            if style is None:
                continue
            styled += 1
            with self.subTest(icon=icon["name"]):
                self.assertIn(style, MARK_STYLES, icon["name"])
                self.assertTrue(icon.get("mark"), f"{icon['name']}: style without mark")
                self.assertTrue(icon.get("mark_style_source"),
                                f"{icon['name']}: '{style}' cue has no source note")
        # 1.9.7 graduated every `lower`-styled tile into a drawn wordmark
        # mark (tools/glyphs.py _WM / _WM2, glyph `<drawable>_wm`), which
        # carries the logotype's case in the pack's own stroke letters. The
        # guard is that the researched logotype cue still ships somewhere:
        # on a styled tile, or on its graduated mark.
        graduated = sum(1 for icon in ICONS if icon["glyph"].endswith("_wm"))
        self.assertGreater(
            styled + graduated, 0,
            "mark_style vocabulary is loaded but no icon ships a researched "
            "treatment — the tranche regressed")

    def test_tizentube_runs_the_measured_field_gradient(self):
        """The owner wants the real logo's ramp: field cyan to pale blue,
        painted at render time (the Nuvio pattern)."""
        square = (ROOT / "assets/svg" / "tizentube.svg").read_text()
        for stop in ("#47DDFF", "#C5E9FF"):
            self.assertIn(stop, square)
        self.assertIn("linearGradient", square)
        self.assertIn('stroke="url(#cbGrad)"', square)
        banner = (ROOT / "assets/banners" / "tizentube.svg").read_text()
        self.assertIn('fill="url(#cbGrad)"', banner)  # the banner dot rides the ramp

    def test_committed_square_vectors_match_the_generator(self):
        for icon in ICONS:
            path = ROOT / "assets/svg" / f"{icon['drawable']}.svg"
            mono = icon.get("color_note") == "monochrome"
            self.assertEqual(path.read_text(),
                             render_svg(icon["glyph"], icon["color"],
                                        monochrome=mono,
                                        gradient=icon.get("gradient"),
                                        mark=icon.get("mark"),
                                        style=icon.get("mark_style"),
                                        secondary=icon.get("secondary")),
                             icon["name"])

    def test_nuvio_square_runs_the_brand_gradient(self):
        """The owner asked for the real gradient, not a flat stand-in."""
        body = (ROOT / "assets/svg" / "nuvio.svg").read_text()
        self.assertIn("linearGradient", body)
        self.assertIn("#2FCCE6", body)
        self.assertIn("#A238F0", body)
        self.assertIn('stroke="url(#cbGrad)"', body)

    def test_nuvio_inner_play_is_centered_on_the_mark(self):
        body = (ROOT / "assets/svg" / "nuvio.svg").read_text()
        self.assertIn('M 212 208 L 304 256 L 212 304 Z', body)
        self.assertNotIn('M 232 208 L 324 256 L 232 304 Z', body)

    def test_no_icon_uses_a_wordmark_glyph(self):
        """Icons carry glyphs; wordmarks are banner business only."""
        for icon in ICONS:
            with self.subTest(icon=icon["name"]):
                self.assertNotIn("wordmark", icon["glyph"])

    def test_no_night_coloured_fake_holes_in_generated_squares(self):
        for icon in ICONS:
            mono = icon.get("color_note") == "monochrome"
            body = render_svg(icon["glyph"], icon["color"], monochrome=mono).lower()
            self.assertNotIn('fill="#0d1117"', body, icon["name"])

    def test_youtube_play_counter_is_really_transparent(self):
        image = Image.open(art_path(NODPI, "youtube", ALIASES)).convert("RGBA")
        self.assertEqual(image.getpixel((256, 256))[3], 0)
        # The ring wears the catalog's YouTube red (#FF0033 since 2.1.2).
        red = next(i["color"] for i in ICONS if i["drawable"] == "youtube")
        self.assertEqual(image.getpixel((64, 256))[:3],
                         tuple(int(red[k:k + 2], 16) for k in (1, 3, 5)))
        self.assertEqual(image.getpixel((0, 0))[3], 0)
        self.assertEqual(image.getpixel((100, 256))[3], 0)  # no solid button fill
        for background in ("#334155", "#7C3AED"):
            card = Image.new("RGBA", image.size, background)
            composited = Image.alpha_composite(card, image)
            self.assertEqual(composited.getpixel((256, 256)), card.getpixel((256, 256)))

    def test_no_glyph_puts_ink_outside_the_safe_area(self):
        """SAFE=432 was a constant nothing enforced.

        The glyphs place coordinates, not ink, so a path drawn to the safe
        edge still hangs its stroke half-width past it. Seven did: retroarch
        reached x=509 on a 512 grid, 3px of margin where SAFE promises 40.
        Harmless while the pack ships unmasked, and clipped the moment a
        launcher applies an iconmask. Measured on the rendered alpha, which
        is the only thing that knows where the stroke actually lands.
        """
        from glyphs import GRID, SAFE

        pad = (GRID - SAFE) / 2
        for name in sorted(GLYPHS):
            png = svg2png(bytestring=render_svg(name, "#00d4ff").encode(),
                          output_width=GRID, output_height=GRID)
            bbox = Image.open(io.BytesIO(png)).convert("RGBA").getchannel("A").getbbox()
            self.assertIsNotNone(bbox, f"{name}: renders no ink")
            x0, y0, x1, y1 = bbox
            margin = min(x0, y0, GRID - x1, GRID - y1)
            with self.subTest(glyph=name):
                self.assertGreaterEqual(
                    margin, pad,
                    f"{name}: ink {x1 - x0}x{y1 - y0} at {bbox} leaves "
                    f"{margin}px of margin, SAFE={SAFE} requires {pad:.0f}")

    def test_equalizer_centres_do_not_depend_on_card_background(self):
        png = svg2png(bytestring=render_svg("equalizer", "#FF6D00").encode(), output_width=512, output_height=512)
        alpha = Image.open(io.BytesIO(png)).convert("RGBA").getchannel("A")
        for x, y in ((130, 188), (256, 310), (382, 232)):
            self.assertEqual(alpha.getpixel((x, y)), 0)

    def test_mubi_has_seven_separate_dots_in_two_three_two_rows(self):
        im = Image.open(art_path(NODPI, "mubi", ALIASES)).convert("RGBA")
        ink = {(x, y) for y in range(im.height) for x in range(im.width)
               if im.getpixel((x, y))[3] > 128}
        components = []
        while ink:
            start = ink.pop()
            todo, points = [start], [start]
            while todo:
                x, y = todo.pop()
                for q in ((x-1, y), (x+1, y), (x, y-1), (x, y+1)):
                    if q in ink:
                        ink.remove(q)
                        todo.append(q)
                        points.append(q)
            components.append(round(sum(y for _, y in points) / len(points)))
        self.assertEqual(len(components), 7)
        rows = []
        for y in sorted(components):
            # Subpixel curve bounds can put two nominally aligned centres one
            # raster pixel apart; they are still the same visual row.
            if rows and y - rows[-1][0] <= 2:
                rows[-1][1] += 1
            else:
                rows.append([y, 1])
        self.assertEqual([count for _, count in rows], [2, 3, 2])


class CoreStyleTests(unittest.TestCase):
    def revised(self):
        return [i for i in ICONS if i.get("style") == CORE_MONOLINE]

    def test_every_reviewed_brand_is_opted_into_core_style(self):
        for icon in ICONS:
            if icon["glyph"] in CATALOG["artwork"] or icon["glyph"] == "iplayer_play":
                self.assertEqual(icon.get("style"), CORE_MONOLINE, icon["name"])

    def test_all_revised_glyphs_obey_the_same_rounded_line_contract(self):
        for icon in self.revised():
            with self.subTest(icon=icon["name"]):
                accent = display_accent(icon["color"])
                body = monoline(GLYPHS[icon["glyph"]](accent))
                self.assertEqual(core_monoline_errors(
                    body, accent, gradient=bool(icon.get("gradient")),
                    ink=icon.get("ink")), [])

    def test_subordinate_stroke_weights_survive_normalisation(self):
        body = '<path stroke-width="40"/><path stroke-width="26"/><path stroke-width="20"/>'
        root = ET.fromstring(f"<g>{monoline(body)}</g>")
        self.assertEqual([float(p.get("stroke-width")) for p in root], [32.0, 26.2, 21.8])

    def test_style_gate_rejects_fills_white_wordmarks_square_caps_and_rescaling(self):
        accent = "#56C8F0"
        valid = monoline(GLYPHS["nobuffr_mark"](accent))
        wrong = (
            valid.replace('fill="none"', f'fill="{accent}"', 1),
            valid.replace(f'stroke="{accent}"', 'stroke="#FFFFFF"', 1),
            valid.replace('stroke-width="32.0"', 'stroke-width="80"', 1),
            valid.replace('stroke-linecap="round"', 'stroke-linecap="square"', 1),
            f'<g transform="scale(2)">{valid}</g>',
            valid.replace('<path ', '<path style="fill:white" ', 1),
            '<image href="vendor-wordmark.png"/>',
        )
        for body in wrong:
            self.assertTrue(core_monoline_errors(body, accent), body[:160])

    def test_catalog_rejects_a_private_wordmark_only_banner(self):
        icon = copy.deepcopy(BY_ID["nobuffr"])
        icon["banner_style"] = "glyph"
        self.assertTrue(any("standard glyph/category/name" in e for e in validate([icon])))

    def test_catalog_rejects_direct_rendering_of_reference_art(self):
        refs = copy.deepcopy(CATALOG["artwork"])
        refs["nobuffr_mark"]["usage"] = "render"
        self.assertTrue(any("reference-only" in e for e in validate(ICONS, refs)))

    def test_shipped_revised_vectors_have_not_bypassed_core_style(self):
        for icon in self.revised():
            svg = ET.parse(ROOT / "assets/svg" / f"{icon['drawable']}.svg").getroot()
            body = "".join(ET.tostring(node, encoding="unicode") for node in svg)
            self.assertEqual(core_monoline_errors(
                body, display_accent(icon["color"]),
                gradient=bool(icon.get("gradient")), ink=icon.get("ink"),
                secondary=declared_paints(icon)), [], icon["name"])

    def test_standard_banner_recipe_is_used_for_every_revised_app(self):
        from build_banners import recentre
        for icon in self.revised():
            actual = (ROOT / "assets/banners" / f"{icon['drawable']}.svg").read_text()
            expected = recentre(render(icon.get("banner_name", icon["name"]), icon["glyph"], icon["color"],
                                       icon.get("category", ""),
                                       gradient=icon.get("gradient"),
                                       secondary=icon.get("secondary")))
            self.assertEqual(actual, expected, icon["name"])
            # No left-edge rail since 2.0.1.
            self.assertNotIn('id="cbRail"', actual)
            # the name in the shared stroke letters and light ink, not vendor type
            self.assertIn('stroke="#E6EDF3"', actual)

    def test_banner_category_kicker_wears_the_icon_colour(self):
        """VOD / STREAM / LIVE follow the icon, never one global cyan.

        Colour-sampling launchers read the banner as a whole; a fixed cyan
        kicker made a red YouTube card report cyan. The kicker takes the
        normalised primary accent (a duotone's second colour stays in the
        mark), and the app name stays light ink.
        """
        import re
        from build_banners import KICK_WEIGHT
        kick = re.compile(r'stroke="(#[0-9A-Fa-f]{6})" stroke-width="%.1f"' % KICK_WEIGHT)
        banner = render("Monet", "droplet", "#B388FF", "LAUNCHER")
        self.assertEqual(kick.findall(banner), ["#B388FF"])
        self.assertNotIn('fill="#00d4ff"', banner.lower().replace("#00D4FF", "#00d4ff"))
        for icon in ICONS:
            if not icon.get("category") or icon.get("banner_style") == "glyph":
                continue
            mono = icon.get("color_note") == "monochrome"
            accent = display_accent(icon["color"], monochrome=mono)
            text = (ROOT / "assets/banners" / f"{icon['drawable']}.svg").read_text()
            with self.subTest(icon=icon["name"]):
                # the category line is drawn first, at the kicker weight (a
                # small name can land on the same weight after it)
                self.assertEqual(kick.findall(text)[:1], [accent])
                self.assertNotIn('fill="#00d4ff"', text)

    def test_wordmark_banners_say_the_name_once(self):
        """`banner_style: wordmark` is for a mark that already is the name:
        the category line and the mark, never the name beside it."""
        from build_banners import recentre, render_wordmark
        marked = [i for i in ICONS if i.get("banner_style") == "wordmark"]
        self.assertTrue(marked)
        for icon in marked:
            with self.subTest(icon=icon["name"]):
                self.assertNotIn("banner_name", icon)
                self.assertNotIn("banner_glyph", icon)
                self.assertEqual(
                    (ROOT / "assets/banners" / f"{icon['drawable']}.svg").read_text(encoding="utf-8"),
                    recentre(render_wordmark(
                        icon["name"], icon["glyph"], icon["color"], icon.get("category"),
                        monochrome=icon.get("color_note") == "monochrome",
                        gradient=icon.get("gradient"), secondary=icon.get("secondary"))))

    def test_banner_scale_includes_the_follow_up_five_percent(self):
        """Cumulative +15% scale over v2.1.1; category and gap stay fixed."""
        import build_banners
        self.assertEqual(build_banners.GLYPH_H, 416)
        self.assertEqual(build_banners.MAX_TYPE, 143)
        self.assertEqual(build_banners.MIN_TYPE, 71)
        self.assertAlmostEqual(build_banners.INK_W / build_banners.W, 0.882)
        self.assertLess(build_banners.INK_W / build_banners.W, 0.90)
        self.assertAlmostEqual(build_banners.GLYPH_H / 360, 1.156, places=2)
        self.assertAlmostEqual(build_banners.MAX_TYPE / 124, 1.153, places=2)
        self.assertEqual(build_banners.KICKER, 46)
        self.assertEqual(build_banners.GAP, 80)

    def test_heat_family_keeps_the_exact_v200_heatlive_anchor(self):
        """The v2.0.0 HeatLive vector is the unchanged source for the family."""
        import hashlib
        from glyphs import _HEAT_DROP, _heat_flame_d, _solid, _s

        source = (ROOT / "assets/svg/heatlive.svg").read_bytes()
        self.assertEqual(
            hashlib.sha256(source).hexdigest(),
            "4d7c1323e06af9dcd6d5688cb392586d0906dec84a52d2e35b1a7cfbd8b77e87",
        )
        color = "#EB1E54"
        expected = (f'<path d="{_HEAT_DROP}" {_s(color, 34)}/>'
                    f'{_solid(_heat_flame_d(), color, 10)}')
        self.assertEqual(GLYPHS["heatlive_drop"](color), expected)
        family = {
            "heatlive": "heatlive_drop",
            "heatvod": "heatvod_drop",
            "heatvod_ultra": "heatvod_ultra_drop",
            "live_ultra": "live_ultra_drop",
            "live_ultra_plus": "live_ultra_plus_drop",
            "heatlive_backup": "heatlive_backup_drop",
        }
        for drawable, glyph in family.items():
            with self.subTest(drawable=drawable):
                self.assertEqual(BY_ID[drawable]["glyph"], glyph)
                self.assertIn(glyph, GLYPHS)

    def test_revised_rasters_are_open_ink_and_clear_the_shared_safe_area(self):
        for icon in self.revised():
            with self.subTest(icon=icon["name"]):
                alpha = Image.open(art_path(NODPI, icon["drawable"], ALIASES)).convert("RGBA").getchannel("A")
                binary = alpha.point(lambda p: 255 if p >= 128 else 0)
                left, top, right, bottom = binary.getbbox()
                # Presence adds a ring outside the vector SAFE pad. Vectors
                # still have to clear 40px; committed rasters may bleed to 24.
                self.assertGreaterEqual(min(left, top), 24)
                self.assertLessEqual(max(right, bottom), 488)
                self.assertGreaterEqual(max(right-left, bottom-top), 320)
                coverage = binary.histogram()[255] / (512 * 512)
                self.assertLess(coverage, 0.40)  # ring + bloom, still not a slab
                self.assertGreater(coverage, 0.025)


class SourceTests(unittest.TestCase):
    def test_every_source_has_provenance_and_is_used(self):
        used = {i["glyph"] for i in ICONS}
        for name, spec in CATALOG["artwork"].items():
            self.assertIn(name, used)
            self.assertIn(name, GLYPHS)
            self.assertTrue(spec["source"].startswith("https://"))
            self.assertTrue(spec["license"])
            self.assertTrue(spec["treatment"])
            self.assertEqual(spec["usage"], "reference-only")
            self.assertEqual(GLYPHS[name].__module__, "glyphs")
            self.assertRegex(spec["reviewed"], r"^\d{4}-\d{2}-\d{2}$")
            self.assertTrue(brandmarks.load_source(spec))  # includes source hash check

    def test_reference_geometry_is_auditable_but_not_registered_as_live_art(self):
        for name, spec in CATALOG["artwork"].items():
            with self.subTest(glyph=name):
                pen = BoundsPen(None)
                for d, _, _ in brandmarks.load_source(spec):
                    parse_path(d, pen)
                l, t, r, b = pen.bounds
                self.assertAlmostEqual((l+r)/2, 256, places=3)
                self.assertAlmostEqual((t+b)/2, 256, places=3)
                self.assertAlmostEqual(max(r-l, b-t), 432, places=3)
                body = GLYPHS[name]("#FFFFFF")
                self.assertNotIn("transform=", body)
                self.assertNotIn("<text", body)
                self.assertNotIn("<image", body)

    def source_fixture(self, raw: bytes):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        directory = root / "tools/brandmarks"
        directory.mkdir(parents=True)
        (directory / "test.svg").write_bytes(raw)
        spec = {"file": "tools/brandmarks/test.svg", "sha256": hashlib.sha256(raw).hexdigest()}
        return root, directory, spec

    def test_checksum_changes_are_rejected(self):
        root, directory, spec = self.source_fixture(b'<svg><path d="M0 0H24V24H0Z"/></svg>')
        spec["sha256"] = "0" * 64
        with patch.object(brandmarks, "ROOT", root), patch.object(brandmarks, "SOURCE_DIR", directory):
            with self.assertRaisesRegex(ValueError, "checksum"):
                brandmarks.load_source(spec)

    def test_external_content_and_executable_svg_are_rejected(self):
        for content in ('<image href="https://example.org/icon.png"/>', '<script>alert(1)</script>',
                        '<path d="M0 0H24V24Z" fill="url(https://example.org/paint)"/>',
                        '<path d="M0 0H24V24Z" transform="scale(4)"/>'):
            root, directory, spec = self.source_fixture(f'<svg>{content}</svg>'.encode())
            with patch.object(brandmarks, "ROOT", root), patch.object(brandmarks, "SOURCE_DIR", directory):
                with self.assertRaises(ValueError):
                    brandmarks.load_source(spec)

    def test_source_paths_cannot_escape_source_directory(self):
        spec = {"file": "tools/../catalog.json", "sha256": "0" * 64}
        with self.assertRaisesRegex(ValueError, "outside"):
            brandmarks.load_source(spec)

    def test_nobuffr_receipt_and_resources_are_intact(self):
        directory = ROOT / "tools/reference/nobuffr"
        receipt = json.loads((directory / "receipt.json").read_text())
        self.assertEqual(receipt["source_url"], "https://downloads.nobuffr.com/android/nobuffr.apk")
        self.assertEqual(receipt["package"], "com.nobuffr.app")
        self.assertEqual(receipt["apk_sha256"], "ec835a672087b5cb56700ddc3ed4e050519f5829d10e86800d5506d79afda5bf")
        self.assertEqual(receipt["version_code"], 210246)
        self.assertEqual(BY_ID["nobuffr"]["components"], [r["component"] for r in receipt["launchers"]])
        self.assertEqual(set(receipt["launchers"][0]["categories"]),
                         {"android.intent.category.LAUNCHER", "android.intent.category.LEANBACK_LAUNCHER"})
        for item in receipt["resources"]:
            self.assertEqual(hashlib.sha256((directory / item["path"]).read_bytes()).hexdigest(), item["export_sha256"])
        self.assertEqual(list(directory.rglob("*.apk")), [])

    def test_nobuffr_uses_the_observed_cue_in_one_colour_linework(self):
        icon = BY_ID["nobuffr"]
        self.assertEqual(icon["style"], CORE_MONOLINE)
        self.assertNotEqual(icon.get("banner_style"), "glyph")
        accent = display_accent(icon["color"])
        body = monoline(GLYPHS[icon["glyph"]](accent))
        self.assertEqual(core_monoline_errors(body, accent), [])
        self.assertNotIn("#FFFFFF", body.upper())
        root = ET.fromstring(f"<g>{body}</g>")
        # 'no' is set in the pack's stroke letters (one path), then the three
        # ticks and the long underline: the interrupted buffer line.
        self.assertEqual(len(root.findall("ellipse")), 0)
        self.assertEqual(len(root.findall("path")), 3)
        self.assertNotEqual(body, monoline(GLYPHS["tile_N"](accent)))
        self.assertFalse(hasattr(brandmarks, "catalog_glyphs"))  # no vendor override route

    def test_nobuffr_maps_in_the_pack(self):
        expected = "ComponentInfo{com.nobuffr.app/tv.tivitime.compose.app.AppActivity}"
        # The icon pack maps it to its banner (the default since 1.9.5) and
        # Core Builds Glyphs to its square glyph; the art for both is the
        # icon pack's, which the Glyphs build copies.
        for pack, drawable in ((ROOT / "app", "nobuffr_banner"),
                               (ROOT / "glyphs", "nobuffr")):
            xml = pack / "src/main/res/xml/appfilter.xml"
            resources = ET.parse(xml).getroot()
            matches = [r for r in resources.findall("item") if r.get("component") == expected]
            self.assertEqual(len(matches), 1, str(xml))
            self.assertEqual(matches[0].get("drawable"), drawable)
            self.assertNotIn("com.nobuffr.app/.MainActivity", xml.read_text())
        nodpi = ROOT / "app/src/main/res/drawable-nodpi"
        mod_aliases = read_aliases(ROOT / "app/src/main/res/values")
        for suffix in ("", "_banner"):
            self.assertTrue(art_path(nodpi, f"nobuffr{suffix}", mod_aliases).is_file())

    def test_download_link_is_in_generated_catalog_documentation(self):
        self.assertIn("[NoBuffr](https://downloads.nobuffr.com/android/nobuffr.apk)",
                      (ROOT / "docs/IconPackList.md").read_text())


class DiversityTests(unittest.TestCase):
    """Recognisability can only move one way.

    docs/research/iconpack-design-upgrade-2026-09.md measures the pack at 66%
    generic letter tiles — the one axis where Projectivy Icon Pack still wins.
    A catalog addition lands on a letter tile by default, so without a gate
    the share ratchets up with every release.

    Tranche 2 (2026-09) widened the definition of "generic" from bare tile_*
    to any glyph that carries no brand device — a tile_*, or a category
    shell carrying a bare letter/digit (broadcast_M, sport_9, app_F, ...).
    Outfit monograms are the exception: since v1.8.18 a wordmark brand's
    letter is a reviewed, test-enforced construction (tools/typeface), not a
    fallback, so monogram_* stays on the bespoke side of this line. The gate
    re-based to 538/933 (57.7%) with ten_mark retiring the last tile_*; the
    numbers below may only move in the pack's favour. The researched-emblem
    set prevents a named brand from silently regressing to a generic glyph.
    """

    # Brands with a verified public emblem or a reviewed bespoke mark.
    # Grows as each logo audit lands; a regression here is a silent quality
    # loss, not a count change.
    RESEARCHED_EMBLEMS = {
        "al_jazeera", "androidapp_2",   # Al Jazeera, France 24
        "cbctv", "cnbc",                # CBC Gem, CNBC (NBC peacock)
        "sbs", "sbsondemand",           # SBS five-splice Mercator globe
        "epix",                         # MGM+ film-reel device
        # Tranche 2 (2026-09): the network numerals and brand devices
        "sevenplus", "seven_plus",      # Seven Network 7 + the 7plus mark
        "ninenow", "ninenow_2",         # the nine with the play
        "tenplay",                      # the 10 lockup — last tile_* retired
        "abciview",                     # the ABC lollipops
        "maoritelevision",              # the koru
        "jiohotstar",                   # the hot star
        "magenta_sport",                # the Telekom t with its dot
        # Letter-mark pass (2026-09): wordmark brands off invented initials
        "bellmedia",                    # Crave — the wordmark's leading c
        "hayu",                         # the wordmark's y and its tail
        "neon",                         # the app mark's neon-tube segments
        # TizenTube emblem pass (2026-09): rebuilt from the measured logo
        "tizentube",                    # globe, struck-through wedge, dot
    }

    @staticmethod
    def _is_generic(glyph: str) -> bool:
        import re
        # An Outfit monogram is a reviewed brand construction (the
        # test-enforced wordmark direction), not a letter fallback.
        if glyph.startswith("monogram_"):
            return False
        return bool(re.fullmatch(r"tile_.*|.*_[A-Z0-9]", glyph))

    def _generic(self):
        return [i for i in ICONS if self._is_generic(i["glyph"])]

    def test_generic_glyph_share_has_a_ceiling(self):
        # 57.7% -> 58.1% on purpose: twelve apps (Fox Nation, Hoichoi, Sun NXT,
        # Tencent Video, Viki, RaiPlay, Perfect Player, 3Player, Launcher
        # Manager, NT at Home, Movie HD, Zattoo) had been drawing *other*
        # companies' marks - Youku's, FloSports', OTT Navigator's - which
        # counted as bespoke and was false. They are on their own monograms
        # now. The ceiling still only ever comes down.
        share = len(self._generic()) / len(ICONS)
        self.assertLessEqual(share, 0.581,
                             f"{share:.2%} of icons are generic glyphs, above "
                             "the 58.1% ceiling")

    def test_bespoke_mark_count_has_a_floor(self):
        bespoke = len(ICONS) - len(self._generic())
        self.assertGreaterEqual(bespoke, 395,
                                f"only {bespoke} icons on non-generic marks, "
                                "below the 395 floor")

    def test_no_tile_glyphs_remain(self):
        tiles = [i["name"] for i in ICONS if i["glyph"].startswith("tile_")]
        self.assertEqual(tiles, [],
                         f"tile_* glyphs survived: {tiles[:5]} — the tranche "
                         "retired the last one")

    def test_researched_emblems_are_never_generic(self):
        for icon in ICONS:
            if icon["drawable"] in self.RESEARCHED_EMBLEMS:
                self.assertFalse(self._is_generic(icon["glyph"]),
                                 f"{icon['name']} regressed to a generic glyph")

    # Different apps whose Classic square PNGs are byte-identical, as of
    # 1.9.3: a two-letter monogram on the same category shell and one of the
    # three shared accents, so the launcher tile says nothing about which app
    # it is (Tablo and TV App Repo, Thmanyah and ThreeNow). Frozen here so the
    # count can only fall: a new collision fails, and a pair that has been
    # given distinct art must be deleted from this list.
    # Emptied in 1.9.4: the 22 groups frozen here in 1.9.3 were given distinct
    # accents, and build_icons.py's render gate now catches the cause (two
    # brandless icons used to excuse each other). The list stays so the
    # shrink-only contract below still has something to hold.
    KNOWN_IDENTICAL: list[set[str]] = []

    @staticmethod
    def _identical_across_apps() -> list[set[str]]:
        """Groups of different apps whose square art shares every byte.

        Entries of one `brand` are meant to look the same (AGENTS.md: brand
        groups share glyph and accent), so a group counts only when it spans
        more than one brand, an unbranded icon being its own brand.
        """
        by_hash: dict[str, list[dict]] = {}
        for icon in ICONS:
            art = art_path(NODPI, icon["drawable"], ALIASES)
            if art.is_file():
                digest = hashlib.sha256(art.read_bytes()).hexdigest()
                by_hash.setdefault(digest, []).append(icon)
        return [{i["drawable"] for i in group} for group in by_hash.values()
                if len({i.get("brand") or i["drawable"] for i in group}) > 1]

    def test_no_new_identical_icons_across_apps(self):
        known = [frozenset(g) for g in self.KNOWN_IDENTICAL]
        new = [sorted(g) for g in self._identical_across_apps()
               if frozenset(g) not in known]
        self.assertEqual(new, [],
                         "different apps now share byte-identical icons; give "
                         "each its own mark or accent (a two-letter monogram "
                         "on a shared shell and accent is the usual cause)")

    def test_known_identical_list_only_shrinks(self):
        current = {frozenset(g) for g in self._identical_across_apps()}
        fixed = [sorted(g) for g in self.KNOWN_IDENTICAL
                 if frozenset(g) not in current]
        self.assertEqual(fixed, [],
                         "these groups no longer collide as listed; delete "
                         "them from KNOWN_IDENTICAL so the list keeps "
                         "shrinking")


class DuotoneTests(unittest.TestCase):
    """Catalog `secondary`: a sourced second brand colour on named parts.

    The recommendation that shipped this: most brand marks are one colour and
    stay that way; a mark whose own logo is two-tone (YouTube's white play,
    VLC's white bands) reads truer with the second paint. Everything else in
    the pack must render byte-identically to single-accent.
    """

    DUO = [i for i in ICONS if i.get("secondary")]

    def paints(self, svg):
        # One entry per drawn primitive, in the same order `parts` indexes
        # them (glyphs._PRIMITIVE_RE): a stroked part reports its stroke, a
        # fill-only part (Hippos' dot) its fill.
        root = ET.fromstring(svg)
        out = []
        for node in root.iter():
            if node.tag.split("}")[-1] not in {"path", "circle", "ellipse", "rect",
                                               "line", "polyline", "polygon"}:
                continue
            stroke = node.get("stroke")
            out.append(stroke if stroke not in (None, "none") else node.get("fill"))
        return out

    def test_the_first_batch_is_declared_and_sourced(self):
        self.assertLessEqual({"YouTube", "VLC", "Emby", "Jellyfin"},
                             {i["name"] for i in self.DUO})
        for icon in self.DUO:
            self.assertEqual(secondary_errors(icon), [], icon["name"])
            self.assertTrue(icon["secondary"]["source"].strip(), icon["name"])

    def test_named_parts_take_the_second_colour_and_nothing_else_does(self):
        for icon in self.DUO:
            with self.subTest(icon=icon["name"]):
                accent = display_accent(icon["color"])
                paint = secondary_color(icon)
                drawn = self.paints(render_svg(icon["glyph"], icon["color"],
                                               secondary=icon["secondary"]))
                self.assertEqual(
                    [k for k, p in enumerate(drawn) if p == paint],
                    sorted(icon["secondary"]["parts"]))
                third = tertiary_color(icon)
                if third:
                    self.assertEqual([k for k, p in enumerate(drawn) if p == third],
                                     sorted(icon["secondary"]["tertiary"]["parts"]))
                self.assertTrue(all(p in (accent, paint, third) for p in drawn), drawn)

    def test_shipped_square_and_banner_carry_the_duotone(self):
        for icon in self.DUO:
            paint = secondary_color(icon)
            for kind in ("svg", "banners"):
                with self.subTest(icon=icon["name"], kind=kind):
                    text = (ROOT / "assets" / kind / f"{icon['drawable']}.svg").read_text()
                    self.assertIn(f'stroke="{paint}"', text)

    def test_no_banner_carries_the_retired_rail(self):
        # The left-edge accent bar left in 2.0.1. Colour-sampling launchers
        # (Monet) now read the glyph and the kicker, both the primary colour;
        # the second colour stays detail inside the mark.
        yt = next(i for i in self.DUO if i["name"] == "YouTube")
        banner = render("YouTube", yt["glyph"], yt["color"], yt.get("category"),
                        secondary=yt["secondary"])
        self.assertNotIn("cbRail", banner)
        self.assertNotIn("linearGradient", banner)
        self.assertIn(display_accent(yt["color"]), banner)
        shipped = [p.name for p in (ROOT / "assets/banners").glob("*.svg")
                   if "cbRail" in p.read_text()]
        self.assertEqual(shipped, [])

    def test_the_contract_passes_the_declared_paint_and_rejects_others(self):
        yt = next(i for i in self.DUO if i["name"] == "YouTube")
        accent = display_accent(yt["color"])
        body = monoline(GLYPHS[yt["glyph"]](accent))
        body = body.replace(f'stroke="{accent}"', 'stroke="#E6EDF3"', 1)
        self.assertEqual(core_monoline_errors(body, accent, secondary="#E6EDF3"), [])
        self.assertTrue(core_monoline_errors(body, accent))

    def test_unsound_declarations_are_refused(self):
        base = copy.deepcopy(next(i for i in self.DUO if i["name"] == "VLC"))
        cases = {
            "no source": {"source": ""},
            "out of range": {"parts": [9]},
            "every part": {"parts": [0, 1, 2, 3]},
            "empty parts": {"parts": []},
            "same as accent": {"color": base["color"]},
            "bad hex": {"color": "white"},
        }
        for label, change in cases.items():
            with self.subTest(case=label):
                icon = copy.deepcopy(base)
                icon["secondary"].update(change)
                self.assertTrue(secondary_errors(icon), label)
        with_gradient = dict(copy.deepcopy(base), gradient=["#FF8800", "#FFB000"])
        self.assertTrue(secondary_errors(with_gradient))
        mono = dict(copy.deepcopy(base), color_note="monochrome")
        self.assertTrue(secondary_errors(mono))

    def test_a_third_colour_is_silo_only(self):
        # 2.1.2: Silo's logo is blue, pink and orange bars, and folding the
        # orange into the pink lost it. A tertiary is a deliberate exception:
        # widening it to another icon means changing this list on purpose.
        tri = {i["name"] for i in ICONS if (i.get("secondary") or {}).get("tertiary")}
        self.assertEqual(tri, {"Silo"})
        silo = next(i for i in ICONS if i["name"] == "Silo")
        self.assertEqual(declared_paints(silo),
                         [display_accent("#F50B4F"), display_accent("#FA7604")])
        for kind in ("svg", "banners"):
            text = (ROOT / "assets" / kind / "silo.svg").read_text()
            for paint in [display_accent(silo["color"])] + declared_paints(silo):
                self.assertIn(f'stroke="{paint}"', text, kind)

    def test_unsound_tertiaries_are_refused(self):
        base = copy.deepcopy(next(i for i in ICONS if i["name"] == "Silo"))
        cases = {
            "no source": {"source": ""},
            "overlaps secondary": {"parts": [2]},
            "takes the accent's last part": None,
            "out of range": {"parts": [9]},
            "same as secondary": {"color": base["secondary"]["color"]},
            "bad hex": {"color": "orange"},
        }
        for label, change in cases.items():
            with self.subTest(case=label):
                icon = copy.deepcopy(base)
                if change is None:
                    icon["secondary"]["parts"] = [0, 1]
                    icon["secondary"]["tertiary"]["parts"] = [2, 3]
                else:
                    icon["secondary"]["tertiary"].update(change)
                self.assertTrue(secondary_errors(icon), label)

    def test_monochrome_rendering_ignores_a_secondary(self):
        yt = next(i for i in self.DUO if i["name"] == "YouTube")
        self.assertEqual(
            render_svg(yt["glyph"], yt["color"], monochrome=True, secondary=yt["secondary"]),
            render_svg(yt["glyph"], yt["color"], monochrome=True))


class ApkInspectorTests(unittest.TestCase):
    def manifest(self, activities: str):
        return ET.fromstring(f'<manifest xmlns:android="{NS}" package="com.test.app">'
                             f'<application>{activities}</application></manifest>')

    def intent(self, category="LEANBACK_LAUNCHER"):
        return ('<intent-filter><action android:name="android.intent.action.MAIN"/>'
                f'<category android:name="android.intent.category.{category}"/></intent-filter>')

    def test_external_activity_namespace_is_not_expanded_as_package(self):
        xml = self.manifest(f'<activity android:name="tv.vendor.AppActivity">{self.intent()}</activity>')
        self.assertEqual(launcher_components(xml)[0]["component"], "com.test.app/tv.vendor.AppActivity")
        self.assertEqual(activity_name("com.test.app", ".Main"), "com.test.app.Main")
        self.assertEqual(activity_name("com.test.app", "Main"), "com.test.app.Main")

    def test_alias_uses_alias_component_not_target(self):
        xml = self.manifest('<activity-alias android:name=".TvAlias" android:targetActivity=".Main">'
                            + self.intent() + '</activity-alias>')
        self.assertEqual(launcher_components(xml)[0]["component"], "com.test.app/com.test.app.TvAlias")

    def test_disabled_and_non_exported_activities_are_not_mapped(self):
        for attr in ('android:enabled="false"', 'android:exported="false"'):
            xml = self.manifest(f'<activity android:name=".Main" {attr}>{self.intent()}</activity>')
            self.assertEqual(launcher_components(xml), [])

    def test_main_and_launcher_must_be_in_the_same_filter(self):
        xml = self.manifest('<activity android:name=".Main"><intent-filter>'
                            '<action android:name="android.intent.action.MAIN"/></intent-filter>'
                            '<intent-filter><category android:name="android.intent.category.LAUNCHER"/>'
                            '</intent-filter></activity>')
        self.assertEqual(launcher_components(xml), [])

    def test_zip_resource_paths_cannot_traverse(self):
        for name in ("../bad.png", "/res/image.png", "res/../../bad", "assets/bad", "res\\bad"):
            with self.assertRaises(ValueError):
                resource_path(name)
        self.assertEqual(resource_path("res/icon.png"), Path("res/icon.png"))



class ShrinkKeepRules(unittest.TestCase):
    """Release builds shrink resources, and every icon drawable is resolved
    by name (appfilter strings, getIdentifier), so all of them are pinned by
    a generated keep file. The shrinker reads it only from res/raw/, and only
    the root <resources> element's tools:keep attribute: a child <keep>
    element is ignored (the APK silently loses the icons), and anything under
    res/values/ fails the resource merger."""

    RES = ROOT / "app/src/main/res"
    TOOLS = "{http://schemas.android.com/tools}"

    def test_keep_file_is_raw_with_the_attribute_on_the_root(self):
        self.assertFalse((self.RES / "values/keep.xml").exists(),
                         "keep rules under res/values/ break :app:merge*Resources")
        root = ET.parse(self.RES / "raw/keep.xml").getroot()
        self.assertEqual(root.tag, "resources")
        self.assertIn(f"{self.TOOLS}keep", root.attrib,
                      "tools:keep must sit on the root; a child <keep> is ignored")
        self.assertEqual(list(root), [], "keep rules are an attribute, not child elements")

    def test_no_values_file_carries_keep_elements(self):
        for path in (self.RES / "values").glob("*.xml"):
            with self.subTest(file=path.name):
                self.assertEqual(ET.parse(path).getroot().findall("keep"), [])

    def test_every_catalog_drawable_and_banner_is_pinned(self):
        root = ET.parse(self.RES / "raw/keep.xml").getroot()
        pinned = {v.removeprefix("@drawable/")
                  for v in root.get(f"{self.TOOLS}keep").split(",")
                  if v.startswith("@drawable/")}
        icons = json.loads((ROOT / "tools/catalog.json").read_text(encoding="utf-8"))["icons"]
        wanted = {i["drawable"] for i in icons} | {f"{i['drawable']}_banner" for i in icons}
        self.assertEqual(sorted(wanted - pinned), [])

    def test_launcher_xml_resources_are_pinned_for_release_shrinking(self):
        root = ET.parse(self.RES / "raw/keep.xml").getroot()
        pinned = set(root.get(f"{self.TOOLS}keep").split(","))
        # Launchers resolve these by resource name from another package; the
        # app itself only reads the copies under assets/, so code-based resource
        # shrinking has no reference to keep them alive.
        self.assertTrue(
            {"@xml/appfilter", "@xml/drawable", "@xml/iconpack"} <= pinned,
            "release shrinking can strip launcher-facing XML and make the pack "
            "disappear from Projectivy or its icon picker",
        )

if __name__ == "__main__":
    unittest.main()
