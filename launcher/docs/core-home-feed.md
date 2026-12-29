# Core Home Feed: putting your app's rows on Core's Home

Android only lets a launcher read its *own* preview channels. Rows that an app
publishes to the TV provider (`PreviewChannelHelper`, `TvContractCompat`) are
invisible to Core, even though Google's launcher can see them. A Home Feed
gets around that: your app shares a small, read-only list, and Core shows it
as rows on its Home, with LIVE badges, kick-off times and a guide shortcut.

It takes about 50 lines, needs no library and asks for no permission. Apps
that don't have Core installed are unaffected.

## 1. Declare the provider

```xml
<provider
    android:name=".corefeed.CoreFeedProvider"
    android:authorities="${applicationId}.corefeed"
    android:exported="true">
    <intent-filter>
        <action android:name="tv.corebuilds.action.HOME_FEED" />
    </intent-filter>
</provider>
```

Core finds every provider that has this action. You can use any authority.

## 2. Answer two queries

**`content://<authority>/items`** returns one row per card. Every column is
optional except `title`.

| Column | Type | What Core does with it |
|---|---|---|
| `_id` | long | Keeps the card's identity between refreshes. |
| `row` | text | Names the row the card goes in. Rows appear in the order they're first seen (for example "Live & upcoming", then "Results"). Core shows up to 6 rows of up to 20 cards each. |
| `title` | text | Card title, e.g. `Toulouse vs Paris Saint-Germain`. |
| `subtitle` | text | Second line, e.g. `Top 14`, `88 – 79 · 2nd half`, `NBC Sports`. Separate its parts with ` · ` and give a score a part of its own: Core puts it beside LIVE on the card, and leaves it out when the viewer has Hide scores on. |
| `state` | text | `live`, `upcoming`, `final` or `vod`. A `live` card gets a red **LIVE** badge and moves to the front. An `upcoming` card shows "Today 19:30", "Tomorrow 19:30" or "Sat 19:30" in the viewer's own clock format, sorted soonest first. Once its start time has passed it counts as live. A `final` card is shown as "Final · …". An `upcoming` card whose `end_time` has passed is shown as "Ended · …", and two hours after `end_time` it leaves Home: keep `state` current, or Core can only guess. A `live` card is believed for two hours past its `end_time`, for games that run late, unless it sits in a row whose name has the word "Results"; after that it is shown as "Ended" without its score, and two hours later it leaves Home (it stays in a Results row). A card with no `state` past its `end_time` is shown as "Ended" too. |
| `start_time`, `end_time` | long, UTC ms | Used for the kick-off text, the sort order and live detection. |
| `poster_uri` | text | `https://…` or `content://…`, ideally 16:9 at about 960 px wide. |
| `intent_uri` | text | What OK opens. A plain link such as `sports://events?id=123` opens in your app (Core sets the package, so there's no chooser). An `intent:` URI is used exactly as given. |
| `progress` | int 0–100 | A progress bar, for replays and recordings (`vod`, or no `state`). Ignored on live, upcoming and final cards. |
| `home_badge`, `away_badge` | text | `https://` links to the two teams' badges. A card with no `poster_uri` gets a matchup card instead of your app's logo: both badges on a split field, home on the left. One badge is enough. |
| `home_name`, `away_name` | text | The two teams. A card with a `start_time` shows them on a line each, in the order the title has them, and holding OK on it offers to follow either one. Without them Core splits a title such as `A vs B`, `A v B`, `A at B` or `A @ B`. |
| `home_color`, `away_color` | text | Each team's colour as `#RRGGBB` (or `RRGGBB`, `#RGB`) for its half of the matchup card. Without them Core takes the colour from the badge. |
| `category` | text | The card's league or category, e.g. `NCAAB`, `NBA`, `Premier League`. When a row's cards carry two or more, the row's settings get **Leagues**: the viewer keeps only the leagues they pick, or gives each its own row. Filtering happens before the 20-card cap, so a row kept to one league still fills with that league's next games. Without this column Core falls back to `subtitle` when it reads as a league: 2–16 characters and no digits, so a score such as `88 – 79` is never taken for a league. Send `category` on every card, live ones included: a live card whose subtitle is its score has no league otherwise and leaves a filtered row. `league` is read the same way when `category` is missing. |

**`content://<authority>/info`** is optional and returns one row:

| Column | What Core does with it |
|---|---|
| `title` | The row name for cards that give no `row`. |
| `guide_uri` | Adds a final card to the first row that opens your guide, e.g. `sports://guide`. |
| `guide_title` | That card's title. Defaults to "TV Guide". |

## 3. Tell Core when it changes

```kotlin
context.contentResolver.notifyChange(Uri.parse("content://${context.packageName}.corefeed"), null)
```

Call this after each sync and on score changes. Core reloads about 1.5
seconds later. It also re-reads the feed every time Home opens.

If your provider answers with no items (mid-sync, or before your app has
loaded its data after a restart), Core keeps showing your last rows: for
30 minutes from memory, or after Core or the TV restarts, from a copy it
saved, for up to 12 hours, read again at the current time. Better still,
answer the first query from data you have already saved, and call
`notifyChange` once fresh data has loaded.

## Example (Kotlin)

```kotlin
class CoreFeedProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       args: Array<out String>?, sort: String?): Cursor? = when (uri.lastPathSegment) {
        "info" -> MatrixCursor(arrayOf("title", "guide_title", "guide_uri")).apply {
            addRow(arrayOf("Games", "TV Guide", "sports://guide"))
        }
        "items" -> MatrixCursor(arrayOf("_id", "row", "title", "subtitle", "state",
                "start_time", "end_time", "poster_uri", "intent_uri")).apply {
            // Read the same cached events the preview channel sync uses: no network here.
            for (e in EventCache.homeEvents(context!!)) addRow(arrayOf(
                e.id, if (e.isFinished) "Results" else "Live & upcoming",
                "${e.homeTeam} vs ${e.awayTeam}", e.scoreOrLeague,
                when { e.isLive -> "live"; e.isFinished -> "final"; else -> "upcoming" },
                e.startMillis, e.endMillis, e.posterUrl, "sports://events?id=${e.id}"))
        }
        else -> null
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
```

`EventCache` and the event fields above are placeholders for whatever already
feeds `PreviewChannelManager`.

## Rules worth keeping

- **Read-only and public.** Share only schedule data: teams, times, scores,
  posters. Never include playlist, stream or account URLs. Other apps on the
  device can read this provider too.
- **Fast.** `query` runs on Core's background thread. Serve it from memory or
  your database, never from the network.
- **Guide link.** For the guide card to work, `MainActivity` also needs to
  accept `sports://guide` (a `<data android:scheme="sports" android:host="guide"/>`
  next to the existing `events` one).

## Checking it

With Core installed, open Core's Home. Your rows appear below Favourites, and
each can be turned off in Core's settings under Layout → Rows on Home → App channels.

Core logs `CoreFeeds: N feed rows` (`adb logcat -s CoreFeeds`). To see what
Core sees, run
`adb shell content query --uri content://<authority>/items`.
