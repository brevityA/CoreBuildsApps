#!/usr/bin/env python3
"""About > Send feedback, one press: the Google Play build's no-account route.

The app sends one topic id, the build line and the device line to the
broker's /v1/feedback route (tools/icon_request_broker), which files a public
`[Feedback] <topic>` issue or +1s that topic's open one. Two closed tests in
November 2026 filed nothing through the QR form alone, which needed a GitHub
account on the tester's phone; this route needs none. Two halves, one
contract, held together here where a drift would be silent:

1. the topics are one list: FeedbackSender.TOPICS, the screen's strings and
   the broker's FEEDBACK_TOPICS, and every broker topic has an issue title;
2. no prose: the payload is exactly topic, build and device, and the broker
   refuses any other field, so the only words it files are its own;
3. the build line the app makes passes the broker's grammar;
4. the screen is Play-only and needs the request service, and About lists
   the request under the same condition;
5. the privacy policy and the Data safety answers name the three fields.

Run: python3 tests/test_feedback_route.py
"""
from __future__ import annotations

import json
import re
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
KT = ROOT / "app/src/main/java/tv/corebuilds/iconpack"
RES = ROOT / "app/src/main/res"
BROKER = ROOT / "tools/icon_request_broker"
sys.path.insert(0, str(ROOT / "tools"))

import build_play_listing as listing  # noqa: E402


def read(p: Path) -> str:
    return p.read_text(encoding="utf-8")


def kotlin_topics() -> list[str]:
    src = read(KT / "FeedbackSender.kt")
    body = re.search(r"val TOPICS = listOf\(([^)]*)\)", src).group(1)
    return re.findall(r'"(\w+)"', body)


def broker_topics() -> dict[str, dict]:
    consts = read(BROKER / "constants.mjs")
    block = consts.split("export const FEEDBACK_TOPICS = {", 1)[1].split("\n};", 1)[0]
    topics = {}
    for key, title in re.findall(r'^\s{2}(\w+): \{ title: "([^"]+)"', block, re.M):
        topics[key] = {"title": title}
    return topics


class OneListOfTopics(unittest.TestCase):
    def test_the_app_sends_exactly_the_topics_the_broker_files(self):
        app = kotlin_topics()
        self.assertEqual(len(app), len(set(app)), "a topic is listed twice")
        self.assertEqual(app, list(broker_topics()),
                         "FeedbackSender.TOPICS and FEEDBACK_TOPICS must list the same ids, "
                         "in the same order")

    def test_every_topic_has_its_two_strings_and_a_map_entry(self):
        strings = read(RES / "values/strings.xml")
        screen = read(KT / "FeedbackActivity.kt")
        mapped = re.findall(r'^\s+"(\w+)" to \(R\.string\.feedback_topic_(\w+) to '
                            r'R\.string\.feedback_topic_(\w+)_sub\)', screen, re.M)
        self.assertEqual([m[0] for m in mapped], kotlin_topics())
        for topic, title, sub in mapped:
            self.assertEqual((title, sub), (topic, topic), f"{topic} names another topic's strings")
            for name in (f"feedback_topic_{topic}", f"feedback_topic_{topic}_sub"):
                self.assertRegex(strings, rf'<string name="{name}">[^<]+</string>')

    def test_the_screen_title_is_the_issue_title(self):
        # A tester presses "Wallpapers and live loops"; the issue they add to
        # must say the same words, or the count lands somewhere else.
        strings = read(RES / "values/strings.xml")
        for topic, meta in broker_topics().items():
            shown = re.search(rf'<string name="feedback_topic_{topic}">([^<]+)</string>', strings).group(1)
            self.assertEqual(shown, meta["title"], topic)


class NoProse(unittest.TestCase):
    def test_the_payload_is_three_fields(self):
        post = read(KT / "FeedbackSender.kt").split("private fun post(", 1)[1]
        self.assertEqual(set(re.findall(r'\.put\("(\w+)"', post)), {"topic", "build", "device"})

    def test_the_broker_refuses_any_other_field(self):
        worker = read(BROKER / "worker.mjs")
        self.assertIn('!["topic", "build", "device"].includes(k)', worker)
        self.assertIn("Object.hasOwn(FEEDBACK_TOPICS, topic)", worker)
        # The issue text is the topic's own summary, not anything the app sent.
        body = worker.split("export function feedbackBody(", 1)[1].split("\n}\n", 1)[0]
        self.assertIn("t.summary", body)
        self.assertNotIn("payload", body)


class TheRouteAndTheBuildLine(unittest.TestCase):
    def test_the_app_posts_to_the_route_the_broker_serves(self):
        self.assertIn('+ "/v1/feedback"', read(KT / "FeedbackSender.kt"))
        self.assertIn('url.pathname === "/v1/feedback"', read(BROKER / "worker.mjs"))

    def test_the_build_line_the_app_makes_passes_the_broker_grammar(self):
        worker = read(BROKER / "worker.mjs")
        js = re.search(r"const FEEDBACK_BUILD_RE = /(.+)/;", worker).group(1)
        grammar = re.compile(js)
        screen = read(KT / "FeedbackActivity.kt")
        self.assertIn('"${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +', screen)
        self.assertIn('if (Distribution.PLAY) "Google Play" else "GitHub"', screen)
        gradle = read(ROOT / "app/build.gradle.kts")
        name = re.search(r'versionName = "([^"]+)"', gradle).group(1)
        code = re.search(r"versionCode = (\d+)", gradle).group(1)
        for store in ("Google Play", "GitHub"):
            self.assertRegex(f"{name} ({code}) · {store}", grammar)


class WhereItShows(unittest.TestCase):
    def test_play_only_and_only_with_the_request_service(self):
        screen = read(KT / "FeedbackActivity.kt")
        self.assertIn("Distribution.PLAY && context.getString(R.string.audit_request_endpoint).isNotBlank()",
                      screen)
        # Without it, the QR is the whole screen, as it was before this route.
        self.assertIn("findViewById<View>(R.id.feedback_press_column).visibility = View.GONE", screen)

    def test_about_lists_the_request_under_the_same_condition(self):
        about = read(KT / "AboutActivity.kt")
        self.assertIn("if (FeedbackActivity.sendsTopics(this)) {\n"
                      "            findViewById<View>(R.id.about_network_feedback)", about)
        layout = read(RES / "layout/activity_about.xml")
        line = layout.split('android:id="@+id/about_network_feedback"', 1)[1].split("/>", 1)[0]
        self.assertIn('android:visibility="gone"', line)
        item = re.search(r'<string name="about_network_feedback">([^<]+)</string>',
                         read(RES / "values/strings.xml")).group(1)
        for fact in ("topic", "version", "model", "Android version", "public GitHub issue"):
            self.assertIn(fact, item)


class TheDeclarationsSaySo(unittest.TestCase):
    def test_the_privacy_policy_names_the_fields(self):
        policy = " ".join(read(ROOT / "docs/privacy.html").split())
        row = policy.split("you press a topic under <em>Send feedback</em>", 1)[1].split("</tr>", 1)[0]
        for fact in ("fixed list", "version and build number", "model and Android version",
                     "no words of your own", "public GitHub issue"):
            self.assertIn(fact, row)

    def test_data_safety_declares_the_payload_and_its_type(self):
        answers = listing.data_safety(plus=True)
        self.assertEqual(answers["user_initiated_feedback"]["fields"], ["topic", "build", "device"])
        types = {c["type"] for c in answers["collected"]}
        self.assertIn("App activity > Other user-generated content", types)
        committed = json.loads(read(ROOT / "docs/play/listing.json"))["data_safety"]
        self.assertEqual(committed, listing.data_safety(), "regenerate docs/play/listing.json")


if __name__ == "__main__":
    unittest.main()
