# Every server Core Launcher contacts

Core Launcher has no account, no analytics, no crash reporting and no remote configuration. When Core crashes it writes the error to its own storage, for **Core on this TV › Why Core last closed**; it is never sent. Nothing on Home is decided by a server. The list below is every host the app's own code connects to. The contract test `tests/test_gradle_envelope.py` checks it: a build that adds a host to the code without changing that test fails.

| Host | What for | When | What Core sends | How to stop it |
|---|---|---|---|---|
| `raw.githubusercontent.com` | Core's own update feed, the Core Builds suite feeds, the wallpaper list, the Motion list and the look gallery, and the wallpapers, Motion loops and look previews themselves | Update feed: at most every 12 hours while Home is open, or when you press Check. Suite feeds: at most once a day while Home is open, for the Core Builds apps on this TV (the update bell), and when Core Builds apps opens. Wallpapers and Motion: only when you browse or pick one, for Home or behind a widget. Look gallery: its list and previews only while its page is open, and a look's wallpaper or loop when you put it on | A plain `GET` with `User-Agent: CoreLauncher-Updater` | Check automatically off, under Core's update settings; don't open the Wallpapers, Motion or Look gallery pages |
| `github.com` | Downloading a Core update or a suite app's APK, from `brevityA/CoreBuildsApps` releases | Only when you choose to install one | A plain `GET` | Don't install from Core |
| `api.github.com` | App updates: the latest release of SmartTube, Jellyfin, Moonlight and Streamyfin, from each project's own repository | At most once a day while Home is open, and only for those apps that are installed; or when you press Check now | A plain `GET` with the saved `ETag`, so an unchanged release costs nothing | No switch yet: it runs only while at least one of those four apps is installed |
| `geocoding-api.open-meteo.com` | Turning a place into coordinates | Once per place: the city you typed, or, if you typed none, the city in the TV's time zone name (for example `Europe/London` gives London) | That place name | Customise › Top bar › Weather off |
| `api.open-meteo.com` | The weather in the top bar and the widgets: now, the next hours and the next five days | At most every 30 minutes while Home is open; after a failure it waits 1, then 5, then 30 minutes | Latitude and longitude, rounded by Core to 0.1° (about 11 km) | Customise › Top bar › Weather off |
| `site.api.espn.com` | Scores: today's games for the Scores widget and the score rows, from ESPN's public scoreboard (the source Core Line reads) | Off until you turn on Customise › Scores › Show scores. Then only while Home is in front, per league you follow: once a minute while it has a game on, every 5 minutes when one starts within the hour, else every 30 minutes; 3 minutes after a failure | A plain `GET` with `User-Agent: CoreLauncher-Scores/1.0 (Android TV)`: the league, nothing about you | Customise › Scores › Show scores off |
| `all.api.radio-browser.info` | Radio: finding a station by name in Radio Browser, a free public directory, for the radio row of an app that plays stations (Stadium Sync) | Only when you search under Customise › Layout › Rows on Home › Stadium Sync rows › Radio stations › Find a station | The name you typed, in a plain `GET` with `User-Agent: CoreLauncher-Radio/1.0 (Android TV)` | Don't search; add a station by its address instead |

## This TV's own debug port

`127.0.0.1:5555` is the TV itself, not a server: the loopback address never leaves the box. Core connects to it only when you press a row on Status › adb commands, and only if you switched on network debugging. It runs the shell command named on that row, after Android's own "Allow USB debugging?" prompt has let Core's key in. Core's key is made on the TV in the Android Keystore and never leaves it.

Wireless debugging (0.6.0) stays on the TV too. Pair Core with this TV looks for this TV's own pairing and connect ports over mDNS (`_adb-tls-pairing._tcp`, `_adb-tls-connect._tcp`) and ignores any service that is not at one of the TV's own addresses, so a phone pairing on the same network is never used. Core then connects to the TV's own address over TLS 1.3. The pairing code you type, plus a secret drawn from that TLS session, proves both ends (SPAKE2, as adbd does). Core's Wireless debugging key is made on the TV, sealed with an Android Keystore key, and kept in Core's own files. If Core holds the settings permission and finds Wireless debugging off, it switches it on (`adb_wifi_enabled`) for one command and off again after.

## Your phone, on the home network

Customise › Phone turns the phone into a remote and a keyboard, and lets it set a wallpaper or a look and arrange Home. While it is on, Core opens one port on the TV's own address in the home network (`192.168.x.x`, `10.x.x.x` or `172.16–31.x.x`) and refuses anything from outside those. Nothing goes through a server on the internet, and Core's page on the phone loads nothing from anywhere else.

- **Off until you start it**, from Customise or Quick settings, and behind the PIN when Customise is. It ends after 30 minutes without use, when you turn it off on the TV or the phone, and when Core restarts.
- **Who can use it.** Only a phone that scanned the code. Each start makes a new 256-bit key, which is in the code after the address's `#`: a browser never sends that part. Every message both ways is sealed with it (ChaCha20-Poly1305), and a repeated one is refused.
- **What anyone else on the network can see:** the page itself, which holds no secret, and that sealed messages pass.
- **What it can do:** what the remote can. A PIN or the kids' lock stops it too. What you type goes to the TV and is never logged or kept. A picture becomes Home's wallpaper, and a look is a file of Home's settings that you keep.
- **In other apps** Core Keys passes the buttons on and, on Android 13 and later, types into the open text box. It does not read what is in the box. Without that, Core uses the TV's own debug port, described above, if you set that up.

## Hosts chosen by other apps, not by Core

These features fetch from addresses that other apps on the TV, or Radio Browser, supply. Core does not pick these hosts and sends nothing but a `GET`.

- **Continue watching posters.** An app's Watch Next entry names its own poster address, for example on `image.tmdb.org` or `i.ytimg.com`. Core downloads it over `https` (an `http` address is upgraded) to draw the card. With Show art on, it downloads the picture of the show you stop on once more, or the wide picture the app names beside it, to fill the screen; in an app's row, with Show art on there, the same. Turn the row off in Customise › Rows › Continue watching. A home feed's cards work the same way: their poster, or for a game with no poster its two team badges (`home_badge`, `away_badge`), come from addresses the app names, over `https` only.
- **Top X lists.** Stadium Sync names the server of the lists you picked in it (`…/manifest.json`, on `topx.stremio-italia.eu` when this was written). Core asks it for the lists you put on Home, over `https` only, with `User-Agent: CoreLauncher-Lists/1.0 (Android TV)`: each at most once an hour while Home is open, and 5 minutes apart after a failure. The address holds your choice of lists, so Core never logs or saves it. The covers come from the addresses the list names, and with Show art on in the apps' rows so do the tall posters and the wide picture of the title you stop on. Off until you add a list as a row; turn the row off to stop it.
- **Radio stations.** Core draws a station's logo from the `https` address Radio Browser gives for it. The stream itself is played by Stadium Sync, never fetched by Core.
- **Wallpaper plugins.** An installed wallpaper plugin app hands Core `https` picture addresses. Only plugins you add are asked.

## Live TV: the provider you add

Live TV (Customise › Live TV) connects to one server, and only once you add it: the Xtream Codes server, or the M3U playlist and XMLTV guide links, that you typed in. Core ships with none and suggests none.

- **What Core sends.** Xtream: your username and password in the address, as every Xtream panel expects (`player_api.php`), asking for the categories, the channel list and each shown channel's short guide. M3U: a plain `GET` of the playlist and guide links. All with `User-Agent: CoreLauncher-LiveTV/1.0 (Android TV)`.
- **When.** The channel list when you save the provider and then at most every 12 hours while Home is open, or when you press Reload channels. Xtream guides for the channels on screen, at most every 15 minutes each. An M3U guide at most every 6 hours. After a failure Core waits 10 minutes.
- **http and https.** Most IPTV panels serve plain `http`, so Live TV is the one part of Core that allows it, and the only reason the app's network settings permit cleartext. Every other connection in this file stays on `https` in its own code.
- **Channel logos** come from the addresses your provider's list names.
- **Playing a channel** hands its stream link to the player you pick. Core never fetches the stream itself.
- **Your password** stays in Core's private storage on the TV, is never written to the log, and is not in Core's settings backup. Remove provider deletes it with the channels, guide and favourites.

To stop it: Customise › Live TV › Remove provider.

## What Core never does

- Send an identifier for you, the TV or the install. There is none to send.
- Report what you watch, which apps you open, or which buttons you press.
- Show anything a server tells it to show. A promotion would need a new app version, and would show up in this file.

Core Keys, the Home-button helper, makes no network connections at all.
