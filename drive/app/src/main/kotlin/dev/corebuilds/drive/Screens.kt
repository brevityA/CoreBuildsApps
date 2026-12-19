package dev.corebuilds.drive

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
        Box(Modifier.fillMaxSize().background(palette.bg).safeDrawingPadding()) {
            when (a.screen) {
                Screen.HOME -> Home(a, now, hour)
                Screen.SETTINGS -> SettingsScreen(a)
                Screen.FAVOURITES -> FavouritesScreen(a)
            }
        }
    }
    BackHandler(enabled = a.screen != Screen.HOME) { a.back() }
}

private fun style(size: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Looks.outfit, fontSize = size.sp, fontWeight = weight)

// ---------------------------------------------------------------------- Home

@Composable
private fun Home(a: MainActivity, now: Long, hour: Int) {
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
private fun RoundButton(glyph: Glyph, label: String, size: Dp = 56.dp, filled: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier.size(size).clip(CircleShape).background(if (filled) p.accent else p.raised).clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, if (filled) p.onAccent else p.text, size * 0.46f) }
}

@Composable
private fun Pill(text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.clip(RoundedCornerShape(28.dp)).background(p.raised).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(text, style = style(15, FontWeight.SemiBold), color = p.accent)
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

        Section(stringResource(R.string.section_access))
        Row2(stringResource(R.string.media_title), if (a.mediaAccess) stringResource(R.string.on) else stringResource(R.string.off), stringResource(R.string.media_access_meta)) { a.openMediaAccess() }
        Row2(stringResource(R.string.speed_title), if (a.locationAccess) stringResource(R.string.on) else stringResource(R.string.off), stringResource(R.string.speed_access_meta)) { a.askForLocation() }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Toggle(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row2(title, trailing = {
        Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent))
    }) { onChange(!on) }
}

@Composable
private fun Place(title: String, value: String, onSave: (String) -> Unit) {
    val p = LocalPalette.current
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onSave(it.trim()) },
        label = { Text(title, style = style(14)) },
        placeholder = { Text(stringResource(R.string.place_hint), style = style(15)) },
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
