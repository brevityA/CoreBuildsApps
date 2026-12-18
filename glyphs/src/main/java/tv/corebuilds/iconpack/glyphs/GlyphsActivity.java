package tv.corebuilds.iconpack.glyphs;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

import java.util.List;

/**
 * The discovery carrier: translucent, no UI of its own.
 *
 * Launchers find an icon pack by the intent filters on one of its activities,
 * so this activity exists to carry them. What a launcher does with it:
 *
 * <ul>
 *   <li>Reads res/xml/appfilter.xml and the drawables straight out of this
 *       package. No code runs; that is the auto-apply path, and it is why this
 *       package exists: the icon pack itself maps every app to its 16:9
 *       banner, and this one maps the same apps to their square glyphs.</li>
 *   <li>Asks for a single icon (the ACTION_PICK_ICON family). When the icon
 *       pack is installed the request is forwarded there with
 *       FLAG_ACTIVITY_FORWARD_RESULT: the chosen icon goes straight back to
 *       the launcher that asked, as if the icon pack had been asked
 *       directly. The forward is marked {@link #EXTRA_PICK_GLYPHS}, so the
 *       picker answers with glyphs only - asked through this pack, the
 *       launcher gets this pack's art. With no icon pack installed,
 *       {@link GlyphsPickerActivity} answers it from this pack's own
 *       glyphs, forwarded the same way.</li>
 *   <li>Opens the pack from its list. That is {@link GlyphsHomeActivity}'s
 *       job now, so a non-pick open shows this package's own screen instead of
 *       bouncing to the icon pack. This activity hands over rather than
 *       showing it itself because its window has to stay translucent: an
 *       opaque one would flash on every forwarded pick.</li>
 * </ul>
 */
public class GlyphsActivity extends Activity {

    /**
     * The icon pack this twin belongs to: its own id without ".glyphs".
     * tv.corebuilds.iconpack.glyphs -> tv.corebuilds.iconpack (sideload) and
     * tv.corebuilds.iconpack.glyphs.play -> tv.corebuilds.iconpack.play
     * (Google Play), so a Play pick goes to the Play app whenever it is
     * installed. {@link #iconPacksFor} adds the fallback.
     */
    static String iconPackFor(String ownPackage) {
        return ownPackage.replace(".glyphs", "");
    }

    /**
     * Where a pick or the home screen's Open button may go, best first: this
     * twin's own icon pack, then the other build of it (Google Play for the
     * sideload twin, sideload for the Play twin). The second only matters
     * when the first is missing, which a hand-installed companion can be: the
     * Play pack beside a GitHub glyphs pack used to cancel every pick without
     * a word.
     */
    static String[] iconPacksFor(String ownPackage) {
        String own = iconPackFor(ownPackage);
        String other = own.endsWith(".play")
                ? own.substring(0, own.length() - ".play".length())
                : own + ".play";
        return new String[] {own, other};
    }

    /** GlyphsCompanion.EXTRA_PICK_GLYPHS in the icon pack; kept equal by tests. */
    static final String EXTRA_PICK_GLYPHS = "tv.corebuilds.iconpack.extra.PICK_GLYPHS";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        try {
            if (isPickRequest(in)) {
                Intent forward = new Intent(in);
                forward.setComponent(null);
                forward.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
                forward.putExtra(EXTRA_PICK_GLYPHS, true);
                String iconPack = firstPicker(forward, iconPacksFor(getPackageName()));
                if (iconPack != null) {
                    forward.setPackage(iconPack);
                    startActivity(forward);
                } else {
                    // No icon pack installed: this pack answers the pick
                    // itself, from the glyphs it ships. The result still goes
                    // straight back to the launcher that asked.
                    Intent own = new Intent(in);
                    own.setComponent(new ComponentName(this, GlyphsPickerActivity.class));
                    own.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
                    startActivity(own);
                }
            } else {
                // Not a pick: a launcher or the user opened the pack. Hand to
                // this package's own screen, which is what says what the pack
                // covers and where the Art style toggle lives.
                startActivity(new Intent(this, GlyphsHomeActivity.class));
            }
        } catch (RuntimeException e) {
            // The icon pack refused the hand-off. Answer the caller rather
            // than leave it waiting on a result.
            setResult(RESULT_CANCELED);
        }
        finish();
    }

    /** The first of {@code packages} with an activity that answers {@code pick}, or null. */
    private String firstPicker(Intent pick, String[] packages) {
        for (String pkg : packages) {
            List<?> found = getPackageManager().queryIntentActivities(
                    new Intent(pick).setPackage(pkg), 0);
            if (!found.isEmpty()) return pkg;
        }
        return null;
    }

    static boolean isPickRequest(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        if (action == null) return false;
        if (action.endsWith("PICK_ICON")) return true;
        // Nova asks for a picker with its THEMES action plus a category.
        return "org.adw.launcher.THEMES".equals(action)
                && intent.hasCategory("com.novalauncher.category.CUSTOM_ICON_PICKER");
    }
}
