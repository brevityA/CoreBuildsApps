package tv.corebuilds.drive

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.Calendar

/**
 * A slim Core Drive bar on the left edge over full-screen apps (Waze, Maps) during a drive:
 * back to Core Drive (with a dot for new messages), play/pause, next, and the mic. Drag it up
 * or down by its handle. Shown only while Core Drive is out of sight, and only with "Display
 * over other apps", which the driver turns on in Android's settings. Main thread only.
 */
object FloatingBar {
    private const val TAG = "CoreDriveBar"
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var params: WindowManager.LayoutParams? = null

    fun showIfWanted(context: Context) {
        val app = context.applicationContext
        if (!DrivePrefs.read(app).floatingBar || !Settings.canDrawOverlays(app) || !DriveSession.isActive(app)) return
        show(app)
    }

    private fun show(app: Context) {
        if (view != null) return
        val wm = app.getSystemService(WindowManager::class.java)
        val o = OverlayOwner().also { it.start() }
        val v = ComposeView(app).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { Bar(app) { dy -> move(wm, dy) } }
        }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; x = 0; y = 0 }
        try {
            wm.addView(v, p)
            view = v; owner = o; params = p
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot show the bar", e)
            o.stop()
        }
    }

    private fun move(wm: WindowManager, dy: Float) {
        val v = view ?: return
        val p = params ?: return
        // Centred vertically: keep the whole bar on screen.
        val room = ((wm.currentWindowMetrics.bounds.height() - v.height) / 2).coerceAtLeast(0)
        p.y = (p.y + dy.toInt()).coerceIn(-room, room)
        try { wm.updateViewLayout(v, p) } catch (_: RuntimeException) {}
    }

    fun hide() {
        val v = view ?: return
        try { v.context.getSystemService(WindowManager::class.java).removeView(v) } catch (_: RuntimeException) {}
        owner?.stop()
        view = null; owner = null; params = null
    }

    val showing get() = view != null

    fun openCoreDrive(context: Context, voice: Boolean = false) {
        hide()
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(MainActivity.EXTRA_VOICE, voice),
        )
    }
}

@Composable
private fun Bar(app: Context, onDrag: (Float) -> Unit) {
    val s = DrivePrefs.read(app)
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val p = if (DayNight.isNight(s.shade, hour)) Looks.NIGHT else Looks.DAY
    val np by MediaHub.state.collectAsState()
    val messages by MessageHub.messages.collectAsState()
    CompositionLocalProvider(LocalPalette provides p) {
        Column(
            Modifier.padding(6.dp).clip(RoundedCornerShape(30.dp)).background(p.surface)
                .border(2.dp, p.accent, RoundedCornerShape(30.dp)).padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Grip: drag here to move the bar up or down.
            Box(
                Modifier.width(44.dp).height(22.dp).pointerInput(Unit) { detectVerticalDragGestures { _, dy -> onDrag(dy) } },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.width(24.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(p.text2)) }
            Box {
                BarButton(Glyph.CAR, p.accent, p.onAccent) { FloatingBar.openCoreDrive(app) }
                val unread = messages.count { !it.answered }
                if (unread > 0) Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(20.dp).clip(CircleShape).background(p.ember),
                    contentAlignment = Alignment.Center,
                ) { Text("$unread", style = TextStyle(fontFamily = Looks.outfit, fontSize = 11.sp, fontWeight = FontWeight.Bold), color = androidx.compose.ui.graphics.Color.White) }
            }
            Spacer(Modifier.height(8.dp))
            if (np != null) {
                BarButton(if (np?.playing == true) Glyph.PAUSE else Glyph.PLAY, p.raised, p.text) { MediaHub.playPause() }
                Spacer(Modifier.height(8.dp))
                BarButton(Glyph.NEXT, p.raised, p.text) { MediaHub.next() }
                Spacer(Modifier.height(8.dp))
            }
            BarButton(Glyph.MIC, p.raised, p.accent) { FloatingBar.openCoreDrive(app, voice = true) }
        }
    }
}

@Composable
private fun BarButton(glyph: Glyph, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color, size: Dp = 52.dp, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        GlyphIcon(glyph, fg, size * 0.46f)
    }
}

/** Lifecycle and saved state for a ComposeView that lives in an overlay window, not an activity. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    fun start() {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun stop() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
