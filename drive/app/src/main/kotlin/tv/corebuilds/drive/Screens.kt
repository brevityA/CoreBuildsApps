package tv.corebuilds.drive

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@Composable
fun DriveApp(a: MainActivity) {
    // One clock for the screen: the time, Auto day/night and the speed's age all follow it.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    val palette = if (DayNight.isNight(a.settings.shade, hour)) Looks.NIGHT else Looks.DAY
    SideEffect { a.lightBars(!palette.night) }
    CompositionLocalProvider(LocalPalette provides palette) {
        val call by CallHub.call.collectAsState()
        val messages by MessageHub.messages.collectAsState()
        Box(Modifier.fillMaxSize().background(palette.bg).safeDrawingPadding()) {
            when (a.screen) {
                Screen.HOME -> Home(a, now, hour)
                Screen.SETTINGS -> SettingsScreen(a)
                Screen.FAVOURITES -> FavouritesScreen(a)
                Screen.CONTACTS -> ContactsScreen(a)
            }
            val c = call
            val voice = a.voiceUi
            when {
                c != null && c.phase == CallPhase.RINGING -> RingingCard(a, c)
                voice != VoiceUi.Idle -> VoiceStrip(a, voice, Modifier.align(Alignment.BottomCenter))
                a.screen == Screen.HOME && messages.isNotEmpty() -> MessageCard(a, messages.first(), messages.size - 1, Modifier.align(Alignment.BottomCenter))
            }
            if (c != null && c.phase == CallPhase.ACTIVE) InCallBar(a, c, now, Modifier.align(Alignment.TopCenter))
        }
    }
    BackHandler {
        when {
            a.voiceUi != VoiceUi.Idle -> a.stopVoice()
            a.screen == Screen.HOME -> a.leaveHome()
            else -> a.back()
        }
    }
}

private fun style(size: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Looks.outfit, fontSize = size.sp, fontWeight = weight)

// ---------------------------------------------------------------------- Home

@Composable
private fun Home(a: MainActivity, now: Long, hour: Int) {
    if (a.multiWindow) { Panel(a, now, hour); return }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val gap = 14.dp
    Column(Modifier.fillMaxSize().padding(gap)) {
        TopBar(a, now, hour, compact = !landscape)
        Spacer(Modifier.height(gap))
        if (landscape) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                NowPlayingCard(a, Modifier.weight(1f).fillMaxHeight())
                Tiles(a, columns = 3, modifier = Modifier.weight(1.25f).fillMaxHeight())
            }
        } else {
            NowPlayingCard(a, Modifier.fillMaxWidth().height(250.dp))
            Spacer(Modifier.height(gap))
            Tiles(a, columns = 2, modifier = Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun TopBar(a: MainActivity, now: Long, hour: Int, compact: Boolean) {
    val p = LocalPalette.current
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now))
    val day = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(now))
    val buttons: @Composable () -> Unit = {
        RoundButton(Glyph.MIC, stringResource(R.string.voice), filled = true) { a.listen() }
        Spacer(Modifier.width(10.dp))
        RoundButton(if (p.night) Glyph.SUN else Glyph.MOON, stringResource(R.string.toggle_shade)) {
            a.update { it.copy(shade = DayNight.toggled(it.shade, hour)) }
        }
        Spacer(Modifier.width(10.dp))
        RoundButton(Glyph.SETTINGS, stringResource(R.string.settings)) { a.go(Screen.SETTINGS) }
    }
    if (compact) {
        // Portrait: the clock and the buttons, then the speed on a line of its own.
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(time, style = style(40, FontWeight.Bold), color = p.text, maxLines = 1, softWrap = false)
                    Text(day, style = style(15), color = p.text2, maxLines = 1)
                }
                buttons()
            }
            Spacer(Modifier.height(10.dp))
            SpeedReadout(a)
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(time, style = style(44, FontWeight.Bold), color = p.text, maxLines = 1, softWrap = false)
                Text(day, style = style(15), color = p.text2, maxLines = 1)
            }
            SpeedReadout(a)
            Spacer(Modifier.width(14.dp))
            buttons()
        }
    }
}

@Composable
private fun SpeedReadout(a: MainActivity) {
    val p = LocalPalette.current
    val unit = stringResource(if (a.settings.unit == SpeedUnit.KMH) R.string.unit_kmh else R.string.unit_mph)
    if (a.locationAccess) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(Speed.text(a.speedMps, a.speedAgeMs(), a.settings.unit), style = style(44, FontWeight.Bold), color = p.accent, maxLines = 1)
            Text(" $unit", style = style(16, FontWeight.SemiBold), color = p.text2, modifier = Modifier.padding(bottom = 8.dp))
        }
    } else {
        Pill(stringResource(R.string.speed_allow)) { a.askForLocation() }
    }
}

@Composable
private fun RoundButton(glyph: Glyph, label: String, size: Dp = 56.dp, filled: Boolean = false, onCard: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier.size(size).clip(CircleShape).background(if (filled) p.accent else if (onCard) p.surface else p.raised).clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, if (filled) p.onAccent else p.text, size * 0.46f) }
}

@Composable
private fun Pill(text: String, filled: Boolean = false, glyph: Glyph? = null, onCard: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    val fg = if (filled) p.onAccent else p.accent
    Row(
        Modifier.clip(RoundedCornerShape(28.dp)).background(if (filled) p.accent else if (onCard) p.surface else p.raised).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        glyph?.let { GlyphIcon(it, fg, 20.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, style = style(15, FontWeight.SemiBold), color = fg, maxLines = 1)
    }
}

@Composable
private fun NowPlayingCard(a: MainActivity, modifier: Modifier) {
    val p = LocalPalette.current
    val np by MediaHub.state.collectAsState()
    Box(modifier.clip(RoundedCornerShape(24.dp)).background(p.surface).padding(18.dp)) {
        val playing = np
        when {
            !a.mediaAccess -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.media_title), style = style(22, FontWeight.Bold), color = p.text)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.media_allow_body), style = style(15), color = p.text2)
                Spacer(Modifier.height(16.dp))
                Pill(stringResource(R.string.media_allow)) { a.openMediaAccess() }
            }
            playing == null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.media_none), style = style(22, FontWeight.Bold), color = p.text)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.media_none_body), style = style(15), color = p.text2)
            }
            else -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(p.raised)
                        .clickable { a.openApp(playing.packageName) }, contentAlignment = Alignment.Center) {
                        val art = playing.art
                        if (art != null) Image(art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else GlyphIcon(Glyph.MUSIC, p.text2, 48.dp)
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f).clickable { a.openApp(playing.packageName) }) {
                        Text(playing.title.ifBlank { a.app(playing.packageName).label }, style = style(22, FontWeight.Bold), color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(playing.artist, style = style(16), color = p.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(a.app(playing.packageName).label, style = style(13, FontWeight.SemiBold), color = p.accent, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(Glyph.PREVIOUS, stringResource(R.string.previous), 64.dp) { MediaHub.previous() }
                    RoundButton(if (playing.playing) Glyph.PAUSE else Glyph.PLAY, stringResource(R.string.play_pause), 80.dp, filled = true) { MediaHub.playPause() }
                    RoundButton(Glyph.NEXT, stringResource(R.string.next), 64.dp) { MediaHub.next() }
                }
            }
        }
    }
}

private data class TileSpec(val title: String, val sub: String?, val glyph: Glyph?, val app: PhoneApp?, val accent: Boolean = false, val onClick: () -> Unit)

@Composable
private fun Tiles(a: MainActivity, columns: Int, modifier: Modifier) {
    val s = a.settings
    val setUp = stringResource(R.string.tile_set_up)
    val tiles = buildList {
        add(TileSpec(stringResource(R.string.tile_navigate), a.app(a.mapsApp().packageName ?: "").label.takeIf { a.mapsApp() != MapsApp.ANY }, Glyph.NAVIGATE, null, accent = true) { a.openMaps() })
        add(TileSpec(stringResource(R.string.tile_home), s.home.ifBlank { setUp }, Glyph.HOME, null) {
            if (s.home.isBlank()) a.go(Screen.SETTINGS) else a.navigateTo(s.home)
        })
        add(TileSpec(stringResource(R.string.tile_work), s.work.ifBlank { setUp }, Glyph.WORK, null) {
            if (s.work.isBlank()) a.go(Screen.SETTINGS) else a.navigateTo(s.work)
        })
        val callWord = stringResource(R.string.tile_call)
        s.contacts.forEach { c -> add(TileSpec(c.name.ifBlank { c.number }, callWord, Glyph.PERSON, null) { a.call(c) }) }
        s.favourites.forEach { pkg -> val app = a.app(pkg); add(TileSpec(app.label, null, null, app) { a.openApp(pkg) }) }
        if (s.favourites.size < DriveSettings.MAX_FAVOURITES) add(TileSpec(stringResource(R.string.tile_add), null, Glyph.ADD, null) { a.go(Screen.FAVOURITES) })
    }
    LazyVerticalGrid(GridCells.Fixed(columns), modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(tiles) { Tile(it) }
    }
}

@Composable
private fun Tile(t: TileSpec) {
    val p = LocalPalette.current
    val bg = if (t.accent) p.accent else p.surface
    val fg = if (t.accent) p.onAccent else p.text
    Column(
        Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(20.dp)).background(bg).clickable(onClick = t.onClick).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        if (t.app?.icon != null) Image(t.app.icon, null, Modifier.size(40.dp))
        else if (t.glyph != null) GlyphIcon(t.glyph, if (t.accent) p.onAccent else p.accent, 34.dp)
        Column {
            Text(t.title, style = style(18, FontWeight.Bold), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            t.sub?.let { Text(it, style = style(13), color = if (t.accent) p.onAccent else p.text2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

// ---------------------------------------------------------------------- Settings

@Composable
private fun Header(title: String, onBack: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(Glyph.BACK, stringResource(R.string.back), onClick = onBack)
        Spacer(Modifier.width(14.dp))
        Text(title, style = style(28, FontWeight.Bold), color = p.text)
    }
}

@Composable
// onClick is last on purpose: a trailing lambda is a tap, never drawn content (which Compose would run while drawing).
private fun Row2(title: String, value: String? = null, meta: String? = null, trailing: @Composable (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(p.surface)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = style(17, FontWeight.SemiBold), color = p.text)
            meta?.let { Text(it, style = style(13), color = p.text2) }
        }
        value?.let { Text(it, style = style(16, FontWeight.SemiBold), color = p.accent) }
        trailing?.invoke()
    }
}

@Composable
private fun Section(text: String) {
    Text(text.uppercase(), style = style(12, FontWeight.Bold).copy(letterSpacing = 2.sp), color = LocalPalette.current.text2,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp))
}

@Composable
private fun SettingsScreen(a: MainActivity) {
    val s = a.settings
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Header(stringResource(R.string.settings)) { a.back() }

        Section(stringResource(R.string.section_maps))
        val mapsLabels = mapOf(
            MapsApp.GOOGLE to stringResource(R.string.maps_google), MapsApp.WAZE to stringResource(R.string.maps_waze),
            MapsApp.OSMAND to stringResource(R.string.maps_osmand), MapsApp.OSMAND_PLUS to stringResource(R.string.maps_osmand_plus),
            MapsApp.ANY to stringResource(R.string.maps_any),
        )
        Row2(stringResource(R.string.maps_app), mapsLabels[s.maps], stringResource(R.string.maps_app_meta)) {
            a.update { it.copy(maps = MapsApp.entries[(it.maps.ordinal + 1) % MapsApp.entries.size]) }
        }
        Place(stringResource(R.string.tile_home), s.home) { v -> a.update { it.copy(home = v) } }
        Place(stringResource(R.string.tile_work), s.work) { v -> a.update { it.copy(work = v) } }

        Row2(stringResource(R.string.maps_open), stringResource(if (s.mapsSideBySide) R.string.maps_open_side else R.string.maps_open_full), stringResource(R.string.maps_open_meta)) {
            a.update { it.copy(mapsSideBySide = !it.mapsSideBySide) }
        }
        Toggle(stringResource(R.string.floating_bar), s.floatingBar && a.overlayAccess,
            stringResource(if (a.overlayAccess) R.string.floating_bar_meta else R.string.floating_bar_needs_access)) { v -> a.setFloatingBar(v) }

        Section(stringResource(R.string.section_screen))
        Row2(stringResource(R.string.speed_units), stringResource(if (s.unit == SpeedUnit.KMH) R.string.unit_kmh else R.string.unit_mph)) {
            a.update { it.copy(unit = if (it.unit == SpeedUnit.KMH) SpeedUnit.MPH else SpeedUnit.KMH) }
        }
        val shades = mapOf(Shade.AUTO to stringResource(R.string.shade_auto), Shade.DAY to stringResource(R.string.shade_day), Shade.NIGHT to stringResource(R.string.shade_night))
        Row2(stringResource(R.string.shade), shades[s.shade], stringResource(R.string.shade_meta)) {
            a.update { it.copy(shade = Shade.entries[(it.shade.ordinal + 1) % Shade.entries.size]) }
        }
        Row2(stringResource(R.string.favourites), "${s.favourites.size} / ${DriveSettings.MAX_FAVOURITES}") { a.go(Screen.FAVOURITES) }

        Section(stringResource(R.string.section_car))
        Row2(
            s.carName ?: stringResource(R.string.car_choose),
            meta = if (s.carAddress == null) stringResource(R.string.car_choose_meta) else stringResource(R.string.car_change_meta),
            trailing = { GlyphIcon(Glyph.CAR, p.accent, 30.dp) },
        ) { a.pickCar() }
        if (s.carAddress != null) {
            Toggle(stringResource(R.string.open_with_car), s.openWithCar) { v -> a.update { it.copy(openWithCar = v) } }
            Toggle(stringResource(R.string.close_with_car), s.closeWithCar) { v -> a.update { it.copy(closeWithCar = v) } }
            Row2(stringResource(R.string.car_forget)) { a.forgetCar() }
        }

        Section(stringResource(R.string.section_messages))
        Toggle(stringResource(R.string.read_aloud), s.readAloud, stringResource(R.string.read_aloud_meta)) { v -> a.update { it.copy(readAloud = v) } }
        Toggle(stringResource(R.string.auto_reply), s.autoReply, stringResource(R.string.auto_reply_meta)) { v -> a.update { it.copy(autoReply = v) } }
        if (s.autoReply) {
            val defaultReply = stringResource(R.string.auto_reply_default)
            // Shows the wording that is sent; clearing the field goes back to the built-in one.
            TextSetting(stringResource(R.string.auto_reply_text), s.autoReplyText.ifBlank { defaultReply }, defaultReply) { v ->
                a.update { it.copy(autoReplyText = if (v == defaultReply) "" else v) }
            }
            val apps = remember(s.autoReply) { a.messagingApps() }
            if (apps.isEmpty()) Text(stringResource(R.string.auto_reply_apps_none), style = style(13), color = p.text2, modifier = Modifier.padding(4.dp))
            apps.forEach { pkg ->
                Toggle(stringResource(R.string.auto_reply_in, a.app(pkg).label), pkg !in s.autoReplyMuted) { on ->
                    a.update { it.copy(autoReplyMuted = if (on) it.autoReplyMuted - pkg else it.autoReplyMuted + pkg) }
                }
            }
        }

        Section(stringResource(R.string.section_calls))
        Row2(stringResource(R.string.contacts), "${s.contacts.size} / ${DriveSettings.MAX_CONTACTS}", stringResource(R.string.contacts_row_meta)) { a.go(Screen.CONTACTS) }

        Section(stringResource(R.string.section_driving))
        Toggle(stringResource(R.string.quiet), s.quietWhileDriving, stringResource(if (a.quietAccess) R.string.quiet_meta else R.string.quiet_needs_access)) { v ->
            if (!a.quietAccess) a.openQuietAccess() else a.setQuiet(v)
        }

        Section(stringResource(R.string.section_access))
        Row2(stringResource(R.string.mic_title), if (a.micAccess) stringResource(R.string.on) else stringResource(R.string.off), stringResource(R.string.mic_meta)) { a.askForMic() }
        LaunchedEffect(Unit) { a.checkOfflineVoice() }
        when (a.offlineVoice) {
            true -> Row2(stringResource(R.string.offline_voice), stringResource(R.string.offline_voice_ready), stringResource(R.string.offline_voice_meta))
            false -> Row2(stringResource(R.string.offline_voice), stringResource(R.string.offline_voice_get), stringResource(R.string.offline_voice_meta)) { a.downloadOfflineVoice() }
            null -> Unit
        }
        Row2(stringResource(R.string.calls_title), if (a.callAccess) stringResource(R.string.on) else stringResource(R.string.off), stringResource(R.string.calls_meta)) { a.askForCalls() }
        Row2(stringResource(R.string.media_title), if (a.mediaAccess) stringResource(R.string.on) else stringResource(R.string.off), stringResource(R.string.media_access_meta)) { a.openMediaAccess() }
        Row2(stringResource(R.string.speed_title), if (a.locationAccess) stringResource(R.string.on) else stringResource(R.string.off), stringResource(R.string.speed_access_meta)) { a.askForLocation() }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Toggle(title: String, on: Boolean, meta: String? = null, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row2(title, meta = meta, trailing = {
        Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent))
    }) { onChange(!on) }
}

@Composable
private fun TextSetting(title: String, value: String, hint: String, onSave: (String) -> Unit) = Place(title, value, hint, onSave)

@Composable
private fun Place(title: String, value: String, hint: String? = null, onSave: (String) -> Unit) {
    val p = LocalPalette.current
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onSave(it.trim()) },
        label = { Text(title, style = style(14)) },
        placeholder = { Text(hint ?: stringResource(R.string.place_hint), style = style(15)) },
        singleLine = true,
        textStyle = style(17).copy(color = p.text),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.accent, unfocusedBorderColor = p.raised, focusedLabelColor = p.accent,
            unfocusedLabelColor = p.text2, cursorColor = p.accent, focusedPlaceholderColor = p.text2, unfocusedPlaceholderColor = p.text2,
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

// ---------------------------------------------------------------------- Favourites

@Composable
private fun FavouritesScreen(a: MainActivity) {
    val p = LocalPalette.current
    val apps = remember { a.apps() }
    val chosen = a.settings.favourites
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Header(stringResource(R.string.favourites)) { a.back() }
        Text(stringResource(R.string.favourites_meta, DriveSettings.MAX_FAVOURITES), style = style(14), color = p.text2, modifier = Modifier.padding(bottom = 8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(apps, key = { it.packageName }) { app ->
                val on = app.packageName in chosen
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (on) p.raised else p.surface)
                        .let { if (on) it.border(2.dp, p.accent, RoundedCornerShape(14.dp)) else it }
                        .clickable {
                            a.update {
                                val list = if (on) it.favourites - app.packageName
                                else if (it.favourites.size < DriveSettings.MAX_FAVOURITES) it.favourites + app.packageName else it.favourites
                                it.copy(favourites = list)
                            }
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    app.icon?.let { Image(it, null, Modifier.size(40.dp)) }
                    Spacer(Modifier.width(14.dp))
                    Text(app.label, style = style(17, FontWeight.SemiBold), color = p.text, modifier = Modifier.weight(1f))
                    if (on) Text("${chosen.indexOf(app.packageName) + 1}", style = style(16, FontWeight.Bold), color = p.accent)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- Messages, voice, calls

@Composable
private fun Card(modifier: Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    Box(
        modifier.padding(14.dp).let { if (landscape && LocalConfiguration.current.screenWidthDp > 700) it.fillMaxWidth(0.62f) else it.fillMaxWidth() }
            .clip(RoundedCornerShape(24.dp)).background(p.raised).border(2.dp, p.accent, RoundedCornerShape(24.dp)).padding(18.dp),
    ) { content() }
}

@Composable
private fun MessageCard(a: MainActivity, m: IncomingMessage, more: Int, modifier: Modifier) {
    val p = LocalPalette.current
    val app = a.app(m.packageName)
    Card(modifier) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                app.icon?.let { Image(it, null, Modifier.size(36.dp)) } ?: GlyphIcon(Glyph.MESSAGE, p.accent, 32.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    val who = if (m.group && m.conversation != m.sender) "${m.sender} · ${m.conversation}" else m.sender
                    Text(who, style = style(19, FontWeight.Bold), color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val meta = buildString {
                        append(app.label)
                        if (m.answered) append(" · ").append(stringResource(R.string.message_answered))
                        if (more > 0) append(" · ").append(stringResource(R.string.message_more, more))
                    }
                    Text(meta, style = style(13, FontWeight.SemiBold), color = p.accent, maxLines = 1)
                }
                RoundButton(Glyph.SPEAKER, stringResource(R.string.message_read), 48.dp, onCard = true) { a.readAloud(m) }
                Spacer(Modifier.width(8.dp))
                RoundButton(Glyph.CLOSE, stringResource(R.string.message_dismiss), 48.dp, onCard = true) { MessageHub.dismiss(m) }
            }
            Spacer(Modifier.height(10.dp))
            Text(m.text, style = style(17), color = p.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (m.canReply) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    Pill(stringResource(R.string.message_reply), filled = true, glyph = Glyph.MIC) { a.listen(m) }
                    listOf(R.string.quick_on_my_way, R.string.quick_driving, R.string.quick_call_later).forEach { id ->
                        val text = stringResource(id)
                        Spacer(Modifier.width(8.dp))
                        Pill(text, onCard = true) { a.quickReply(m, text) }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceStrip(a: MainActivity, v: VoiceUi, modifier: Modifier) {
    val p = LocalPalette.current
    Card(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (v) {
                is VoiceUi.Listening -> {
                    GlyphIcon(Glyph.MIC, p.accent, 36.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        val title = v.replyTo?.let { stringResource(R.string.voice_reply_to, it.sender) } ?: stringResource(R.string.voice_listening)
                        Text(title, style = style(14, FontWeight.SemiBold), color = p.accent)
                        Text(v.partial.ifBlank { stringResource(R.string.voice_hint) }, style = style(20, FontWeight.Bold), color = if (v.partial.isBlank()) p.text2 else p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    RoundButton(Glyph.CLOSE, stringResource(R.string.cancel), 52.dp, onCard = true) { a.stopVoice() }
                }
                is VoiceUi.Sending -> {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.voice_sending_to, v.to.sender, v.secondsLeft), style = style(14, FontWeight.SemiBold), color = p.accent)
                        Text("\u201C${v.text}\u201D", style = style(20, FontWeight.Bold), color = p.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(10.dp))
                    Pill(stringResource(R.string.cancel), onCard = true) { a.stopVoice() }
                    Spacer(Modifier.width(8.dp))
                    Pill(stringResource(R.string.send), filled = true) { a.sendNow() }
                }
                is VoiceUi.Said -> Text(v.text, style = style(19, FontWeight.SemiBold), color = p.text, modifier = Modifier.weight(1f))
                VoiceUi.Idle -> Unit
            }
        }
    }
}

@Composable
private fun RingingCard(a: MainActivity, c: CallInfo) {
    val p = LocalPalette.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val who: @Composable () -> Unit = {
        GlyphIcon(Glyph.PHONE, p.accent, 48.dp)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.call_incoming), style = style(18, FontWeight.SemiBold), color = p.text2)
        Text(c.caller.ifBlank { stringResource(R.string.call_unknown) }, style = style(40, FontWeight.Bold), color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(a.app(c.packageName).label, style = style(15, FontWeight.SemiBold), color = p.accent)
    }
    val buttons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            if (c.decline != null || c.hangUp != null) CallButton(Glyph.HANG_UP, stringResource(R.string.call_decline), p.ember) { a.declineCall() }
            if (c.answer != null) CallButton(Glyph.PHONE, stringResource(R.string.call_answer), p.go) { a.answerCall() }
            if (c.answer == null && c.decline == null) Pill(stringResource(R.string.call_open)) { a.openCall() }
        }
    }
    val page = Modifier.fillMaxSize().background(p.bg).padding(24.dp)
    if (landscape) {
        Row(page, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { who() }
            buttons()
        }
    } else {
        Column(page, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            who()
            Spacer(Modifier.height(40.dp))
            buttons()
        }
    }
}

@Composable
private fun CallButton(glyph: Glyph, label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(color).clickable(onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, androidx.compose.ui.graphics.Color.White, 44.dp)
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = style(16, FontWeight.SemiBold), color = LocalPalette.current.text)
    }
}

@Composable
private fun InCallBar(a: MainActivity, c: CallInfo, now: Long, modifier: Modifier) {
    val p = LocalPalette.current
    Row(
        modifier.padding(10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.go).clickable { a.openCall() }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.PHONE, androidx.compose.ui.graphics.Color.White, 26.dp)
        Spacer(Modifier.width(12.dp))
        Text(c.caller.ifBlank { stringResource(R.string.call_unknown) }, style = style(18, FontWeight.Bold), color = androidx.compose.ui.graphics.Color.White,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (c.since > 0) Text(CallRules.duration(now - c.since), style = style(17, FontWeight.SemiBold), color = androidx.compose.ui.graphics.Color.White)
        Spacer(Modifier.width(12.dp))
        if (c.hangUp != null || c.decline != null) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(p.ember).clickable(onClickLabel = stringResource(R.string.call_hang_up)) { a.hangUp() }, contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.HANG_UP, androidx.compose.ui.graphics.Color.White, 28.dp)
            }
        }
    }
}

// ---------------------------------------------------------------------- Contacts

@Composable
private fun ContactsScreen(a: MainActivity) {
    val p = LocalPalette.current
    val list = a.settings.contacts
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Header(stringResource(R.string.contacts)) { a.back() }
        Text(stringResource(R.string.contacts_meta, DriveSettings.MAX_CONTACTS), style = style(14), color = p.text2, modifier = Modifier.padding(bottom = 8.dp))
        list.forEach { c ->
            Row2(c.name.ifBlank { c.number }, meta = c.number, trailing = {
                RoundButton(Glyph.CLOSE, stringResource(R.string.contact_remove), 44.dp) { a.removeContact(c) }
            })
        }
        if (list.size < DriveSettings.MAX_CONTACTS) Row2(stringResource(R.string.contact_add), trailing = { GlyphIcon(Glyph.ADD, p.accent, 28.dp) }) { a.addContactPicker() }
    }
}

// ---------------------------------------------------------------------- Side panel (split screen)

/**
 * Home while Core Drive shares the screen with the maps app: the clock and speed, what's
 * playing with its controls, and a strip of one-tap places, people and apps.
 */
@Composable
private fun Panel(a: MainActivity, now: Long, hour: Int) {
    val p = LocalPalette.current
    val s = a.settings
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now))
    Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(time, style = style(28, FontWeight.Bold), color = p.text, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(12.dp))
            if (a.locationAccess) {
                val unit = stringResource(if (s.unit == SpeedUnit.KMH) R.string.unit_kmh else R.string.unit_mph)
                Text(Speed.text(a.speedMps, a.speedAgeMs(), s.unit), style = style(28, FontWeight.Bold), color = p.accent, maxLines = 1)
                Text(" $unit", style = style(13, FontWeight.SemiBold), color = p.text2)
            }
            Spacer(Modifier.weight(1f))
            RoundButton(Glyph.MIC, stringResource(R.string.voice), 48.dp, filled = true) { a.listen() }
            Spacer(Modifier.width(8.dp))
            RoundButton(if (p.night) Glyph.SUN else Glyph.MOON, stringResource(R.string.toggle_shade), 48.dp) {
                a.update { it.copy(shade = DayNight.toggled(it.shade, hour)) }
            }
            Spacer(Modifier.width(8.dp))
            RoundButton(Glyph.SETTINGS, stringResource(R.string.settings), 48.dp) { a.go(Screen.SETTINGS) }
        }
        Spacer(Modifier.height(12.dp))
        MiniPlayer(a)
        Spacer(Modifier.height(12.dp))
        val chips = buildList {
            add(Triple(stringResource(R.string.tile_home), Glyph.HOME) { if (s.home.isBlank()) a.go(Screen.SETTINGS) else a.navigateTo(s.home) })
            add(Triple(stringResource(R.string.tile_work), Glyph.WORK) { if (s.work.isBlank()) a.go(Screen.SETTINGS) else a.navigateTo(s.work) })
            s.contacts.forEach { c -> add(Triple(c.name.ifBlank { c.number }, Glyph.PERSON) { a.call(c) }) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            chips.forEach { (label, glyph, go) -> Pill(label, glyph = glyph, onClick = go) }
            s.favourites.forEach { pkg ->
                val app = a.app(pkg)
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(p.surface).clickable { a.openApp(pkg) }, contentAlignment = Alignment.Center) {
                    app.icon?.let { Image(it, app.label, Modifier.size(34.dp)) }
                }
            }
        }
    }
}

@Composable
private fun MiniPlayer(a: MainActivity) {
    val p = LocalPalette.current
    val np by MediaHub.state.collectAsState()
    val playing = np
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.surface).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!a.mediaAccess || playing == null) {
            Text(stringResource(if (!a.mediaAccess) R.string.media_title else R.string.media_none), style = style(17, FontWeight.Bold), color = p.text, modifier = Modifier.weight(1f))
            if (!a.mediaAccess) Pill(stringResource(R.string.media_allow), onCard = true) { a.openMediaAccess() }
            return@Row
        }
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(p.raised).clickable { a.openApp(playing.packageName) }, contentAlignment = Alignment.Center) {
            val art = playing.art
            if (art != null) Image(art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else GlyphIcon(Glyph.MUSIC, p.text2, 28.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(playing.title.ifBlank { a.app(playing.packageName).label }, style = style(16, FontWeight.Bold), color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(playing.artist, style = style(13), color = p.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoundButton(Glyph.PREVIOUS, stringResource(R.string.previous), 44.dp, onCard = true) { MediaHub.previous() }
        Spacer(Modifier.width(6.dp))
        RoundButton(if (playing.playing) Glyph.PAUSE else Glyph.PLAY, stringResource(R.string.play_pause), 52.dp, filled = true) { MediaHub.playPause() }
        Spacer(Modifier.width(6.dp))
        RoundButton(Glyph.NEXT, stringResource(R.string.next), 44.dp, onCard = true) { MediaHub.next() }
    }
}
