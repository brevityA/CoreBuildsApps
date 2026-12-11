# Every server Core Launcher contacts

Core Launcher has no account, no analytics, no crash reporting and no remote configuration. Nothing on Home is decided by a server. The list below is every host the app's own code connects to. The contract test `tests/test_gradle_envelope.py` checks it: a build that adds a host to the code without changing that test fails.

| Host | What for | When | What Core sends | How to stop it |
|---|---|---|---|---|
| `raw.githubusercontent.com` | Core's own update feed, the Core Builds suite feeds, the wallpaper list and the Motion list, and the wallpapers and Motion loops themselves | Update feed: at most every 12 hours while Home is open, or when you press Check. Suite feeds: when Apps opens. Wallpapers and Motion: only when you browse or pick one | A plain `GET` with `User-Agent: CoreLauncher-Updater` | Check automatically off, under Core's update settings; don't open the Wallpapers or Motion pages |
| `github.com` | Downloading a Core update or a suite app's APK, from `brevityA/CoreBuildsApps` releases | Only when you choose to install one | A plain `GET` | Don't install from Core |
| `api.github.com` | App updates: the latest release of SmartTube, Jellyfin, Moonlight and Streamyfin, from each project's own repository | At most once a day while Home is open, and only for those apps that are installed; or when you press Check now | A plain `GET` with the saved `ETag`, so an unchanged release costs nothing | No switch yet: it runs only while at least one of those four apps is installed |
| `geocoding-api.open-meteo.com` | Turning a place into coordinates | Once per place: the city you typed, or, if you typed none, the city in the TV's time zone name (for example `Europe/London` gives London) | That place name | Customise › Top bar › Weather off |
| `api.open-meteo.com` | The temperature and weather icon in the top bar | At most every 30 minutes while Home is open; after a failure it waits 1, then 5, then 30 minutes | Latitude and longitude, rounded by Core to 0.1° (about 11 km) | Customise › Top bar › Weather off |

## This TV's own debug port

`127.0.0.1:5555` is the TV itself, not a server: the loopback address never leaves the box. Core connects to it only when you press a row on Status › adb commands, and only if you switched on network debugging. It runs the shell command named on that row, after Android's own "Allow USB debugging?" prompt has let Core's key in. Core's key is made on the TV in the Android Keystore and never leaves it.

Wireless debugging (0.6.0) stays on the TV too. Pair Core with this TV looks for this TV's own pairing and connect ports over mDNS (`_adb-tls-pairing._tcp`, `_adb-tls-connect._tcp`) and ignores any service that is not at one of the TV's own addresses, so a phone pairing on the same network is never used. Core then connects to the TV's own address over TLS 1.3. The pairing code you type, plus a secret drawn from that TLS session, proves both ends (SPAKE2, as adbd does). Core's Wireless debugging key is made on the TV, sealed with an Android Keystore key, and kept in Core's own files. If Core holds the settings permission and finds Wireless debugging off, it switches it on (`adb_wifi_enabled`) for one command and off again after.

## Hosts chosen by other apps, not by Core

Two features fetch from addresses that other apps on the TV supply. Core does not pick these hosts and sends nothing but a `GET`.

- **Continue watching posters.** An app's Watch Next entry names its own poster address, for example on `image.tmdb.org` or `i.ytimg.com`. Core downloads it over `https` (an `http` address is upgraded) to draw the card. Turn the row off in Customise › Rows › Continue watching.
- **Wallpaper plugins.** An installed wallpaper plugin app hands Core `https` picture addresses. Only plugins you add are asked.

## What Core never does

- Send an identifier for you, the TV or the install. There is none to send.
- Report what you watch, which apps you open, or which buttons you press.
- Show anything a server tells it to show. A promotion would need a new app version, and would show up in this file.

Core Keys, the Home-button helper, makes no network connections at all.
