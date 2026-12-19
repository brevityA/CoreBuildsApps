package tv.corebuilds.iconpack.glyphs;

import android.app.Activity;
import android.content.Intent;
import android.content.res.XmlResourceParser;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The Glyphs Pack's own single-icon picker.
 *
 * <p>A launcher's "choose icon" request is forwarded to the Core Builds Icon
 * Pack when one is installed (its picker has search and answers with glyphs
 * only when asked through this pack). This screen is for when none is: the
 * twin is a complete pack on its own, so a pick is answered here from the
 * glyphs it ships, instead of closing on nothing.
 *
 * <p>The list is this package's generated {@code res/xml/drawable.xml}, the
 * same one launchers' icon browsers read, in its own sections. The answer is
 * the ADW contract the icon pack's IconPicker sends: the resource, plus a
 * bitmap for launchers that only read that.
 *
 * <p>Framework widgets only, like the home screen: one row of section
 * buttons, a grid below it, D-pad first.
 */
public class GlyphsPickerActivity extends Activity {

    /**
     * Pixel budget of the bitmap extra (192x192 for a glyph). The result
     * travels inline in one binder transaction with the bitmap twice
     * (EXTRA_SHORTCUT_ICON and "icon"): at 256x256 that was 528,580 bytes and
     * Android refused to resume the launcher (TransactionTooLargeException).
     * Same budget as the icon pack's IconPicker; launchers that can, use the
     * resource instead.
     */
    static final int RESULT_BITMAP_PIXELS = 256 * 144;

    /** Grid thumbnails: the 512px art decoded at a quarter. */
    private static final int THUMB_SAMPLE = 4;

    private static final class Section {
        final String title;
        final List<Integer> icons = new ArrayList<>();
        Section(String title) { this.title = title; }
    }

    private final List<Section> sections = new ArrayList<>();
    private final List<Integer> all = new ArrayList<>();
    private final List<Integer> shown = new ArrayList<>();
    private final LruCache<Integer, Bitmap> thumbs = new LruCache<Integer, Bitmap>(16 * 1024 * 1024) {
        @Override
        protected int sizeOf(Integer key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private GlyphAdapter adapter;
    private TextView focusedName;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setResult(RESULT_CANCELED);
        setContentView(R.layout.glyphs_picker);

        readSections();
        focusedName = findViewById(R.id.picker_focused);
        TextView counts = findViewById(R.id.picker_counts);
        counts.setText(getString(R.string.glyphs_picker_counts, all.size()));

        GridView grid = findViewById(R.id.picker_grid);
        adapter = new GlyphAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, id) -> deliver(shown.get(position)));
        grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                focusedName.setText(getResources().getResourceEntryName(shown.get(position)));
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
                focusedName.setText("");
            }
        });

        LinearLayout chips = findViewById(R.id.picker_sections);
        addChip(chips, getString(R.string.glyphs_picker_all), all, true);
        for (Section s : sections) {
            addChip(chips, s.title, s.icons, false);
        }
        show(all);
    }

    private void addChip(LinearLayout row, String label, List<Integer> icons, boolean first) {
        Button chip = (Button) LayoutInflater.from(this).inflate(R.layout.glyphs_picker_chip, row, false);
        chip.setText(label);
        // Focus picks the section, as the icon pack's chips do: the remote
        // walks the row and the grid follows, then Down goes into it.
        chip.setOnFocusChangeListener((v, has) -> {
            if (has) select(row, chip, icons);
        });
        chip.setOnClickListener(v -> select(row, chip, icons));
        row.addView(chip);
        if (first) chip.requestFocus();
    }

    /** Show a section and outline its button, which stays marked while the grid has focus. */
    private void select(LinearLayout row, View chip, List<Integer> icons) {
        for (int i = 0; i < row.getChildCount(); i++) {
            row.getChildAt(i).setActivated(row.getChildAt(i) == chip);
        }
        show(icons);
    }

    private void show(List<Integer> icons) {
        if (shown.equals(icons)) return;
        shown.clear();
        shown.addAll(icons);
        adapter.notifyDataSetChanged();
        ((GridView) findViewById(R.id.picker_grid)).setSelection(0);
    }

    /** Sections of drawable.xml, "Square · " dropped. Names that resolve nowhere are skipped. */
    private void readSections() {
        XmlResourceParser parser = null;
        try {
            parser = getResources().getXml(R.xml.drawable);
            Section current = null;
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    if ("category".equals(parser.getName())) {
                        String title = parser.getAttributeValue(null, "title");
                        title = title == null ? "" : title.replaceFirst("^Square · ", "");
                        current = new Section(title);
                        sections.add(current);
                    } else if ("item".equals(parser.getName())) {
                        String name = parser.getAttributeValue(null, "drawable");
                        int id = name == null ? 0
                                : getResources().getIdentifier(name, "drawable", getPackageName());
                        if (id != 0) {
                            if (current == null) {
                                current = new Section("");
                                sections.add(current);
                            }
                            current.icons.add(id);
                            if (!all.contains(id)) all.add(id);
                        }
                    }
                }
                event = parser.next();
            }
        } catch (XmlPullParserException | IOException | RuntimeException e) {
            // An unreadable list shows an empty grid; Back still cancels.
        } finally {
            if (parser != null) parser.close();
        }
        // Not removeIf: that is API 24, and this module's minSdk is 21.
        for (int i = sections.size() - 1; i >= 0; i--) {
            if (sections.get(i).icons.isEmpty()) sections.remove(i);
        }
    }

    /** The ADW pick answer, as the icon pack's IconPicker.deliver sends it. */
    @SuppressWarnings("deprecation")
    private void deliver(int resId) {
        Intent result = new Intent();
        result.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
                Intent.ShortcutIconResource.fromContext(this, resId));
        Bitmap bitmap = resultBitmap(resId);
        if (bitmap != null) {
            result.putExtra(Intent.EXTRA_SHORTCUT_ICON, bitmap);
            result.putExtra("icon", bitmap);
        }
        setResult(RESULT_OK, result);
        finish();
    }

    private Bitmap resultBitmap(int resId) {
        try {
            Bitmap full = BitmapFactory.decodeResource(getResources(), resId);
            if (full == null) return null;
            long pixels = (long) full.getWidth() * full.getHeight();
            if (pixels <= RESULT_BITMAP_PIXELS) return full;
            double scale = Math.sqrt(RESULT_BITMAP_PIXELS / (double) pixels);
            Bitmap small = Bitmap.createScaledBitmap(full,
                    Math.max(1, (int) (full.getWidth() * scale)),
                    Math.max(1, (int) (full.getHeight() * scale)), true);
            if (small != full) full.recycle();
            return small;
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    private Bitmap thumb(int resId) {
        Bitmap b = thumbs.get(resId);
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = THUMB_SAMPLE;
            b = BitmapFactory.decodeResource(getResources(), resId, o);
            if (b != null) thumbs.put(resId, b);
        }
        return b;
    }

    private final class GlyphAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return shown.get(position); }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ImageView view = convertView instanceof ImageView ? (ImageView) convertView
                    : (ImageView) LayoutInflater.from(GlyphsPickerActivity.this)
                            .inflate(R.layout.glyphs_picker_cell, parent, false);
            int resId = shown.get(position);
            view.setImageBitmap(thumb(resId));
            view.setContentDescription(getResources().getResourceEntryName(resId).replace('_', ' '));
            return view;
        }
    }
}
