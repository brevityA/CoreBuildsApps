package tv.corebuilds.launcher

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.util.Log

/**
 * Debug only. `adb shell am broadcast -a tv.corebuilds.launcher.SAMPLE_CHANNELS -p <pkg>`
 * publishes two preview channels under Core's own package, the way any TV app
 * does, so the app rows can be checked on an emulator. `--ez clear true` removes them.
 */
class SampleChannels : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.hasExtra("feed")) {
            SampleFeed.set(context, intent.getBooleanExtra("feed", false))
            Log.i("CoreFeeds", "sample feed ${if (SampleFeed.on(context)) "on" else "off"}")
            return
        }
        val cr = context.contentResolver
        cr.delete(TvContract.Channels.CONTENT_URI, null, null)
        if (intent.getBooleanExtra("clear", false)) { Log.i("CoreChannels", "samples cleared"); return }
        val play = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            .setPackage("com.google.android.youtube.tv").toUri(Intent.URI_INTENT_SCHEME)
        val rows = listOf(
            "Recommended" to listOf("Night Harbour", "Glass Mountains", "Orbit Kitchen", "The Long Signal", "Coastline", "Paper Cities", "Low Tide"),
            "New episodes" to listOf("Night Harbour S2", "Orbit Kitchen: Finale", "Coastline Live"),
        )
        var seed = 0
        rows.forEach { (name, titles) ->
            val channel = cr.insert(TvContract.Channels.CONTENT_URI, ContentValues().apply {
                put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
                put(TvContract.Channels.COLUMN_DISPLAY_NAME, name)
                put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, play)
            }) ?: return
            val id = channel.lastPathSegment!!.toLong()
            titles.forEachIndexed { i, title ->
                seed++
                cr.insert(TvContract.PreviewPrograms.CONTENT_URI, ContentValues().apply {
                    put(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, id)
                    put(TvContract.PreviewPrograms.COLUMN_TYPE, TvContract.PreviewPrograms.TYPE_TV_EPISODE)
                    put(TvContract.PreviewPrograms.COLUMN_TITLE, title)
                    put(TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE, "Episode ${i + 1}")
                    put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI, "https://picsum.photos/seed/core$seed/640/360")
                    put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, TvContract.PreviewPrograms.ASPECT_RATIO_16_9)
                    put(TvContract.PreviewPrograms.COLUMN_INTENT_URI, play)
                    put(TvContract.PreviewPrograms.COLUMN_WEIGHT, 100 - i)
                    if (i == 0) {
                        put(TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS, 2_700_000L)
                        put(TvContract.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, 1_200_000L)
                    }
                })
            }
        }
        Log.i("CoreChannels", "samples published")
    }
}
