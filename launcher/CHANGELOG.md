# Core Builds Launcher changelog

Each released section's bold leads become the lines the in-app update prompt
shows (tools/generate_release_metadata.py reads the section whose version the
tag publishes). Bullets under `### Fixed` show as fixed, the rest as new; the
first sentence after a lead is its detail line.

## [Unreleased]

### New

- **Core day screensaver.** Core's hexagon as a 24-hour dial, with the diamond where the day is now and the edge lit in the colours of your sunrise and sunset. Customise › Background › Screensaver › What to show.
- **Moving background.** The same animations can play behind Home: Customise › Background. They are dimmer and slower there, and stop while an app or a menu is open.
- **Signal rain screensaver.** Lines of light fall down the screen: a few on a dry day, and more, and faster, when it rains where you are.

### Changed

- **A shorter app menu.** Holding OK on an app opens a small menu beside its card. More settings opens one page with everything else in view: its look, its extras and its row.

### Fixed

- **App opening from Hive.** Apps now open the way you chose in Look. Before, Hive always used a plain fade.

## [0.16.0] — 2027-01-02

### New

- **Your phone as a remote.** Scan a code and use the phone as a remote and keyboard, set a wallpaper or look, and arrange Home. No app to install, and nothing leaves your home network. Customise › Phone.
- **Look gallery.** Whole looks for Home, put on with one press. Your apps, rows, widgets and text size stay, and your own look is kept to go back to. Customise › Look › Look gallery, where you can also send in your own.
- **Kids' limits.** TV time a day and a bedtime, for the whole TV or for each profile. Core warns 5 minutes before, then locks Home until the PIN gives more time. With Core Keys on it also leaves the open app. Customise › Apps › Kids' limits.
- **Seven more languages.** Italian, Dutch, Polish, Turkish, Swedish, Danish and Norwegian, twelve in all. They are machine-drafted and no native speaker has checked them yet, so please report wording that reads wrong. Core follows the TV's language; Android 13 and newer can also choose one in Customise › System › Language.
- **A Countdown widget.** It counts down to the next game or show, one you pick, or a date of your own that comes round every year, such as a birthday. OK opens the game or show.
- **A Photos widget.** Up to 20 of your own pictures or Core Builds' wallpapers take turns on Home. OK shows the next one; each stays for 1, 5, 15 or 60 minutes.
- **An App shortcuts widget.** Up to six apps in one card. The arrows move between them and OK opens one. It shows your first favourites until you choose.
- **More than one of the same widget.** Up to three Countdowns, Photos and App shortcuts, each with its own contents, look and place. Hold OK on one › Another widget. Home holds 10 widgets in all.
- **Test versions wait for the next full one.** A test version no longer moves to the next test by itself. Customise › System › Updates › Test builds turns that back on, and an offer of a test now says so.
- **A PIN pad.** A PIN is entered with the arrows and OK, or the remote's number keys. No keyboard covers the screen.

### Changed

- **A smoother opening.** Home comes forward as the card lifts, and the card glows in its own colour. An app that takes a while keeps a small line moving. Back in Home, the card returns to its place.
- **Inputs and Continue watching open like apps.** They now use the opening you chose in Look.
- **Messages and pop-ups look like Core.** Short messages always show at the bottom left, clear of Customise and over any pop-up, and a new one replaces the last instead of waiting for it.
- **Widgets fill the width.** Widgets above the rows share out the space, so no line ends half empty. Two lines hold an equal number, or one more on the first.
- **Customise says when widgets will not show.** In a layout without them, Choose widgets says so and switches Home to Rows with one press.

### Fixed

- **Home remembers where you were.** When the TV closes Core to free memory while you watch something, or you change the TV's text size, you come back to the card you were on, not the first one.
- **Home no longer closes while tidying up.** Clearing out old widget pictures at the moment Android was saving Core's settings closed Home with an error.
- **A corrected clock no longer holds things up.** When a TV started with the wrong date and was then put right, scores, weather, the TV guide and Core Keys' repair could wait hours for the old time to come round. They now carry on at once.
- **Undo after a new look.** Changing the theme, colours or fonts emptied the Undo list. It now stays.
- **No test offered to a full version.** Going back from a test to a full version could still offer the test Core had last heard of.
- **OK on the clock does something.** The clock widget said OK to open, but nothing happened. OK now opens its settings.
- **Up next reads over pale pictures.** A game's badges on white showed as a grey haze behind the words. Pale pictures are now darker there.
- **Settings notes are no longer cut short.** Longer explanations under a setting ended in dots, 12 of them in English and more in the other languages. They now show in full.
- **Many widgets leave room for your rows.** With so many above the rows that they needed a third line, the rows were pushed off the screen. They now get narrower to fit on two.
- **Now Line's cards no longer overlap.** With nothing on now, the last app you opened and the next show could sit on top of each other. Each side now keeps clear of the Now line.
- **Control Room's numbers no longer cover a logo.** On a transparent icon the number stands in the tile's corner, above the logo.

## [0.15.2-test2] — 2027-01-01

### New

- **A Countdown widget.** It counts down to the next game or show, one you pick, or a date of your own that comes round every year, such as a birthday. OK opens the game or show.
- **A Photos widget.** Up to 20 of your own pictures or Core Builds' wallpapers take turns on Home. OK shows the next one; each stays for 1, 5, 15 or 60 minutes.
- **An App shortcuts widget.** Up to six apps in one card. The arrows move between them and OK opens one. It shows your first favourites until you choose.

### Fixed

- **Many widgets leave room for your rows.** With so many above the rows that they needed a third line, the rows were pushed off the screen. They now get narrower to fit on two.

## [0.15.2-test1] — 2027-01-01

### Fixed

- **Home remembers where you were.** When the TV closes Core to free memory while you watch something, or you change the TV's text size, you come back to the card you were on, not the first one.
- **Now Line's cards no longer overlap.** With nothing on now, the last app you opened and the next show could sit on top of each other. Each side now keeps clear of the Now line.
- **Control Room's numbers no longer cover a logo.** On a transparent icon the number stands in the tile's corner, above the logo.

## [0.15.1] — 2027-01-01

### New

- **Always a way back to the TV's own Home.** Hold Home for 3 seconds and the TV's own Home opens, even when Core has stopped answering. If Core fails to open 3 times within 5 minutes, Home goes to the TV's own Home by itself until you turn Core back on in Customise › System › Core on this TV, or the next update comes. A slow start does not count. Needs Core Keys.
- **Any colour for a widget.** Hold OK on a widget › Look and contents › Colour › Your own, then set its hue, strength and brightness. Coloured card carries a shade of it onto the card.
- **Your own apps in Quick settings.** Customise › Quick settings › Your apps puts any app next to Picture, Sound and the rest. A locked app still asks for the PIN.
- **Six clock faces.** Hold OK on the clock widget › Clock face: Standard, Big, Outline, Stacked, Dial or Hexagon. Hexagon counts the seconds round its edge while Home is showing.
- **A Weather widget.** Your place, the sky, the temperature and today's high and low; Wide adds the next five days and Tall the next hours.
- **A picture behind a widget.** One of Core Builds' wallpapers or a picture on this TV. A bright one is darkened just enough for the words to read.
- **Borders and corners for each widget.** No border, thin or thick, in the widget's colour; corners square, round, extra round or cut.
- **Widget sizes.** Hold OK on a widget › Size: Small, Medium or Wide. Your widgets stay Medium, the size they were, until you change them.
- **12 or 24 hours.** Customise › Top bar › Hours, or the clock widget's own page, whatever the TV itself is set to.
- **Hide the names in Control Room.** Customise › Layout › Control Room › Names under icons. Off hides the name under any app whose picture is a wide one, as the Core Builds Icon Pack's are. Square icons, HDMI inputs and All apps keep theirs.
- **Change any icon in Quick settings.** Each tile can wear one of Core's icons, one from an icon pack or your own picture. Every icon can sit on a circle, a hexagon or nothing, plain or in the accent colour.
- **Hold OK on a Quick settings tile to change it.** Move it with the arrows, hide it or give it another icon, right in the menu.
- **Two new ways for apps to open.** Lift carries the card to the middle of the screen while its colour spreads out behind it. Hexagon does it inside Core's hexagon. Lift is what new setups start with. If you already use Core, your choice stays: change it in Customise › Look › App opening, or for one app on its own page.
- **Why Core last closed.** Core on this TV says whether an error, a freeze or a full memory closed Core, and when. You can copy the details to show someone. They stay on your TV: nothing is sent, and web addresses are left out.
- **Turn off the honeycomb on Continue watching.** Customise › Layout › Row settings › Continue watching has a Honeycomb switch for the hexagon lines over the show you are on, and over Show art. It is on until you turn it off.
- **Let the top bar fade away.** Customise › Top bar › Fade when not in use hides the bar 5 seconds after you leave it, and it returns when you move to it or come back Home. It is off until you turn it on.

### Changed

- **The clock widget holds its own settings.** Temperature, Weather location and Hours are on its page as well as under Top bar.
- **Apps open out of their card.** With Grow, the card and its picture now fill the screen, and the app fades in over them. Before, an empty black window grew over a dark Home, so you hardly saw it. A slow app shows its name. With Animations on Reduced, and on the Light setting, it opens as before.
- **Steadier movement.** Holding the D-pad now glides through Home's rows at an even speed and slows gently when you let go. Every press used to start the scroll again from the beginning. The apps in Control Room and Now Line glide too, instead of jumping.
- **The focus frame glides.** The frame slides from card to card and stretches to fit, following your Motion feel. It does so on the rows, Control Room, Now Line and Hive. The next card is ready the moment you press. With Animations on Reduced or Off, and on the Light setting, it jumps as before.
- **You can feel the end of a row.** The last card leans a little and comes back when there is nothing further that way.
- **Shorter settings pages.** Customise, Look, Layout, Top bar and System start with the settings people use most. The rest are one step away under More, which shows a dot when something in it is changed. Search settings still finds everything.

### Fixed

- **Rows you move down stay down.** A row given space with Move up or down the screen went back to its old place as soon as you reached it. It now keeps its space, so with enough of it each press of Down shows one row at the bottom of the screen. Rows from your apps all get the space, not only the first.
- **Finished games no longer say Live.** Some apps, Stadium included, leave a game marked live for hours after it ends, so it took a live game's place on Home. Core now shows it as Ended once the app has it under Results, or two hours past its end time, so extra time still counts as live.
- **One slow scroll no longer costs you the effects.** Automatic performance switched to lighter effects after a single slow stretch, often just the first scroll after an update. It now takes two in a row.
- **Widget names on light cards.** The small name at the top of a widget, such as Weather's place, is darkened until it reads on a light card, whatever your accent colour.
- **A damaged saved forecast.** One with an impossible date no longer stops Home from starting.
- **Settings search stays offline.** Searching the settings no longer reads the wallpaper and Motion lists from the internet; only opening them does.
- **This TV widget cut off.** On TVs that report their processor speed, its title and storage bar ran past the edge of the card. A widget's words now always fit inside it.
- **Card zoom and Cover use the card.** Card zoom only faded, and Cover was often plain blue instead of the app's colour. Cover is now a darker shade, so it no longer glares.
- **Locked inputs ask for the PIN in Quick settings.** An HDMI input behind the PIN opened from there without asking.
- **Names fit in Quick settings.** Restart Core was cut off in the small size. A long name now shrinks a little or takes two lines.
- **A console shows its controller in Quick settings.** Its tile had the plain input icon, while its card on Home had the controller.
- **The screensaver dims on time.** When the TV's own screensaver took over from the one on Home, the dim, black and off times started again and the screen lit back up. They now count from when nobody was there.
- **Updates that can't install are offered once.** An app that came from another store is signed with a different key, so GitHub's version can't go over it. Core now says so and stops offering it, in the bell and in App updates.
- **Home redraws faster with many games.** Core compared every pair of games the slow way each time Home was drawn. It now takes a fraction of the work.
- **Customise no longer closes by itself after a restart.** In the first 3 minutes after the TV started, Core Keys could reconnect and send you back to Home from Customise or an app. It now opens Core once per start.
- **Nothing pokes out behind the Continue watching picture.** The edges of the widgets and rows behind the large picture showed around it. They now fade out while it is up.
- **Each game shows once in what's next.** Control Room, Now Line, Hive and the Up next widget could list one game up to three times when two apps had it or named the teams differently. They now keep the copy with the best picture.
- **Team logos match the names.** On game cards Core draws, the logos and colours now follow the order of the title and the score.
- **The focus colour keeps up.** With Accent on From focused app, the last app's colour stayed on when you moved to a folder, a widget or an input. The layouts now follow the focused app too.
- **The key hints fit in every language.** Close and Back were cut short in German and French. Home layout also opens on the layout you use, not on the first one.
- **Input icons fit in Hive.** HDMI and console icons filled their cells; they are now the size of the icons around them.

## [0.15.1-test4] — 2027-01-01

### New

- **Any colour for a widget.** Hold OK on a widget › Look and contents › Colour › Your own, then set its hue, strength and brightness. Coloured card carries a shade of it onto the card.
- **A picture behind a widget.** One of Core Builds' wallpapers or a picture on this TV. A bright one is darkened just enough for the words to read.
- **Borders and corners for each widget.** No border, thin or thick, in the widget's colour; corners square, round, extra round or cut.

### Fixed

- **Widget names on light cards.** The small name at the top of a widget, such as Weather's place, is darkened until it reads on a light card, whatever your accent colour.
- **A damaged saved forecast.** One with an impossible date no longer stops Home from starting.
- **Settings search stays offline.** Searching the settings no longer reads the wallpaper and Motion lists from the internet; only opening them does.

## [0.15.1-test3] — 2026-12-31

### New

- **Six clock faces.** Hold OK on the clock widget › Clock face: Standard, Big, Outline, Stacked, Dial or Hexagon. Hexagon counts the seconds round its edge while Home is showing.
- **A Weather widget.** Your place, the sky, the temperature and today's high and low; Wide adds the next five days and Tall the next hours.
- **Widget sizes.** Hold OK on a widget › Size: Small, Medium or Wide. Your widgets stay Medium, the size they were, until you change them.
- **12 or 24 hours.** Customise › Top bar › Hours, or the clock widget's own page, whatever the TV itself is set to.
- **Hide the names in Control Room.** Customise › Layout › Control Room › Names under icons. Off hides the name under any app whose picture is a wide one, as the Core Builds Icon Pack's are. Square icons, HDMI inputs and All apps keep theirs.

### Changed

- **The clock widget holds its own settings.** Temperature, Weather location and Hours are on its page as well as under Top bar.
- **Weather in the top bar.** It is left out only while a widget on Home shows it.

### Fixed

- **This TV widget cut off.** On TVs that report their processor speed, its title and storage bar ran past the edge of the card. A widget's words now always fit inside it.

## [0.15.1-test2] — 2026-12-31

### New

- **Your own apps in Quick settings.** Customise › Quick settings › Your apps puts any app next to Picture, Sound and the rest. A locked app still asks for the PIN.
- **Change any icon in Quick settings.** Each tile can wear one of Core's icons, one from an icon pack or your own picture. Every icon can sit on a circle, a hexagon or nothing, plain or in the accent colour.
- **Hold OK on a Quick settings tile to change it.** Move it with the arrows, hide it or give it another icon, right in the menu.
- **Two new ways for apps to open.** Lift carries the card to the middle of the screen while its colour spreads out behind it. Hexagon does it inside Core's hexagon. Lift is what new setups start with. If you already use Core, your choice stays: change it in Customise › Look › App opening, or for one app on its own page.

### Changed

- **Apps open out of their card.** With Grow, the card and its picture now fill the screen, and the app fades in over them. Before, an empty black window grew over a dark Home, so you hardly saw it. A slow app shows its name. With Animations on Reduced, and on the Light setting, it opens as before.
- **Temperature is back on the Top bar page.** Celsius or Fahrenheit is under Weather location again, not behind More.

### Fixed

- **Rows you move down stay down.** A row given space with Move up or down the screen went back to its old place as soon as you reached it. It now keeps its space, so with enough of it each press of Down shows one row at the bottom of the screen. Rows from your apps all get the space, not only the first.
- **Card zoom and Cover use the card.** Card zoom only faded, and Cover was often plain blue instead of the app's colour. Cover is now a darker shade, so it no longer glares.
- **Locked inputs ask for the PIN in Quick settings.** An HDMI input behind the PIN opened from there without asking.
- **Names fit in Quick settings.** Restart Core was cut off in the small size. A long name now shrinks a little or takes two lines.
- **A console shows its controller in Quick settings.** Its tile had the plain input icon, while its card on Home had the controller.

## [0.15.1-test1] — 2026-12-31

### New

- **Always a way back to the TV's own Home.** Hold Home for 3 seconds and the TV's own Home opens, even when Core has stopped answering. If Core fails to open 3 times within 5 minutes, Home goes to the TV's own Home by itself until you turn Core back on in Customise › System › Core on this TV, or the next update comes. A slow start does not count. Needs Core Keys.
- **Why Core last closed.** Core on this TV says whether an error, a freeze or a full memory closed Core, and when. You can copy the details to show someone. They stay on your TV: nothing is sent, and web addresses are left out.
- **Turn off the honeycomb on Continue watching.** Customise › Layout › Row settings › Continue watching has a Honeycomb switch for the hexagon lines over the show you are on, and over Show art. It is on until you turn it off.
- **Let the top bar fade away.** Customise › Top bar › Fade when not in use hides the bar 5 seconds after you leave it, and it returns when you move to it or come back Home. It is off until you turn it on.

### Changed

- **Steadier movement.** Holding the D-pad now glides through Home's rows at an even speed and slows gently when you let go. Every press used to start the scroll again from the beginning. The apps in Control Room and Now Line glide too, instead of jumping.
- **The focus frame glides.** The frame slides from card to card and stretches to fit, following your Motion feel. It does so on the rows, Control Room, Now Line and Hive. The next card is ready the moment you press. With Animations on Reduced or Off, and on the Light setting, it jumps as before.
- **You can feel the end of a row.** The last card leans a little and comes back when there is nothing further that way.
- **Shorter settings pages.** Customise, Look, Layout, Top bar and System start with the settings people use most. The rest are one step away under More, which shows a dot when something in it is changed. Search settings still finds everything.

### Fixed

- **Finished games no longer say Live.** Some apps, Stadium included, leave a game marked live for hours after it ends, so it took a live game's place on Home. Core now shows it as Ended once the app has it under Results, or two hours past its end time, so extra time still counts as live.
- **The screensaver dims on time.** When the TV's own screensaver took over from the one on Home, the dim, black and off times started again and the screen lit back up. They now count from when nobody was there.
- **Updates that can't install are offered once.** An app that came from another store is signed with a different key, so GitHub's version can't go over it. Core now says so and stops offering it, in the bell and in App updates.
- **One slow scroll no longer costs you the effects.** Automatic performance switched to lighter effects after a single slow stretch, often just the first scroll after an update. It now takes two in a row.
- **Home redraws faster with many games.** Core compared every pair of games the slow way each time Home was drawn. It now takes a fraction of the work.
- **Customise no longer closes by itself after a restart.** In the first 3 minutes after the TV started, Core Keys could reconnect and send you back to Home from Customise or an app. It now opens Core once per start.
- **Nothing pokes out behind the Continue watching picture.** The edges of the widgets and rows behind the large picture showed around it. They now fade out while it is up.
- **Each game shows once in what's next.** Control Room, Now Line, Hive and the Up next widget could list one game up to three times when two apps had it or named the teams differently. They now keep the copy with the best picture.
- **Team logos match the names.** On game cards Core draws, the logos and colours now follow the order of the title and the score.
- **The focus colour keeps up.** With Accent on From focused app, the last app's colour stayed on when you moved to a folder, a widget or an input. The layouts now follow the focused app too.
- **The key hints fit in every language.** Close and Back were cut short in German and French. Home layout also opens on the layout you use, not on the first one.
- **Input icons fit in Hive.** HDMI and console icons filled their cells; they are now the size of the icons around them.

## [0.15.0] — 2026-12-29

### New

- **Show art.** The show you are on in Continue watching can fill the whole screen, with its year, kind, length, rating and story when its app shares them. Hold OK on a show to turn it on, or use Customise › Layout › Row settings › Continue watching. Off by default; on the Light performance setting the hero shows instead.
- **A screensaver on Home.** Leave Home alone for 5 minutes and Core shows the shows you are watching, with the time and what is next up for you. Any button brings Home straight back. It needs no permission. Choose what it shows, when it starts, or turn it off, in Customise › Background › Screensaver.
- **Make each layout yours.** Customise › Layout now has a page for the layout you use. Control Room's picture can sit left, right, run wide or fill the whole screen, with none to three shows beside it. Choose which apps and inputs show, put the apps at the top or bottom, and pick the tile shape. Now Line and Hive have pages of their own, and each has a reset.
- **Update bell.** A bell in the top bar says how many apps have an update, and is only there when some do. Press it for a sheet with each app, OK to update one, or Update all. It covers Core, Core Keys, the other Core Builds apps, SmartTube, Jellyfin, Moonlight and Streamyfin, and links to the Play Store for the rest. Hold OK on an app to skip a version.
- **OLED protection.** On from the start. The clock moves every minute and is never bright white. The screen dims after 5 minutes, goes black with only a dim clock after 10, and is completely dark after 30. You can change each time or turn it off.
- **Four animations.** Flowing lines, Honeycomb, Drifting dots and Soft glow: calm, in your accent colour, mostly black and light on the TV. Flowing lines also shows when there is nothing to watch yet and no wallpaper.
- **Restart Core.** A button in Customise › System and a Quick settings tile close Core and open it again. With Core Keys on, the tile works over any app, even when Core has stopped answering.
- **Works on Android 9 and up.** Core now installs on Android 9 and 10 as well, Fire TV on Fire OS 7 included, from the same download code as everyone else. Checked on an Android 9 emulator, not yet on a Fire TV.
- **Show art in your apps' rows.** The film or show you are on in an app's row or a Top X list can fill the screen too, with the row's name and your place in it ("3 of 20"). Rows whose app shares tall posters show them tall. Games, channels and radio stay as they are. Hold OK on a card in the row to turn it on. Off by default.
- **Home on older Android.** With Core Keys on, Core opens when the TV's own Home screen comes up. Android 9 makes an app wait 5 seconds for that; where you have let Core use ADB on this TV, it asks through ADB instead.
- **Knows what your TV can run.** Core only offers an update, or another Core Builds app, that your version of Android can install, and says which Android the others need.

### Changed

- **Control Room, Now Line and Hive redrawn.** Bigger pictures and larger words in all three. Control Room's Up next cards have pictures, its app tiles are bigger, and long titles take two lines. Now Line's cards show the show. In Hive, the app you are on shows what it has on.
- **Home fills in sooner after a start.** Your apps' pictures show first and move to graphics memory once Home is still; Core used to wait for every one of them. It also no longer writes them to disk again on each start.
- **Plain words on the layouts.** "Program", "On air" and "OK to take" are gone: a card says Live, Starts 9:15 or 31 min left. An app that is playing has a small play mark, and music no longer says LIVE.
- **Something to look at from the start.** With nothing to watch yet, Control Room greets you with a wide picture instead of an empty column.
- **No other Home during an update.** With Core Keys on, a screen saying "Updating Core…" stays up while Core replaces itself, and the new version opens by itself, in place of the TV's own Home. It starts with the update after this one.
- **The TV's screensaver.** Core's own entry in the TV's screensaver settings now looks the same as the one on Home, with the same settings. Seen on emulators only, which cannot start a TV screensaver, so not yet on a real TV.

### Fixed

- **Layouts stay put.** Pressing Down at the bottom of Control Room, Now Line or Hive no longer drops you into the old rows. If you want them there, turn on Customise › Layout › Home layout › Rows below the layout.
- **Inputs have their icons.** Control Room, Now Line and Hive showed a plain square for an HDMI input. They now show the icon or picture you chose, or a console or plug, and the name you gave it. Hold OK on one to change either.
- **Game pictures on Control Room.** With a long title, the app's name sat on top of the teams' letters. It now sits in the corner.
- **The line marks the app you are on.** Control Room drew a green line under the next app along, which looked like the highlight. It is gone, and with see-through icons the app you are on now has a line under it in your accent colour.
- **Quick changes in Customise.** Changing several settings in a row could lose one of them if Home was still reading your apps.
- **Pictures on the layouts.** Artwork that arrived after Home was drawn did not reach Control Room or Now Line until something else changed.
- **Round icons on Now Line.** An icon close to your accent colour turned into a black block while you were on it.
- **Background after a show.** Moving from a card with a picture to one without no longer leaves the last picture behind it.
- **Softer background on game rows.** Team badges and words no longer show as blocks behind the rows.
- **Hero size after Customise.** Closing Customise while on a show no longer leaves its hero at the live preview's small size.
- **OK in an empty panel.** The app switcher holds the highlight while it waits for the TV, so OK no longer opens the app behind it.
- **App updates page.** With none of the apps it covers on the TV, or no internet, it kept redrawing itself and used a processor core for as long as it was open.
- **Search tip code.** The tip in search shows the current Downloader code, 9745273.
- **No score before a game starts.** Games still to come from Stadium Sync showed "0 - 0". The score now appears once the game is on.
- **Updates install on Android 9.** Core, and the apps it updates for you, refused every download there as signed with a different key, because Android 9 leaves the key out unless it is asked the old way too. That includes Fire TV on Fire OS 7.
- **Core Keys knows more Home screens.** It missed a TV's Home when that was a second name for another screen, as on Android TV's own launcher.

## [0.14.0] — 2026-12-27

### New

- **Stadium Sync in one section.** Its games from every league sit in one framed row, your teams' live games first, then the other live ones, your teams' games in the next day, then what starts soonest, with tabs for Live TV, Top X lists and Radio when you have them. It works for any app that gives Home several rows. Up from a card goes to the tabs, and Down leaves in one press. New setups start with it; a Home you already have keeps its separate rows and is asked once. Turn it on or off under Customise › Layout › Rows on Home › One section per app.
- **Clearer game cards.** Each team has a line of its own, and one label says how the game stands: LIVE with the score when the app sends one, a countdown in the last hour, the start time, Final or Replay. The label keeps time by itself. A game with no picture shows its teams' badges or initials instead of the app's logo.
- **Follow a team from its game.** Hold OK on a game to follow either team or hide its league; a hidden league comes back under More settings › Hidden leagues. Team names no longer have to be typed in.
- **Hide scores.** One switch keeps every score off Home: cards, the headline and widgets say LIVE or Final instead. It is in a game's own menu (hold OK) and under Customise › Scores, off until you turn it on. A picture an app sends with the score drawn on it is shown as it is.
- **A look for each widget.** Hold OK on a widget and choose Look and contents: its own box, colour, see-through amount and text size. Widgets match each other until you change one, and one press puts a widget back.
- **Choose what each widget shows.** Leave out the date or weather, any line of This TV or the picture, set how many games and shows Up next lists, and pick the leagues for Scores.

### Changed

- **Smoother scrolling.** Moving through a full Home takes a quarter to a third less time per frame on our test projector. Core keeps ready-drawn pictures of the cards on screen and one row either side; one long row used to take them all, so your widgets and the rows below were redrawn on every frame.
- **Less memory for your wallpaper.** The picture is kept once, on the graphics side, instead of twice.
- **Easier to read titles.** The dark fade on cards with pictures now starts above the words, so a title no longer sits on bright artwork.

### Fixed

- **The same game twice.** A game an app lists twice under slightly different team names shows once, and Up next leaves out the game a section already leads with.
- **Old scores after a restart.** Until a sports app sends its games again, Core shows its last copy, up to 12 hours old, with the scores as they were. A live game from a copy older than 5 minutes now says just LIVE.
- **Cards cut off under many widgets.** With two lines of widgets and large cards, or Glide scrolling, the card you are on now shows whole instead of running off the bottom of the screen.
- **Favourites after changing Home layout.** Switching from Control Room, Now Line or Hive to Rows brings your Favourites and Inputs rows back straight away. They stayed away until something else changed.
- **Back to the widget you were on.** Closing the menu of any widget put the highlight on the first one; it now stays on the widget you held.
- **Rows of your own say 6.** The note on making a new row still said up to 3.

## [0.13.3] — 2026-12-26

### New

- **Stadium Sync channels on Home.** Your live channels as rows: all of them, your favourites, or a row for each group you pick, up to six. A card shows the channel's logo, what is on now and how far through it is, and OK opens that channel in Stadium Sync. Off until you choose rows under Customise › Layout › Rows on Home › Stadium Sync rows. Each row has its own card look (logo, logo and what's on, or the programme's picture), favourites only, order, number of cards and name. Needs Stadium Sync 3.127 or newer with a playlist loaded.
- **Stadium Sync in Continue watching.** Shows and films you are part-way through there join the Continue watching row, newest first, and a title two apps both list shows once. Needs Stadium Sync 3.128 or newer; it can be hidden there like any other app.
- **Stadium Sync's Top X lists on Home.** Each list you pick in Stadium Sync (Settings › Streaming › Posters › TOP X lists) can be a row of its own: its finished covers with no text over them, in the list's own order, and OK opens the title's page there. The lists come from the server Stadium Sync names, at most once an hour, and the last copy shows at once when Home opens.
- **Radio stations on Home.** A Radio row plays your stations in Stadium Sync with one press. Find a station by name in Radio Browser, a free public directory, or type its address; up to 20, in your order, kept in Core's backup.
- **Any card size.** Customise › Look › Card size › Custom sizes the cards on Home itself, as widgets are: Up and Down go from 70% to 180% of Standard in steps of 5, OK keeps it, Back puts the old size back. A row can have a size of its own under Row settings › Custom size. It works in every row, Control Room and Now Line; in Hive it sizes the rows below, as Hive's cells fill the screen. Compact, Standard and Large are still there. Suggested after a tester's report.
- **Eight effects for transparent icons.** Customise › Look › Transparent icons chooses how an icon with nothing behind it is drawn, each shown on Home as you move over it: Soft light (as before, and the default), Outline, Neon, Lifted, One colour, Wake, Etched glass and Reflection. They work in rows, folders, Control Room, Now Line and Hive, on icon-pack art and your own pictures with a clear background, and on every app's icon when Behind icons is Transparent or Logo + glow.
- **Effect colour and strength.** The colour is Automatic, your accent, the app's own or white, and the strength Subtle, Standard or Strong; both also apply to Soft light. An app's own colour is taken from its mark, not from white lettering beside it. All three travel with a shared look.

### Changed

- **Bold focus outlines transparent icons too.** With Bold focus on, an icon with no plate, or a Logo + glow banner, showed only its glow in focus; it now gets the outline every other card has.

### Fixed

- **Rows stay on screen under five or six widgets.** Five widgets wrapped onto a second line and left the row you were on as a strip at the foot of the screen. Five now share one line, and six use two shorter ones.
- **Up next reads over any picture.** Its title sat on the brightest part of a game's poster; the picture is now darkened evenly behind the text.
- **An app is named once.** The line about a card from one of your apps repeated the app's name and the row's, and ran onto a second line.
- **Custom size always shows what it sizes.** It opened over rows that were not on screen: Favourites and TV inputs in Hive, a row that is switched off, or any row with Rows below the layout off. Core now says there is nothing to size and stays in the menu. The highlight also goes straight to the row being sized, or stays on the card you held.
- **Home stays where you are when a look changes.** Changing a card size, or anything else that redraws the rows, while further down Home scrolled it to the top and left the highlighted card off the screen.
- **The Radio row's order is named for what it is.** Its Card order said App's order; the stations are in the order you put them, so it says Your order.
- **The highlight stays put on the rows below a layout.** With Control Room, Now Line or Hive, any refresh while you were on the rows below (a score, a new poster, coming back from an app) moved the highlight to the top bar; it now stays on its card.
- **A removed app row stays removed.** After a restart, a row taken off Home with Remove this row, or switched off under App channels, came back for a while.
- **Progress bars on wide cards are easy to see.** The bar on a Card or Full art card was drawn under the dark fade behind the title; it now sits on top.

## [0.13.2] — 2026-12-25

Fixes to what Home looks like: the time and weather are back in Control Room and Now Line, app icons share one shape in every layout, and banners and Preview text are no longer cut. Checked with 417 Robolectric tests and two emulators; this version has not run on a TV yet.

### Fixed

- **The time and weather are back in Control Room.** The top bar left them out because the Clock widget shows them, but Control Room, where new installs start, has no widgets. It keeps both now, and Now Line, which showed only the time, gets the weather and date back. The top bar also makes room for the whole date beside the weather.
- **App icons look the same in every layout.** An icon with wide empty margins is no longer tiny in rows and folders, a near-black one gets a light plate instead of vanishing, and an icon with a picture behind its logo keeps the picture in Control Room, Now Line and Hive, where it was flattened to one colour. All icons take the shape of the look's cards, and Hive no longer enlarges a small copy. Icon-pack art and pictures you chose are left as they are.
- **Banners are shown whole.** An app banner that is not 16:9 lost its top and bottom, or its sides; its own edge colour now fills the card instead. A picture you chose still fills the card.
- **Text in the Preview column is no longer cut in half.** On short cards the last line of an Up next or Opened card was drawn with its lower half missing, and the time sat on top of the app's logo.
- **Transparent and Logo + glow reach Control Room.** Its tiles kept a dark ground behind clear art whatever Behind icons said.
- **The update card keeps its buttons on screen.** A release with long notes made the card taller than the TV: Update now and Later were pushed off it and OK did nothing. The card now leaves out the last notes until it fits, and says how many more are in the release notes. The release workflow also sends three new and three fixed at most, so the card fits in versions already installed.
- **The top bar comes back.** In Control Room, Now Line and Hive, pressing Back from the second row or lower left the logo, clock and buttons hidden until you moved up to them.
- **Card size works in Control Room and Now Line.** It changed the rows but not the app tiles of these two layouts. Compact and Large now resize them too, and a size of its own on the Favourites row wins. Hive still sizes its cells to fill the screen.
- **The headline keeps its size.** Closing Customise while focus landed on another card could leave the name above the rows at the live preview's small size.

## [0.13.1] — 2026-12-24

A Home for each person, and a Core that keeps hold of the TV: profiles with their own favourites, look and PIN, Undo across all of Customise, rows below every Core layout, transparent icons everywhere, a Simple mode, Google TV's Assistant as a tile, and freeing memory when Home sits idle. Core now notices when Core Keys has stopped or gone deaf and brings it back, opens over Google TV's own Home at start-up, compiles itself after each update, and can compile every app you installed. Checked with 402 Robolectric tests, two emulators and a RockTek box; the Home hold and boot cover are not yet measured on a TV. 0.13.0 was tagged but never published: everything in it is here.

### New

- **Profiles.** Customise › Profiles keeps a Home for each person, up to 6: favourites and hidden apps, layout and look, feed rows and teams, Quick settings and remote buttons. With two or more, a button in the top bar shows who is watching and switches; each profile can have its own PIN. Live TV, the PIN lock and Android widgets stay shared.
- **Undo reaches everywhere in Customise.** Changes on each app's page, remote buttons, Quick settings, folders, feed rows and profiles can be taken back too, not only Home's own settings. Switching profile starts Undo over.
- **Free memory when idle.** When Home sits untouched (10 minutes by default), the screen turns off, a screensaver starts, or 30 seconds after you come back to Home, Core lets go of its own caches and, through its ADB link, stops apps left in the background. It never stops anything playing, apps running a service (downloads, radio, VPN), system apps, the last app you used or apps set to Keep running, and runs at most once every 15 minutes. On by default; Customise › System › Free memory when idle shows the last run. Without a working ADB link only Core's own memory is freed, and Core never asks for one by itself.
- **Rows below the layout.** In Control Room, Now Line and Hive, Down at the bottom of the layout slides it up and brings in your rows, laid out as on Rows: Continue watching, feeds, your own rows and All apps. Favourites and inputs stay on the layout, so they are not repeated. Up from the first row, Back or Home slide back. On by default; Customise › Home layout › Rows below the layout turns it off. Asked for by a tester.
- **Speed up all apps.** Status › Speed up all apps compiles every app you installed for this TV now, over the ADB link from Pair Core with this TV, instead of waiting for Android's overnight pass, which many TVs never reach. It uses `speed-profile`, Android's own choice, rather than full `speed`, which can cost gigabytes on an 8 GB TV; apps already up to date are skipped, so running it again is quick. The count it shows is what Android reports as compiled, app by app: Android answers "Success" for an app it left alone too (37 of 37 on the Google TV test emulator, with 9 compiled). An app with nothing recorded yet loads the profile it was built with and is compiled from that; apps never opened, force-stopped, disabled or built for debugging are left alone. Press OK twice to start: with many apps it can take 20 minutes or more. It shows progress, needs 1.5 GB free and stops if storage drops below that, and leaves Core and Core Keys to the compile after each update. Suggested by a tester.
- **Google TV's Assistant as a tile.** Assistant (Gemini or Google Assistant, the app Core's voice search opens) can be a favourite, sit in rows and folders, open from Quick settings, or go on a remote button, like any app. It shows only where the TV has one.
- **Transparent icons, everywhere.** Icon-pack or your own art on a clear ground (a cut-out logo) now shows as it is in every layout: no tile, plate, frame, edge light or shadow behind it, whatever Behind icons says. Focus shows as the lift and a soft glow in your accent. An app's own art keeps its plate.
- **Matchup cards.** A home feed game with no poster but both teams' badges now shows the two badges on a split field in each team's colour, home on the left, instead of the app's logo. Stadium Sync 3.121 sends badges and no poster for every game (86 of 86 on the test emulator), so its games in Up next and in its own rows now show who is playing. Feeds can send `home_color` and `away_color`; without them the colour comes from the badge. Badges load as posters do, over `https` (an `http` address is tried over `https`), and each team's badge is downloaded once however many of its games are on Home. A card drawn while one badge could not be had is tried again two minutes later instead of staying half-drawn.
- **Setup asks more, or less.** Setup starts with Simple or Full. Full adds Make it yours' four questions, who watches (a profile each) and freeing memory, and the tour shows what is new; anyone who already set Core up sees those once, as What's new. Simple gives a plain Home (Favourites, Continue watching, all apps) and a Customise of 7 essentials with Show all settings under them; Customise › Simple switches it either way.
- **Core keeps the Home button.** Core now checks that Core Keys is running when Home opens, when the TV wakes and every 30 minutes, not only after a restart. A crashed Core Keys stays switched on in Android's list, but Android waits up to 30 minutes to start it again; Core restarts it within seconds. Silent with Keep Core Keys on; otherwise one notification a day. Customise › Status shows the last check and the last fix.
- **Optimised for this TV.** With Pair Core with this TV set up, Core compiles itself and Core Keys for the TV a minute after each update instead of at Android's overnight pass. On the XGIMI-shaped emulator that took cold start from 892–1342 ms to 645–873 ms. Core Keys ships no speed profile, so it is compiled whole (1.6 seconds there). Status says On once Android reports both as compiled.
- **Banners in Control Room.** The numbered sources along the bottom are now 16:9 banner tiles showing what Artwork picks: Core Builds banners, an icon pack, or each app's own TV banner. An app with no banner shows its logo on a dark tile. Up to 5 sources get 160 dp tiles; on a 1080p screen the bus scrolls from 7.
- **Get Stadium Sync.** Score cards open Stadium Sync by default; when it is not on the TV, Customise › Scores now says so and opens Downloader with its code, `1065209`. Without Downloader either, it opens Downloader's Google Play page first; this applies to Downloader codes found by search too.

### Fixed

- **Fewer freezes at start-up.** On a busy device Core could stop responding while its first screen was being drawn. The GPU builds a small program for each kind of gradient, blur and shape the first time it is drawn, and Core had 26 of them built in two frames, or 22 on a new install for a Home that setup covered. The logo in the top bar and in setup took 12 on its own for a picture that never moves: it is now drawn once and kept. Home's parts come in one after another, each once the one before is on screen, and nothing is drawn behind the opening or first-run setup. On two emulators loaded until every one of 20 starts froze, 2 of 20 now do, both waiting for Android itself. Unloaded, the longest drawing step went from 2.6 to 0.9 seconds on a new install; on a RockTek box, where Core never froze, from about 115 to 70 ms after an update.
- **Home feeds survive a restart.** After the TV or Core restarted, a feed whose app answers with nothing until it has run (Stadium Sync 3.121 does) left its rows empty, with only the guide card. Core now keeps each feed's last items in its cache and, until the app answers, shows them read again at the current time: a game that has started since is live, one that has ended since is gone. A copy more than 12 hours old is not shown.
- **Radio named once.** Now playing showed "Anon.FM · Anon.FM": Stadium Sync 3.121's radio, which now shares its playback with Core, names the station as both title and artist. A second line that repeats the first is dropped.
- **No progress bar on games.** A home feed's `progress` now draws a bar only on replays, as the feed spec says. Stadium Sync sends 99 on upcoming games and 100 on results, which drew a nearly full bar on cards that had not started.
- **Ended, not upcoming.** A feed game still marked upcoming after its end time (Stadium Sync's feed goes stale while the app is closed: 23 games, five hours on) now reads "Ended" instead of showing with no time at all, and two hours after its end time it leaves Home. A card with no state that is past its end time reads "Ended" too. A feed's `league` column now counts as its `category`, so Stadium Sync's leagues are found without relying on the subtitle.
- **Search no longer stalls Home.** Search read all of Customise in one go to find settings by name: 390 rows held the main thread for 904 ms on the XGIMI test emulator, the keyboard stuttered as it came up, and on a busy Google TV one slow system read inside it froze Core long enough for Android to report it as not responding. Customise is now read a slice per frame (at most 12 ms each), the last read answers while a new one is under way, and setting results join the list as soon as it is done. A setting found while Simple mode is on now opens in the full Customise instead of on the wrong page, and a result whose row has moved since the read stops at the last matching page instead of pressing whatever row is there now. A Customise page that fails to build is now logged by name, and the read it was part of serves only the current search, so the next one reads again; a read under way stops when Core's screen closes.
- **Voice answers stay open.** Google TV shows some voice results in its own Home, which Core sent straight back to Core; for 10 seconds after the voice button or the Assistant, Core now leaves it there. Status lists the buttons Core Keys acts on; every other button goes straight to the TV.
- **Less Google TV at start-up.** Android starts Google TV's own Home first at every boot, even with Core as Home. Core Keys now opens Core as soon as it starts, from its own copy of the setting, instead of starting Core's whole app just to read it, and covers the screen in dark until Core draws (10 seconds at most). Before, the XGIMI showed Google TV for about 5 seconds.
- **Xiaomi remotes' Home button opens Core.** Their Home button sends All apps; on Xiaomi devices Core Keys now takes it as Home while Core is Home. A mapping you set for that button still wins.
- **Keep Core running also allows auto-start on TCL and Xiaomi.** Their firmware blocks apps from starting on their own and stopped Core Keys in standby; the ADB step now allows it there too.
- **Core Keys passes a key on instead of crashing.** Android stops restarting a service that crashes twice in two minutes; a key or window event that fails now goes to the app as if Core Keys were not there.
- **The App switcher lists apps again without the ADB link.** It used the Recent row's list, which leaves out favourites and hidden apps, so after a fresh install it could be empty; it now uses every app Core opened.
- **An idle Home ticks less.** With no key pressed for 3 minutes, a widget that updates every second (This TV) updates every 5 seconds instead.
- **Home no longer rebuilds its rows behind another app.** An app's Home feed that changed while you were watching something else rebuilt every row unseen; the rows now wait and reload when you come back to Home.
- **Live TV keeps a channel name with a stray carriage return whole.** The playlist is now split into lines the way Core Line splits it, so both name the same channels; checked against Core Line's shared playlist, XMLTV time and ESPN scoreboard fixtures.

## [0.12.0] — 2026-12-20

Customise gets easier: apps open with one of seven animations, any setting can be found by name, every app gets its own page, Menu edits whatever you are looking at, Undo takes changes back, and four questions set Home up for you. An idle Home also does far less work. Checked with 334 Robolectric tests and emulator walk-throughs; not tried on a TV yet.

### New

- **App opening.** Customise › Look › App opening: Grow (the default), Card zoom, Reveal, Zoom, Slide up, Cover drawn by Core, or Fade. Each app can have its own on its page.
- **Find any setting by name.** Customise › Search settings reads every Customise page, so typing "clock" or "opacity" goes straight to the row.
- **A page for each app.** Hold OK on an app › its page: rename it, choose how it opens, or reset it, with its settings grouped in sections.
- **Menu edits what you are looking at.** Menu on a card, row, widget or the top bar opens that thing's settings. Hold Menu, or hold OK on the Customise button, for This screen: every setting for the screen in front of you, in screen order.
- **Undo.** The last 12 changes made in Customise can be taken back from the Undo row at the foot of each page; changes to one row within 4 seconds count as one. Removing a row offers Undo too.
- **Make it yours.** Customise › Make it yours asks four questions (what the TV is for, how busy Home should be, how much it moves, what goes behind it) and sets Home up to match. Each answer is one Undo step and leaves your theme, fonts and colours alone.
- **An idle Home does far less.** The widgets were rebuilt every second, even when not on screen; now only the This TV widget updates each second, and the rest when the minute turns or a key is pressed. The slow background drift redraws 10 times a second instead of 60; it moves at most about 2 pixels a second, so it looks the same. On a Google TV emulator an idle Home used 94% less processor time in Control Room (225 → 14 ticks a minute) and 64% less in Rows with This TV shown (275 → 99).

### Fixed

- **Live TV keeps loading big lists.** A provider playlist or guide that was still downloading after 4 minutes was cut off with "The download took too long." It now gets 5 minutes; a server that stops sending still fails after 60 seconds.

## [0.11.2] — 2026-12-19

Core Keys stops slowing other apps when it has nothing to do, Control Room's program panel paints far less, and setup no longer leads to an unasked TV listings prompt. Checked with 293 Robolectric tests and a fresh setup run on a Google TV emulator; not tried on a TV yet.

### New

- **Core Keys switches itself off when nothing uses it.** While any accessibility service is on, apps built with Jetpack Compose (Stadium Sync among them) do extra accessibility work: on a Google TV emulator Stadium Sync started 38% slower (578 → 795 ms) and used 16% more main-thread time with Core Keys on. After a day with no remapped buttons, Home button takeover (only while another Home app is the TV's own), start-up action, scene, stats card, Settings key press or HDMI auto-switch in use, Core asks it to step aside and Remote buttons shows it as resting. Setting up any of those brings it back, at once with the adb grant. On by default: Customise › Remote buttons › Switch Core Keys off when unused. Reported by Stadium Sync's developer.

- **Control Room paints its program panel once.** The big panel in Control Room (the default layout for new installs) filled itself with the accent colour and a dark base before drawing the picture over both, then shaded all of it, clear part included. Now the frame is a ring, the base is drawn only under a picture with see-through parts, and the shade only where it shows: on an emulator the share of the screen painted five or more times fell from 32% to 11%. The frame's cut corners are smoothed a fraction of a pixel differently; nothing else changes. The background also skips its black fill under an opaque wallpaper, and Core reads its font files only while a custom font is chosen.

### Fixed

- **No TV listings prompt after setup.** Finishing or skipping first-run setup could still bring up Android's TV listings permission prompt on Home, even when Continue watching's listings choice was left alone in setup. Setup is where it is offered; after that Core asks only when Continue watching is turned back on in Customise.
- **HDMI auto-switch no longer keeps Core Keys on for nothing.** Auto-switch is on by default (Consoles), so it now counts as in use only with a console plugged in and named over HDMI-CEC, or once it has switched; Any device and Chosen inputs count while the TV has those inputs. A console plugged in while Core Keys is resting brings it back at the next return to Home.

## [0.11.1] — 2026-12-19

Finished games play their replay in Stadium Sync. Checked with 288 Robolectric tests; not tried on a TV yet.

### New

- **A finished game opens its replay.** OK on a finished game in the Scores row or widget now looks in Stadium Sync's home feed for that game's replay card, the one naming both teams within a day and a half of kick-off, and opens it, so Stadium plays the replay; with no replay card it opens the result card, and with neither, Stadium's home screen as in 0.11.0. A live game with no Live TV channel opens Stadium's live card for it the same way. Works for games Stadium puts in its feed; the same goes for Core Line when it is the chosen app, though Line sends no feed today.

## [0.11.0] — 2026-12-19

Live TV grows catch-up, reminders, last channel, search and locked groups; app feed rows such as Stadium Sync's gain their own Games settings; score cards open Stadium Sync; and transparency and artwork settings reach every layout. Checked with 286 Robolectric tests and a fresh install on an emulator shaped like the XGIMI (setup, Home, Customise: no crash, no ANR); not tried on a TV yet.

### New

- **Games settings for app feed rows.** Hold OK on a row from an app's home feed (Stadium Sync's, say) › Games: switches for Live, Upcoming, Results and Replays (hide Results to keep scores from spoiling a recording); Upcoming window (Any time, Today, 3 days or 7 days); Favourite teams, typed once and used in every feed row, whose games go first marked ★, with Favourites only per row; Cards in this row (10, 15 or 20); Rename row; and, with A row per league on, League row order (the app's, A to Z, or most live games first). Every setting is per row and off until changed, so a row shows what it did before. Works with what Stadium Sync already sends; checked with Robolectric against a stand-in feed, not yet against Stadium Sync on a TV.
- **Score cards open Stadium Sync.** OK on a game in the Scores row or widget still plays its channel in Live TV first; when there is none it now opens Stadium Sync, and Core Line only if Stadium Sync is not installed. Customise › Scores › Score cards open switches the order. Core opens the app, not the game: Stadium Sync has no link to one game yet. Asked for by Stadium Sync's developer.
- **Catch-up in Live TV.** Right on a channel in the guide lists its programmes. When an Xtream provider keeps catch-up for the channel (`tv_archive`), earlier programmes within the days it keeps show as Catch-up and OK plays one from its start, as does OK on the programme on now. The link names the start in the server's own time zone. A lineup saved before this update gains catch-up at its next reload (every 12 hours, or Reload channels). M3U playlists have no catch-up yet.
- **Live TV reminders.** OK on a later programme sets a reminder, OK again clears it. A minute before the start, Core shows it over Home with a Watch button, or, while another app is in front, as a toast plus a notification that opens the channel (only if notifications are already allowed; Core doesn't ask). Timed by Core while it runs, with an inexact alarm behind it, so a reminder can come late if Android stopped Core. No new permission.
- **Locked channel groups.** Customise › Live TV › Locked groups (behind the PIN when one is set) locks any group, and Lock adult groups locks those named Adult, XXX, Porn, Erotic or 18+, ones the provider adds later included. Off until turned on. A locked group's channels stay off Home, Favourites, Recently watched, number entry, Last channel and search; with a PIN they show in the guide marked PIN and open with it until the guide closes, without one they are hidden.
- **Search the guide.** Search (top of the categories, or the remote's Search key) finds channels by name, then channels with a programme still to finish whose title matches, ignoring case and accents. Only programmes the guide has already loaded are searched.
- **Artwork for each app, from one list.** Customise › Apps › Artwork › Change an app's artwork lists every app A to Z with the art it shows now and, under its name, where that art comes from (the pack in use, Custom, or the app's own), apps in folders or hidden from Home included. Long names stay whole. OK opens the same picker as holding OK on an app, and after a pick you are back on the list for the next one.
- **Watch in Janky.** With Janky installed, Customise › Live TV › Watching gains Watch in Janky, which opens it (a PIN on Janky still applies). Janky takes no stream link from another app, so Core cannot hand it the channel: add the same playlist under Janky's Manage IPTV and pick the channel there. Janky's link handling was checked on the Android TV emulator against Janky 0.95.61; the shortcut itself has not been tried on a TV.
- **Apps your icon pack misses.** With an icon pack in use, Artwork shows how many apps it has no art for (Not in Core Builds banners, say) and lists them, so you can pick art for each.
- **Copy art from a pack.** Artwork › Copy art from a pack gives every app a second pack covers that pack's art in one press. Apps it has nothing for, and apps with artwork you picked, stay as they are. Each copied app shows under Custom artwork.
- **Put every app back.** Custom artwork gains Put every app back, which returns every app to its default artwork after a confirm.
- **Last channel.** The remote's Last channel key in the guide, or 0 on its own, plays the channel watched before the last one; pressing it again swaps back.
- **Line draws Core Builds glyphs.** Line shows square icons on every card, so with Core Builds banners as the artwork it fell back to each app's own icon. With the Core Builds Glyphs Pack installed it now takes that pack's glyphs; every other look keeps the banners. Seen on the Android TV emulator (API 34).

### Fixed

- **A locked channel group needs the PIN from Home too.** OK on a score card whose game is on a channel in a locked group played the channel without asking; so could a Live TV card on Home whose group was locked after the card was made. Both now ask for the PIN, as the guide does, and without a PIN a score card for a locked channel opens your sports app or names the networks instead.
- **Reminders in the same minute both stay.** Every reminder notification used one id, so a second one replaced the first in the TV's notifications; each programme now has its own.
- **On TV now follows the TV's parental controls.** With them on, the row leaves out channels locked in the TV's settings and programmes whose rating the TV blocks; a rating that doesn't read counts as blocked.
- **Transparent and Glass reach icon-pack banners.** In Rows, Behind icons set to Glass, Transparent or Logo + glow still drew every banner on the solid night plate. An icon pack's banner is mostly clear (Core Builds banners are 7% opaque), so the plate showed as a dark box. Pack banners now follow Behind icons like icons do; an app's own TV banner, which fills its card, is unchanged, as is Solid.
- **Behind icons and Card opacity work in Control Room, Now Line and Hive.** Both settings only reached Rows, so in the other three layouts (Control Room is the default for new installs) changing them did nothing. The layouts' app tiles and Hive's app cells now take their resting fill from Behind icons (Solid: slate, as before; Glass: frosted; Transparent and Logo + glow: none) and their resting opacity from Card opacity. A focused tile still fills with the focus colour, and widget cells stay whole.
- **Live TV's tile no longer turns black in focus.** In Control Room and the other layouts' tiles, a logo too close to the focus colour is redrawn in the tile's ink. That treatment also hit Android TV's Live TV banner, an opaque blue card, and painted all of it black. Pictures that carry their own background now keep their colours; only logos on a clear background are redrawn. Seen and measured on the Android TV emulator (API 34); not yet checked on a TV.

## [0.10.1] — 2026-12-17

The first published 0.10 build. `launcher-v0.10.0` was tagged but never published; 0.10.1 is that build with eight fixes from review, so the notes below are everything since 0.9.1. The eight: the adb repair after a restart or update puts back only what the restart undid, and runs as a background job instead of inside the start-up broadcast; a remembered Wireless debugging port that stops letting Core in is searched for again; screensaver Off puts back the previous screensaver and whether it was on; Control Room's live HDMI preview lets the input go when focus leaves it, Home stops or the setting is turned off; media app libraries load side by side with a 5-second limit; a widget waiting on Android's permission or setup screen survives Core being recreated; and at most 40 resting cards keep a cached picture in the GPU's memory. None of the eight has been tried on a TV yet; 10 Robolectric tests cover the screensaver, the repair record, the card budget and the waiting widget. It also reads the first cached card picture before spreading the rest over four threads: on the 0.10.0 commit the unit tests aborted, because Robolectric's desktop build of Android graphics crashes when the one-time setup for reading image files starts on four threads at once.

### New
- **Honeycomb switch.** Customise › Background › Honeycomb turns the faint hexagon pattern over the background off.
- **Core Builds logo: Adaptive, Classic or Off.** Customise › Top bar › Core Builds logo. Adaptive (the default) tints the mark and "Builds" from the wallpaper or Core Motion scene, lifted to stay readable, with a soft shadow over bright pictures.
- **Built-in adb, faster and self-repairing.** Core remembers the Wireless debugging port that worked and tries it first instead of searching each time; when that port no longer lets Core in, it searches again. adb commands gains Test connection (which way Core reached the TV, and how long it took), Run all missing commands, and Keep Core running (takes Core and Core Keys off the TV's battery saving list). Once paired, Core puts back a command a restart or update undid, a few seconds after the TV starts, but never one you turned off yourself while the TV was on, Core Keys while Keep Core Keys on is off, or the Home role while another launcher you picked (Projectivy, Monet) is the TV's Home.
- **What the TV is outputting.** The This TV widget shows the screen mode (for example 3840×2160 · 60 Hz · HDR10, HLG), says when the box sends less than the TV can show, and warns when Android reports the TV is running hot and slowing down.
- **Core in its own language.** On Android 13 and later, System › Language sets Core apart from the TV: English, Deutsch, Español, Français or Português.
- **On TV now.** A row of what is airing on the TV's own channels (antenna, vendor and app channels written to Android TV's guide); OK tunes the channel.
- **Media app libraries.** Apps that share their library with launchers (music, podcasts, audiobooks) get a row; OK plays the item and opens the app. Apps that only answer callers they know are skipped. Core asks up to 12 apps side by side and waits 5 seconds at most; after the first time, Home gets the rows already read while newer ones load. Customise › Home rows › Media app libraries.
- **Android widgets.** Customise › Widgets › Add an Android widget puts another app's widget on Home, in a corner or the centre at three sizes. Android asks the first time whether Core may add widgets; TVs that leave that screen out say so. A widget still waiting on that answer or on its own setup screen is added even if Android closed Core meanwhile.
- **Folders.** Hold OK on an app › Add to folder puts it in a named folder: one card in All apps with a 2×2 preview of its apps, or its own artwork (Default, an icon pack or an image). OK opens the folder over Home; Back closes it and returns to the card. An app sits in one folder at a time; a removed app keeps its place and comes back to it when reinstalled. Customise › Rows lists folders under My rows to rename, refill or delete. Backups include folders.
- **Six My rows.** Customise › Rows › My rows now holds up to 6 rows of your own (was 3).
- **Core screensaver.** Customise › Background › Screensaver: with Core's adb grant it is an On/Off switch that makes Core Builds the TV's screensaver (Off puts back the screensaver from before, and whether the screensaver was on at all); without it, it opens the TV's screensaver settings where there are some. It shows Home's background (Core Motion, the wallpaper drifting slowly, or Core's glow) with the time and date. Run all missing commands never switches it on.
- **Fresh when you come back.** About every half hour while there is a network, Core reads followed scores, the Live TV lineup and app updates in the background, so Home opens with them already in.
- **Live input preview.** In Control Room, resting on an HDMI source shows that input live in the Program monitor. It lets the input go as soon as focus leaves the source, another app comes in front or the setting is turned off. Customise › Inputs › Live input preview.

### Fixed

- **Restore settings, Use a look and font picking no longer loop on Google TV.** With no backup of Core's own in Downloads, Restore settings asked Android for a file; Android's photo picker took the request although it only returns photos, handed it to a Files app the TV does not have, and the two stacked 66 screens over Home in 5 seconds. Core now leaves the photo picker out unless it asks for an image, and lists the apps that can return a file (File Manager +, MiXplorer) or says there are none.
- **Logos fill their tiles in Control Room, Now Line and Hive.** The source tiles, Now Line's app dock and Hive's cells drew each app's art at a fixed small size with its empty margins, so an icon-pack banner's logo came out about a third of the tile. They now cut the empty margin and give the logo the tile's free space.
- **Logos adapt to their tile.** Every logo in a row covers about the same area, so a square icon no longer dwarfs a wide wordmark beside it. On a focused tile filled with the accent colour, a logo too close to it is drawn in the tile's text colour, so a blue logo stays readable on cyan. Control Room's sources and Now Line's dock size their tiles to the screen: wider with few apps, narrower before they would have to scroll.
- **Adaptive icons on Core's own plate.** For an app with no banner, Core keeps its adaptive icon's logo layer and background colour, and the layouts draw the logo on a hex-cut plate of that colour instead of the TV's circle or rounded square.
- **Live TV finds more players.** Channels with .m3u8 links now go out as `application/vnd.apple.mpegurl`, the type VLC and most players declare, so the Open with list and the chosen player match. Play with lists players by app name (MiXplorer, not "Download"), includes players that only take HLS, and leaves out Google TV's placeholder.
- **After an update, Core comes back.** Updating Core used to leave the TV on Google TV's Home. Core Keys now watches for Core's update to finish and opens Core again; after its own update Core switches Core Keys back on as it does after a restart.
- **Every app channel shows.** Home showed at most 8 rows from apps, Live TV and Scores together, so with a few leagues followed an app's own channels (Stadium Sync's leagues) never appeared. The limit is now 24; any row can still be hidden.
- **Cards show which app they are from.** Control Room's Preview cards and Now Line's timeline cards showed a blurred copy of the app's banner where its logo belonged. Cards with no programme picture now show the app's logo: large at the right on wide cards, small beside the eyebrow on narrow ones.
- **Core Keys follows the app you are in.** A button set differently for one app used the everywhere setting on the first press after leaving Core: Core's Customise closing in the background told Core Keys that Core was still in front. Per-app scenes and Auto-switch's "only from Home" read the same wrong app. Core Keys now takes the front app only from a window coming forward, and its own Quick settings sheet no longer counts as an app.
- **Switching layout with Customise open stays in the preview.** Picking a Home layout while Customise was open drew the new layout full size over the menu instead of in the shrunken live preview.
- **Performance keeps what Auto learned.** Passing back through Auto on the Performance row (four presses of OK) wiped the step down Auto had taken after slow frames. Changing the setting now keeps it; hold OK on Performance to start over from the TV's hardware. A slow frame is now two refresh periods of the TV's display (33 ms at 60 Hz, 40 ms at 50 Hz), not a fixed 33 ms.

## [0.10.0] — 2026-12-17

Tagged (`launcher-v0.10.0`, commit `d019e1b`) but never published. Everything in it ships in 0.10.1.

## [0.9.1] — 2026-12-15

### New

- **Hold OK on Scores to change it.** On the Scores widget or a score row, hold OK for Leagues, Rows on Home and All Scores settings, ahead of the usual move, style and remove options. On Hive, hold OK on the Scores cell for its settings.

### Fixed

- **Scores shows only games near today.** The widget and rows listed every game ESPN returned, some weeks ahead (66 games on one test). They now keep live games, games starting within the next 24 hours and finals from the last 24 hours; a game still marked as not started 6 hours after its start time is dropped.
- **Down from the clock reaches the widget under it.** With free widgets on two lines, Down skipped the lower widget and went to the first row. Up and Down now move between widgets stacked one above the other, and Up from the first row goes to the lowest widget.

## [0.9.0] — 2026-12-15

### New

- **Live TV.** Customise › Live TV takes an Xtream Codes login (server, username, password) or an M3U playlist with an XMLTV guide link; a pasted Xtream `get.php` link signs in as Xtream. The guide lists categories, channels with what's on now, and the selected channel's next four programmes. OK hands the channel to the player you pick under Play with (Ask each time by default): any app that opens video links, such as VLC, or Stadium Sync once it accepts them. Hold OK adds a favourite; 0–9 jumps to a channel number. Up to 4 rows on Home (Favourites by default; Recently watched or any category) show each channel's current programme with progress, and end with an Open the guide card. A remote button can open the guide (Live TV in the button list). Core only talks to the provider you add, over http or https; the password stays on the TV and is not in the settings backup. An M3U guide is read again every 6 hours, or sooner when it is about to run out. See `docs/NETWORK.md`.
- **Scores.** Customise › Scores (off by default) shows today's games from ESPN's public scoreboard, the source Core Line reads, for 9 leagues you can pick from (NFL, college football, NBA, men's college basketball, NHL, MLB, Premier League, MLS, WNBA). A Scores widget steps through the games in progress, a new one every 6 seconds; up to 6 Home rows show one league each, live first. OK on a game plays its channel in Live TV when your provider carries one of the game's networks, else opens Core Line, else names where it is on. Core reads a league once a minute while it has a game on, every 5 minutes before one starts, else every 30 minutes, and only while Home is in front. See `docs/NETWORK.md`.
- **Updating Core updates Core Keys too.** When Core Keys is installed and the feed has a newer one, Update installs Core Keys first, then Core: Android asks you to confirm each. If Core Keys does not take, Core's own update still goes ahead and says why. Core Keys is never installed by this when you don't have it.

### Fixed

- **Less repainting while moving focus.** With the Core Builds, Wallpaper or Void background, every move started an invisible 280 ms backdrop fade that stopped Home's background from being cached, so the GPU repainted every full-screen layer on each frame. The fade now runs only with Focused app, where it shows. Measured on the emulator only; not yet timed on a real TV.

## [0.8.0] — 2026-12-14

### New

- **Three Home layouts of Core's own.** Customise › Layout › Home layout now offers Control Room, Now Line and Hive beside Rows. Control Room: a large hex-cut Program screen shows the app in focus, what it has on and ON AIR while it is live; a numbered row of sources (your favourites, the TV's HDMI inputs and All apps) runs underneath, Left and Right cut between them and OK takes one; Up next and Continue watching sit in a Preview column beside it. Now Line: a timeline with a NOW line and an Ember diamond in the middle, what you watched to the left, what your apps have coming up to the right at their times, the focused one named large above and your apps in a dock below. Hive: apps, inputs and the Clock, This TV and Up next widgets as cells of a honeycomb; the focused cell grows and takes an Ember diamond. Hold OK (or Menu) on an app in any layout for its options.
- **Control Room for new installs.** A new install opens on Control Room. An install from before 0.8.0 keeps Rows until another layout is picked.
- **What you opened fills the empty side.** When no app offers Continue watching or Up next, Now Line's left and Control Room's Preview column show the apps last opened from Home in the past day, newest first, with how long ago.
- **A logo on the Program screen.** An app with no picture of its own shows its logo on a glow of its colour, in place of a blurred copy of its banner.
- **Cuts and a rising headline.** Control Room wipes to the new source as you move along the row; Now Line's headline rises into place. Neither runs on Light or with animations off.
- **Pick a layout in setup.** First-run setup has a Home layout step after the look.
- **The Core Builds colour theme.** The mark's own colours: Core blue to violet, with Ember diamonds, and the Core Signal focus line drawn in the mark's gradient. New installs start on it; an install from before 0.8.0 keeps the theme it had. The mark's violet and Ember join the custom focus colours.
- **Diamonds setting.** Customise › Look › Diamonds: the mark's diamond in Ember, in the focus colour, or off.
- **Leagues for app rows.** Hold OK on a row from an app's Home feed, such as Stadium Sync's Upcoming, and pick Leagues to keep only the leagues you choose (a college basketball row, say) or give each league its own row. The filter runs on every game the app sends, before the 20-card cap. Apps can name the league in a new `category` column; until then Core reads a subtitle that looks like a league (`NCAAB`), never a score.
- **Hex-cut panels.** In the Core look, Customise, App options, Quick settings and Core's dialogs take the mark's hex cut, as the cards do.

### Fixed

- **Recent apps on a remote button now opens the App switcher.** Google TV has no recents screen of its own, so a button mapped to Recent apps did nothing. On a TV it now opens Core's App switcher, and Recent apps is no longer offered there beside it.
- **The App switcher shows apps straight away.** Without Core's ADB link it waited up to 30 seconds for the TV's "Allow debugging?" answer with an empty list; the apps Core opened now show while it asks.
- **The layouts' clock moves on.** The Hive clock cell and Now Line's NOW time stayed at the minute Home was built; they now follow the clock without rebuilding the screen, so focus stays put.
- **Hive rows stay even.** 14 cells were 4, 5, 4 and one cell hanging underneath; rows now come out even (14 is 5, 4, 5) and always interlock.
- **Layouts follow the speed setting.** On Light the layouts' focus lift is set at once and the Program screen's glow is flat; on every tier the lift is drawn on a hardware layer while it moves.

### Changed

- **The amber colour theme is called Amber.** It was Ember, the name of the mark's diamond colour.

## [0.7.0] — 2026-12-14

### New

- **Five looks, each with its own cards.** Customise › Look › Theme now offers Core Signal, Studio, Depth, Line and Core Classic, and each changes the card shape, how focus shows and the layout, not only colours. Core Signal (the default): hex-cut cards cut on the mark's 30° slope, a line of each app's colour along the top edge, an accent line traced round the focused card, a mono signal rail in place of the large name, and Ember diamonds on the rail and the focused row. Studio: square-cornered full-art cards, names in mono caps and four corner brackets on focus. Depth: frosted cards with 24 dp corners, centred rows and a violet-and-Ember glow under the focused card. Line: no card plates and icons instead of banners, with an accent bar under the focused icon. Core Classic is the 0.6 look. Studio, Depth and Line replace Google TV style, Apple TV style and Minimal; a saved choice carries over to its new name.
- **Card shape.** Customise › Look › Card shape puts one shape on every look: Look's own (the default), Hex-cut, Rounded, Sharp, Glass or None. Glass and None take the icon plate and the widgets with them. Reset this page puts it back to Look's own.
- **Widgets on Home for new installs.** A new install opens on the widget dashboard (Clock & weather, Now playing, This TV, Up next) above the rows. An install that stored widgets off keeps them off.
- **Button hints switch.** Customise › Layout › Button hints (shown while App name above the rows is on) turns off the "OK to open · Hold OK for options" line under an app's name, keeping the name and what it is ("TV app", an input's device). On by default. Share this look and Saved looks carry it.

- **App switcher.** A new Quick Settings tile, and a remote-button action, list the apps open on the TV, newest first: OK switches to one, Right stops it. **Stop all and clear cache** force-stops every open app and clears every app's cache in one press, then says how much memory and storage came back. Core, the keyboard, accessibility services, Home apps, voice search, Core EQ and system apps always keep running. It works through Core's ADB link to the TV (Customise › Status › ADB); without it, the tile lists the apps Core opened and links to that setup.
- **Live preview while customising.** Customise › Layout › Live preview, on by default: opening Customise shrinks the whole of Home, top bar and widgets included, into a framed small screen beside a narrower menu, so every change shows on the full launcher as you make it. Each change flashes the frame in your accent colour and names itself under the screen, e.g. "Edge fade · Long". Off brings back the menu laid over a dimmed Home.
- **This TV widget frees memory.** Select the widget and press OK: Core stops the apps left running in the background (voice search, Core EQ, the keyboard and accessibility services stay) and says what came back, e.g. "Stopped 2 background apps. Freed 77 MB · memory 64% → 51%". It uses Core's adb access, like Open apps; without it, OK says what to turn on. Under 1 MB back reads "Nothing to free".
- **The preview points at what a page changes.** Top bar, Background, rows and Widgets pages light their part of the small screen and dim the rest; Background pages fade the rows and top bar so the picture shows. Browsing a list of themes or wallpapers names the focused option under the screen.
- **Peek.** In Customise, Left (on a row where Left changes nothing) or Play/Pause grows Home back to full size and moves the menu aside. Any key brings the menu back.
- **Theme and font changes fade in.** Changes that rebuild Home crossfade from the old look instead of cutting. Off when Animations is Off.
- **Customise pages say what they are for.** Look, Background, Layout, Top bar and Apps open with a line about what they cover. The Home screen page puts a dot on each area you have changed. Look, Background and Top bar end with **Reset this page**, which puts that page back to how Core comes and leaves favourites, widgets and your weather place alone.

### Fixed

- **Widget lines no longer cut off.** On a real 1080p projector the clock's weather line ended at "low …" and This TV's network figure at "kb/…". The clock now shows the sky's symbol, the temperature and the day's high and low, and keeps the sky's name for when there is no high and low; This TV puts the CPU clock and the network on lines of their own. Any widget line too long for its widget now shrinks, down to 10 sp, before it is cut.
- **Customise stays where you were.** Changing a font, the text size, text or surface tone, high contrast or the colour theme rebuilds Home, and Customise came back on its first page. It now comes back on the same page with the same row focused, and stops one page short if that page has changed.
- **Rows sat on the headline in the preview** when Home started straight into Customise (after a theme change, for one). The small screen now shrinks every layer about the same point once the rows have settled.
- **Customise no longer turned effects down on slower TVs.** The live preview redraws all of Home on every change, and Core's frame watcher counted those frames as Home being slow: on the XGIMI it switched Home to lighter effects mid-Customise. The watcher now pauses while Customise is open and for 2 s after it closes.
- **Glance line steps aside for widgets.** With widgets on Home the glance line under the top bar no longer shows; the widgets carry the weather, what's playing and what's up next. Customise › Top bar › Glance line says so while it is off for that reason.

## [0.6.0] — 2026-12-13

### New

- **adb commands with no computer.** Customise › Advanced › adb commands › Pair Core with this TV (also under System › Core on this TV) pairs Core with the TV's own Wireless debugging, once, the way a computer would (TLS 1.3 and the 6-digit code, SPAKE2 as adbd does it). Core then runs the four commands itself: Change TV settings, Core Keys service, Now playing and Default Home app. First-run setup has the same step under adb commands. Developer options must be on; Core says how if they are not. With Core Keys on, a code box sits over the TV's pairing screen, low on the left so the code stays readable, because leaving that screen ends the pairing; Up and Down set each digit, or type it with number keys. Core's key for this is made on the TV and sealed with an Android Keystore key. Where the TV turns Wireless debugging off after a restart, Core switches it on for one command and off again after, once it has the settings permission. Android 11 TVs work only if the system lets Core reach the TLS export it needs; Core says so if not. Not yet tried on a real TV; checked against a stand-in pairing server and published HKDF and curve test values.
- **Core Keys joins the accessibility list instead of replacing it.** The Core Keys service command now adds Core Keys to the services already on (Button Mapper and the like stay on), both when Core runs it and when the adb commands page shows it.
- **Double press and per-app remote buttons.** Customise › Remote buttons › a button now has Double press (two presses within 0.3 s) beside Press and Hold. Set for one app gives the button other jobs while that app is in front: its own Press, Double press and Hold win there, and any left As everywhere keep the everywhere job. A single press waits 0.3 s only on buttons with a double press set. Mappings saved by 0.5.1 and earlier read as before.
- **Stats card over any app.** Quick settings › Stats, or Customise › Advanced › Stats, puts a small card in the top-left corner over every app: RAM used, the fastest core's clock, temperature and network down and up, once a second. Off by default, and it needs Core Keys, which draws it. Each reading shows only where the TV lets an app read it; a file the TV refuses once is never tried again. On the test emulator: RAM and network, no clock (it reports 0 MHz) and no temperature (blocked).
- **Bluetooth tile.** Quick settings has a Bluetooth tile that opens the TV's Bluetooth devices and pairing.
- **Keep Continue watching tidy.** Continue watching › Keep shows for (Always, 7, 30 or 90 days) drops a show not watched for longer, and Started shows only keeps watchlist and next-episode entries out. A feed's games always stay. Both go with the row's other settings into a backup.
- **Customise › Advanced.** Tune this box, the performance tier, the adb commands with pairing, and the stats card move into one Advanced group at the end of Customise, so the everyday pages hold everyday settings. System keeps updates, backup, setup and reset.
- **Home widgets.** Customise › Layout › Rows on Home › Widgets puts Core-drawn widgets on Home, in a hub above all the rows: Clock & weather (time, date, today's high and low and the next 3 hours from Open-Meteo), Now playing (OK plays or pauses), This TV (RAM, CPU clock, network, free storage) and Up next (live and upcoming games and shows from apps' Home feeds; OK opens the first). Each is drawn for what it shows: the clock as large type in the look's headline face, Now playing and Radio over their app's art with level bars that move while it plays, Up next over the first show's poster, This TV with bars for memory, heat and storage. Hold OK on one › Look: Card, Glass, or No box (straight on the wallpaper, like a desk clock); the clock starts with no box and This TV on glass. They take the current look's corners, colours and type. They update once a second while Home is in front, and stop when it is not. Off by default. The hub lays them out for you: one line under the top bar, lined up with the rows (left, centre or right), narrowed to fit down to 70% and wrapping only past that, full height so every line of text stays; the headline sits between the hub and the rows. Widget style draws the hub one of three ways: Shapes (the default: the clock bare in serif, Now playing and Radio beside an art tile, This TV around a hexagon gauge, Up next on its poster, one accent hairline under them), Strip (one shared panel with an accent top edge and dividers) or Masthead (no boxes, each widget a column after a thin rule). Widgets sit › Anywhere frees them. Free widgets keep their own Card, Glass or No box look. Widgets are not a row, so Row order and the Layout row count leave them out.
- **Radio widget.** Follows one music app you pick (Stadium's Music & Radio, Spotify, a radio app): its track and artist while that app is playing, else the app's name. Track names need an app that shares what it plays with Android (a media session), as Now playing does; Stadium Sync 3.92 does not yet, so Radio shows its name and opens it. OK plays or pauses, or opens the app; hold OK for Next track, Previous track and Music app for Radio. It controls the app with the same media keys a remote sends; Core plays nothing itself and stores no account. Not in the first set; picking a music app adds it.
- **Move things anywhere on Home.** Hold OK on a widget › Move and resize: the arrows slide it (holding an arrow goes 3 times faster), OK switches to size (70 to 180%, text included), OK again puts it down, Back puts it back. Moving one widget takes them all out of the hub, each starting where it sat. Free widgets stay above the rows: none goes lower than 74% down the screen, the rows start under the lowest one and move live as it moves, and the headline narrows or steps aside rather than sit under one, so a widget never covers a row or the headline. Hold OK on any row › Move up or down the screen leaves open space above it, in 16 dp steps up to 480 dp. Customise › Top bar › Move the top bar tries six places with the arrows: top or bottom, each left, centre or right; at the bottom, Down from the last row reaches it. Places are kept as shares of the screen, so they hold on 720p and 4K. A widget added later takes open space instead of covering one already placed, and spots saved by an earlier build that overlap are moved apart once.
- **Top bar network and Bluetooth buttons.** The network and Bluetooth icons in the top bar take focus like Search, Quick settings and Customise: OK opens Android's Wi-Fi and network settings or its Bluetooth settings (Android's main Settings on a TV with no Bluetooth page of its own). Bluetooth now stays in the bar while off, dimmed, so it can be turned on from there.
- **Changed settings show, and reset with a hold.** A setting moved off Core's default has a small accent dot by its name; hold OK on it to put the default back. 63 rows across Look, Colours, Background, Layout, Rows on Home, Row settings, Continue watching and the top bar have it. On a row that changes Home in place (a value or a switch) the scrim lifts and the panel turns to glass, so the change shows on Home as you step through it; page links bring the full panel back. Hold OK on the network or Bluetooth button opens the top bar's settings, as holding OK already does on rows, widgets, the logo and Customise.
- **Saved looks.** Customise › Look › Saved looks keeps three looks. Each slot holds Home's whole set-up (theme, colours, background, rows, widgets, top bar); Wear this look puts it back in one press. Hidden rows, the weather place, the Radio app and the Home button stay as they are on the TV. A custom wallpaper image is not kept in the look.
- **Split rows.** Layout › Rows sit › Split puts Continue watching under the top bar and every other row at the bottom, with the wallpaper open between. Rows too tall for the screen leave no gap and scroll as Fill does.
- **Full art Continue watching.** Continue watching › Layout › Full art: 16:9 cards two and a half across, the show's name in the headline face over the art, the app as a small accent label above it.
- **Logo + glow.** Look › Behind icons › Logo + glow: no plate behind an app's icon, and focus blooms a soft accent light behind it instead of a ring. A banner card lifts on an accent halo. Per row too, under Row settings.
- **Glass behind the all-apps grid.** Layout › Behind the grid (shown while All apps is a grid): Nothing, Glass (a frosted pane with a soft light along its top edge and a bright rim) or Clear (a faint tint and a hairline edge, the wallpaper showing through). The cards stay lined up with the rows above. Share this look now carries it, with Widget style, each widget's look and where the top bar sits.

### Fixed

- **Widgets fit their text.** An empty widget's note was cut off mid-sentence; the notes are shorter in all five languages and the first line may take two lines. A small free widget kept full padding and clipped its last line; padding now shrinks with the widget. This TV's gauge headline sits snug on the figures under it. Now playing without access says where to turn it on, and OK opens that page.
- **One clock, more rows.** With the Clock widget on Home, the top bar leaves out its own time, date and weather. Under the hub the headline is one line with no label, and hub widgets are 16 dp shorter, so a second row shows under them on a 1080p TV.
- **Wi-Fi icon shows a dropped connection.** The network icon read Wi-Fi as connected as long as the TV was joined to a network, so a router with no internet behind it still showed full bars, and a drop while an app was open showed only after the next network change. It now reads the network the moment Home comes back, shows Wi-Fi with a mark in the warm colour when the network reaches no internet, and the crossed-out icon when there is no network.
- **Core is Home leaves your launcher alone.** With Core Keys on, Core is Home (on by default) sent Home to Core even when another launcher, such as Monet or Projectivy, was the TV's chosen Home app. It now acts only when the TV's Home is its own launcher (Google TV, Android TV) or Core, and says "Off while Monet is the TV's Home app" otherwise. Found on a RockTek with Monet.
- **Smoother Continue watching.** The cards and the large preview built their poster shader and fades again on every frame they drew, and the sweep built a new gradient each frame; each is now made once per poster, size and colour, and the sweep slides one. The hex badge on a focused card does the same. The stats card finds the TV's CPU and temperature files once instead of every second, stops reading one Android refuses, and is now as wide as its longest line, so a fast download (shown in Gb/s from 1000 Mb/s) no longer cuts off the upload figure.

## [0.5.1] — 2026-12-11

### New

- **Choose which apps fill Continue watching.** Hold OK on a show and choose Hide [app] from this row, or switch apps on and off in Customise › Layout › Row settings › Continue watching › Apps in Continue watching. A hidden app's shows stay out of the row; the app and its own row on Home stay. That page lists every app with shows there, hidden ones included, so any can come back.

### Fixed

- **Default Home app shows On when Core holds the Home role.** System › Core on this TV › adb commands read Off on a Google TV where Core held Android's Home role but Google TV's own launcher still answers the Home button. The row now reads the role itself, which is what its command sets.

## [0.5.0] — 2026-12-11

### New

- **Rows of your own.** Layout › Rows on Home › New row: name it (up to 24 characters), pick its apps in your order, and it goes in under Favourites. Up to 3 rows. Each has the same Row settings, Row order and Move as the built-in rows, plus Rename and Delete row (OK twice; the apps stay installed). A hidden app never shows in one. A backup carries them; a shared look does not.
- **Status icons in the top bar.** Network (Wi-Fi in 1 to 3 bars, Ethernet, or an amber "no network" icon) and Bluetooth while it is on sit before the clock. Each has its own switch in Customise › Top bar, both on by default. They update by system callback while Home is in front, never by polling. The network icon needs `ACCESS_NETWORK_STATE`, an install-time permission with no prompt; Bluetooth is read from the system setting, so no Bluetooth permission is asked for.
- **Share a look.** Customise › System › Share this look saves the theme, colours, fonts, cards, row styles and spacing (40 settings on the test TV) to `Download/core-launcher-look.json`. Use a shared look applies one on another TV and changes only those settings: favourites, hidden apps, remote buttons, PIN, weather place and an imported font file stay as they were. A Wallpaper or Motion background comes across only if the other TV has a wallpaper or loop of its own, since the picture is not in the file. Free; Projectivy keeps theme import and export behind Premium.
- **App updates.** Customise › Apps › App updates checks SmartTube, Jellyfin for Android TV, Moonlight and Streamyfin against their own GitHub releases, once a day on Home or with Check now, and updates them one at a time or with Update all. An update installs only if it is a release asset of that app's repository, the same package, a higher versionCode, and signed with the key of the copy on the TV. The APK picked is the TV's own CPU build when there are several. Apps the Play Store installed are left to the Play Store, and other apps installed from a file are listed as having no update source yet. On Android 12 and later, an app Core updated once can be updated again without a confirmation (`UPDATE_PACKAGES_WITHOUT_USER_ACTION`); not yet tried on a TV.
- **Español, Deutsch, Français, Português.** Core now follows the TV's language in Spanish, German, French and Portuguese (written as Brazilian Portuguese), with all 1,002 English strings translated in each. Core search results and the weather (on screen and read aloud) were English text in the code; they now come from the same strings, and search also matches a page's translated title ("pantalla" finds Display) while the English words keep working. These are machine drafts that no native speaker has reviewed yet; corrections are welcome as issues. A script checks every translation against English for the same names and the same `%1$s`/`%1$d` placeholders, and lint reports no translation errors.
- **Motion feel.** Customise › Look › Motion feel sets how focus moves and how rows rise in when Home opens, apart from how much moves (Animations). The look's own keeps today's timing for each look; Springy (260 ms focus with a clear overshoot), Calm (380 ms, no overshoot) and Snappy (120 ms) apply one feel to every look. Choosing one makes the rows rise again behind the panel, so the difference shows at once. A shared look carries it.
- **Name an input after what is plugged in.** Hold OK on an input card › Name this input: the HDMI 1 card can read "Netflix", with HDMI 1 kept in the small heading above it. Made for projectors that lost their own Netflix app and use a dongle instead. The name shows in the Inputs row and Quick settings; auto-switching to a console still goes by the device's own CEC name. An empty name puts the port's name back.
- **Stays Home after a restart.** On Google TV the TV's own Home is often up before Core Keys starts; for 3 minutes after boot Core Keys now opens Core over it, unless a Start-up action is set or an input or app is already in front. If Android switched Core Keys off, it is switched back on at boot (with the adb permission granted), not only when Core is next opened.
- **A notice when Home stops opening Core.** After a restart, if Android switched Core Keys off and Core could not switch it back on itself, one notification says so and opens Core's Status page. Off until you turn on Status › Tell me if Home stops opening Core, which is where Android asks for the notification permission (`POST_NOTIFICATIONS`); Core never asks at start-up. The notice clears when Core is next in front.
- **adb commands without a computer.** Where the TV's network debugging is on (port 5555), Status › adb commands now runs each command on the TV itself, as Launcher Manager does: Core speaks ADB to `127.0.0.1:5555` with its own key from the Android Keystore, after Android's "Allow USB debugging?" prompt. Without the port open, the rows show the command as before. Wireless debugging (TLS) is not supported.
- **Make Core the only Home (opt-in).** On the same page: sets Core as the Home activity and switches off the stock launcher (`com.google.android.apps.tv.launcherx` and the other stock Homes found), OK twice. Undo switches exactly those back on. The row says what others report: it can stop casting, and one Google TV Streamer restarted in a loop.
- **A third of the size.** The launcher is 1.2 MB instead of 3.6 MB, four languages included, and the Core Keys add-on 0.5 MB instead of 3.5 MB: R8 now removes unused code and resources from release builds. Classes are never renamed, so the two apps still find each other and crash reports stay readable.
- **Every server Core contacts, published.** `launcher/docs/NETWORK.md` lists all 5 hosts, what each is for, how often, what is sent, and how to stop it, plus the two features whose hosts other apps choose (Continue watching posters, wallpaper plugins). The contract test fails if the code gains a host the list doesn't name, or if Core Keys gains the `INTERNET` permission.

### Fixed

- **Top bar buttons stay on screen.** With Android's text size at 1.3×, or a long date or Now playing title, the status capsule ran past the right half of the bar and pushed the Quick settings and Customise buttons off screen. Now playing, then the date, now give way and end in "…"; the time, weather and the three buttons keep their room.
- **Arabic and Hebrew TVs read Core left to right.** Core ships no right-to-left language, so on such a TV it shows English, but it mirrored the layout and cut the big titles off at the right edge. It now keeps the left-to-right layout until a right-to-left translation ships.
- **A bad look or backup file can no longer stop Home.** A look file or settings backup that gave a setting the wrong type (`motion_feel` as true, a colour as text) was written as it was, and Home then failed to read its settings on every start. Each look setting is now kept only if Home can still read every setting with it, and a backup that leaves settings Home cannot read is undone whole. Found by a test that applies 11 kinds of bad value to every look setting.
- **TalkBack in Customise.** A settings toggle is now read as a switch with its state ("Favourites, switch, on") instead of a plain row with "On" in its name, other rows as buttons, and each page's title is announced when it opens.
- **A huge picked photo no longer crashes Home.** A wallpaper file over 40 MB is refused, and running out of memory while decoding one leaves the wallpaper unchanged instead of stopping Core.
- **Core Keys no longer logs every press.** The key name and remote name went to the system log on each press; they now appear only after `adb shell setprop log.tag.CoreKeys DEBUG`.
- **Lighter scrolling on Balanced and Light.** On a Chromecast HD (1.4 GB, Balanced) 98% of scroll frames were janky, and almost all of each frame was drawing, not Core's code. The still backdrop is now one cached texture instead of five or six full-screen fills per frame, and the theme's window background under it is gone. Only Smooth keeps the light sweep over a focused card, the lifted card's shadow and the soft fading edge over the rows. On the emulator, whose GPU is software, the median scroll frame went from 133 ms to 109–117 ms; the Chromecast figure is still to be measured.
- **Home never waits on Core.** After any app launch the next Home press re-read Core's settings across processes inside the key handler, starting Core first if Android had closed it. Core Keys now keeps its copy and refreshes it in the background; a failed read no longer leaves remapped buttons and Start-up on defaults.
- **Core Motion gives the video decoder back.** Leaving Home only paused the loop, holding a hardware decoder while Netflix or YouTube played. It is now released and reopened when Home returns.
- **Moving a favourite while Home refreshed** no longer crashes.
- **PIN entry counts once per press.** Enter on the PIN field acted on key down and key up, so one wrong PIN could count twice.
- **Rows don't wait on posters.** Continue watching and app channels were read on the same thread that downloads posters and the weather, so on slow Wi-Fi they stayed stale behind a dozen downloads. They now have their own thread; posters download two at a time, and a card that has left the screen is skipped.
- **App channels page never freezes Home.** Customise › Layout › Rows on Home › App channels read every feed app and the TV database on the main thread; it now shows "Looking for app channels…" and fills in.
- **Less memory for card art on 4K.** App art is made at no more than 1080p's pixels (2 px per dp) and scaled up on a 4K screen: about 130 MB down to about 33 MB for 150 apps. Balanced (where a 2 GB TV lands) keeps posters at 640 px and a 20 MB cache, from 800 px and 28 MB.
- **Inputs read once a minute.** Home read every HDMI input and its label on each render; the list is now kept and refreshed when an input or its CEC device changes. Auto-switch still reads it fresh.
- **Search keeps focus.** Left, Right or Down from a search result could move focus to a card hidden behind the sheet, and OK then opened it. Focus now stays on the sheet.
- **Weather offline backs off.** Without a network the weather was tried every 20 seconds; it now waits 1, then 5, then 30 minutes. Enter in the location field acts once.
- **TV listings asked once.** The Continue watching permission prompt came back on every cold start after a "no"; it is asked once, and again when Continue watching is turned back on.

## [0.4.3] — 2026-12-08

### New

- **Weather location.** Customise › Top bar › Weather location takes a city, "City, State" (`Springfield, OH`) or a postcode (`90210`); empty follows the TV time zone. The place is looked up before it is kept: the row names what was found ("Weather for Springfield, Ohio, US"), and a place that isn't found says so.
- **Core Builds apps.** Customise › System › Core Builds apps lists the Icon Pack, EQ, Line, Shift, Doctor and Motion with the version installed, and installs, updates or opens each; Install all fetches every missing one, one Android confirmation after another. Each stays its own app from its own GitHub release: the APK must come from the suite's releases, match the feed's SHA-256 where it has one, and be signed by the key of the copy installed or of a Core Builds app already on the TV.
- **PIN lock.** Customise › Apps › PIN lock sets a 4 to 8 digit PIN, then locks chosen apps and HDMI inputs (or hold OK on one: Lock with PIN), and optionally Customise itself. Home asks for the PIN before a locked one opens; five wrong tries wait 30 seconds. It guards what Home opens, not apps started another way. The PIN is kept as a salted SHA-256.
- **Remove any row.** Hold OK on a card: Remove this row takes that row off Home, Favourites included, and on an app's channel row only that channel. Customise › Layout › Rows on Home brings each back, and adding a favourite brings the Favourites row back with it.
- **Steadier scrolling.** A key press during a scroll now takes the running scroll over from where it is, instead of starting a second one that fights it; a held D-pad glides. Rows part-way through the fade at the top draw from a cached layer instead of an offscreen redraw each frame.

### Fixed

- **Weather on GMT and UTC.** A time zone with no city (`GMT`, `UTC`, `Etc/…`) was sent to the geocoder as a place name and showed some other place's weather (14 °F fog on the emulator). It now shows no weather and asks for a place.
- **Continue watching posters come back.** When Home was rebuilt with the same Continue watching list, it reused the old row as it was: a poster that had not arrived (no network yet after the TV woke) stayed as the app's logo until the app changed its list. Reused rows now ask again for missing posters, at most every 30 seconds each, and put on any that arrived since. Seen on the XGIMI with WuPlay.
- **App name on long titles.** A title that wrapped to two lines made the Continue watching hero taller than its box, and centring pushed the app name off the top. The details drop to one line, then the title steps down from 40 to 26 sp, until it fits.
- **Update card keeps focus.** After an update, Home reloaded behind the "Core x is out" and "You're on Core x" cards and put focus back on the last app card, so OK went to the app behind and only Back closed the card. Focus that leaves the card now comes back to its first button, OK with nothing on the card takes focus back instead of opening an app, and the card takes keys before anything else on Home.

## [0.4.2] — 2026-12-07

### Fixed

- **Smoother scrolling with see-through cards.** With Cards › Opacity under 100 %, every card was drawn into its own offscreen layer on each frame. On an XGIMI Elfin Flip 4K a scroll of the rows ran at p50 65 ms, 61 % janky on 0.4.1. Cards now fade each thing they draw instead.
- **Continue watching order.** Core read the watch-next type (`CONTINUE`) without asking for it: 444 `CursorWindow` errors per start on the XGIMI, and a show an app marked as started but with no saved position was ordered as a watchlist entry.
- **Glance line.** A long line lost its first letter ("ontinue"). It now ends in "…" without clipping its start.
- **Image on this TV, fonts, restore and custom art pickers.** On Google TV the system lists a stub "Documents" app (`com.android.tv.frameworkpackagestubs`) for file pickers that opens and returns nothing. Core now skips it: one real picker opens directly, several open a chooser without the stub, and only the stub shows a message instead of a dead end.

### Internal

- The start-up animation logs why it was skipped (`CoreStart: intro skipped: …`); on the XGIMI it did not play after the 0.4.1 update and nothing said why.
- The manifest declares `GET_CONTENT` and `OPEN_DOCUMENT` (`OPENABLE`) queries so Core can see which pickers a TV has; the envelope test allows both.

## [0.4.1] — 2026-12-07

### New

- **Core search.** OK on Search opens Core's own search: apps, the TV's settings pages (Bluetooth, Wi-Fi, Display and 9 more), HDMI inputs, Core's own pages, sums (`12*4+3`) and Downloader codes. The last result always hands the words to Google TV's search. Hold OK still speaks. The empty sheet lists your last 5 results under Recent; an app you have since removed drops off.
- **Double-press OK.** Hold OK on a card › Double-press OK: a second thing the card does, another app, an input, Quick settings, Play/pause or Mute. Only cards with one wait 320 ms for the second press; every other card opens at once.
- **App stacks.** Hold OK on a favourite › Stack: up to 8 more apps under one card, marked `+N`. Down on the card opens them in a strip; OK still opens the card's own app.
- **Per-app scenes.** Hold OK on a card › Scene: volume, sleep timer and frame-rate matching while that app is in front, put back when you leave it. Needs Core Keys on; sleep and frame rate also need Core's adb grant.
- **Tune this box.** Customise › Tune this box: free memory, the sleep timer, the three animation speeds and frame-rate matching, each with what it was before Core changed it and one Undo for all. Settings rows need the adb grant and show the command until it is given.
- **Projector mode.** In Tune this box: black background, stronger dim, softer text, less motion. Off puts the earlier look back. Core suggests it when the TV has a keystone page or a projector maker's apps.
- **Glance line.** One line under the status capsule, changing every 20 seconds: a live game from a Home feed, a new Core version, the show you were watching, the weather when the capsule hides it. Customise › Top bar › Glance line turns it off.
- **Start-up animation.** When Core starts, the Core mark builds itself (the hexagon draws on, the gem lands, one ring goes out, the wordmark rises) and Home fades in under it, about 1.4 s. It runs on the render thread, so a busy start cannot stall it. Any button skips it; it never replays on a return to Home, is off with Animations off, and Customise › Look › Start-up animation turns it off.
- **adb commands.** Customise › System › Core on this TV › adb commands: every one-time command Core can use (settings grant, Core Keys service, Now playing, Home role), each marked done or not, and why Google TV still opens its own Home.

### Fixed

- **Faster first Home.** After a restart Core re-read every app's banner before showing the rows (about 1.6 s on a RockTek). It now reuses the art it cached last time.
- **Sharper Continue watching.** Posters from TMDB, Metahub and YouTube are fetched at their largest size (`w1280`, `big`, `maxresdefault`) and drawn at up to 960 px wide.
- **Continue watching order.** One app's watchlist could fill the row. Shows you have started now come first, newest first, at most 4 per app, as Monet orders them.
- **Smoother Home on slower boxes.** The Core mark beside the wordmark pulsed forever, and on boxes that repaint the whole frame for any change that redrew Home 60 times a second at idle: 606 frames in 10 idle seconds on an XGIMI Elfin Flip 4K, where scrolling ran at p50 46 ms and 30.7% janky. The mark is now still, on Home and in setup: 0 frames in 10 idle seconds on the emulator.
- **Search over Home.** The sheet's backdrop is now 97% black, so Home's headings no longer show through behind the results.

### Internal

- Core Keys asks the launcher over the bridge to write a scene's two settings (`sleep_timeout`, `match_content_frame_rate`), so the add-on still asks for no permission beyond the bridge's.
- `tests/test_gradle_envelope.py`: secure-settings writers are now `Bridge.kt` (Keep Core Keys on, the scene keys) and `TuneBox.kt` (its five named settings). The launcher still declares no services and no process-killing permission.
- 7 new unit tests (`Features041Test`): search scoring, sums, Downloader codes, recent searches, glance order, scene restore, stack and shortcut storage. 83 tests pass.

## [0.4.0] — 2026-12-07

### New

- **Colour themes.** Customise › Look › Colours › Colour theme: 10 Core Builds themes (Core, Aurora, Ember, Orchid, Midnight, Glacier, Daylight and three Clear themes), each setting the focus colours, cards and text together. Focus rings, tags, the Add card and Customise follow the theme.
- **Clear themes for colour-blind viewers.** Clear: red-green (protanopia, deuteranopia) and Clear: blue-yellow (tritanopia) use colour pairs built on Okabe and Ito's colour-blind-safe palette; Clear: mono uses brightness alone. All three turn on Bold focus and High contrast. Bold focus is also a switch of its own: a thicker ring with a white line inside, so focus shows by shape and brightness on every look.
- **Your own colours.** Accent colour › My own colour: a swatch to start from, then Hue, Saturation and Brightness in steps of 10, and where the ring's gradient goes (next hue, one colour, opposite hue, Core blue). Core still lifts a colour until the ring reads on the dark Home.
- **Move a row from Home.** Hold OK on any card › Move this row, then Up and Down carry the whole row past the others; OK puts it down. A bar at the foot of Home says what is moving and which keys move it, for rows and for apps.
- **New version prompt.** When an update is out, Home shows what's new and what's fixed, with Update now and Later. It waits for setup and Android's own dialogs to close; Later asks again after 3 days; Customise › System › Updates › Later stops it for that version.
- **What changed, after updating.** The first Home after an in-app update lists the new version's changes once.
- **Wallpaper apps.** Customise › Background lists wallpaper apps written for Projectivy's plugin API (Apache-2.0, API version 1) and shows their pictures as the slideshow. Pictures, drawables and colours are shown; video and animated wallpapers are skipped.
- **For this time of day.** A favourites and All apps order that puts first what you open at this time of day (mornings, afternoons, evenings, nights counted apart).
- **Core on this TV.** Customise › System › Core on this TV: Home, Core Keys, other apps that also catch the remote's buttons (Button Mapper, tvQuickActions and the like), Now playing, Continue watching and updates, each with what to do.

### Fixed

- **Updates install.** 0.3.1 and 0.3.2 stopped at "Installing…": Android's answer to the install never reached Core, so its confirmation never opened. Install 0.4.0 once by hand (Downloader code `9745273`); later versions install from Core.
- **Photos the right way up.** Portrait phone photos set as the wallpaper showed sideways. Core now follows the photo's orientation tag.
- **Wallpaper on start.** After a restart the wallpaper came up seconds after the rows (8 s on the emulator), behind weather and feed downloads. It now loads on its own.
- **Customise titles.** The panel heading read "BACKGROUND › BACKGROUND › BACKGROUND". Repeats are gone.

### Internal

- Ships a baseline profile (`androidx.profileinstaller` 1.4.1) so Android compiles Core's start-up code ahead of time. Start-up was unchanged on the emulator (software GPU); not yet measured on a TV.
- The update feed carries `new` and `fixed` lists built from this file's `### New` and `### Fixed`; `highlights` stays for 0.3.x. `tests/test_launcher_release_notes.py` covers the split.
- `tests/test_gradle_envelope.py` now allows `WRITE_SECURE_SETTINGS` (granted only by the user's own `adb shell pm grant`) and holds its one use to putting Core Keys back in the accessibility list; it also lists the plugin and accessibility-service queries and the plugin downloader. Its two launcher checks had failed since 0.3.2.

## [0.3.2] — 2026-12-06

- **Installs past Play Protect.** Google Play Protect blocked 0.3.1 ("App blocked to protect your device") because it declared an accessibility service and a notification listener. The launcher now declares neither.
- **Core Keys add-on.** Quick settings over any app, remote buttons, auto-switch, start-up and Now playing moved into an optional add-on, offered in setup and Customise › System. It uses the launcher's settings; Play Protect may still block it.
- **App name.** The beta shows as Core Builds Launcher, not "Private".
- **Core stays Home on Google TV.** Google TV kept opening its own launcher even with Core chosen as the Home app (its launcher's Home filter outranks every other). With Core Keys on and Customise › Remote buttons › Core is Home on, Core now opens whenever that launcher's Home screen comes up: Home, Back out of an app, waking the TV. Setup shows Home as on when this is working.
- **Quicker back to Home.** Returning from an app no longer re-reads every app's label and art when nothing was installed, updated or removed (Android's package-change counter), and the reloads wait until the rows have risen.
- **Sharper app thumbnails.** The app art in Customise lists (adding favourites, per-app pages) looked pixelated: card-size art was squeezed into a 32 dp thumbnail in one step. It is now scaled down in filtered halves and kept.
- **Core Keys stays on.** A force-stop or a cleaner app switches an accessibility service off (Android clears the setting). Core now shows Core Keys as Stopped rather than Off, and after one command from a computer (`adb shell pm grant <package> android.permission.WRITE_SECURE_SETTINGS`) switches it back on by itself; Customise › Remote buttons › Keep Core Keys on.
- **Says when Android blocks Core Keys.** Android 13 and later keep an app installed from a file out of Accessibility, and Google TV's Settings accepts OK and does nothing, with no "Allow restricted settings" to find. Core shows it as Blocked and says to install Core Keys from Customise › System › Updates instead.
- **Quiet first run.** Android's TV listings question no longer covers the welcome page; setup's Continue watching row asks.
- `tests/test_gradle_envelope.py` holds the launcher to no services and the add-on to exactly the two, and the release workflow fails if the add-on's dex lacks either service class: a build had shipped the manifest without the code.

## [0.3.1] — 2026-12-06

- **First-run setup.** Pick a look, connect the extras (Home app, Continue watching, Quick settings, Now playing, updates) and a tour of what Core can do. Run it again from Customise › System.
- **Updates in the app.** Customise › System › Updates checks the Core Builds releases, downloads the new beta, checks it is this app signed with the same key, and Android asks you to confirm.
- **Signed with the Core Builds key.** Betas now install over each other. 0.3.0 used a throwaway key: uninstall it once.
- **Up to 6 rows per app** from a Home feed.

## [0.3.0] — 2026-12-06

- **First public beta.** Themes, backgrounds, Continue watching, app rows and Home feeds, scrolling options, top bar widgets, Quick settings, remote buttons, TV inputs and performance tiers.
