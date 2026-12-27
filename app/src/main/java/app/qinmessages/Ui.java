package app.qinmessages;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Ui {
    private Ui() {}

    /** [size] is in reference pixels, see [Theme.px]. */
    static TextView text(Context c, CharSequence s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Theme.textPx(size));
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(Theme.bold);
        if (color == Theme.text) Theme.glow(t, color);
        return t;
    }

    static void oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** A frame around whatever the D-pad or a finger is on. */
    static Drawable selector() {
        StateListDrawable s = new StateListDrawable();
        Drawable on = Theme.shape(0, Theme.text, 2.5f, 6);
        s.addState(new int[]{android.R.attr.state_focused}, on);
        s.addState(new int[]{android.R.attr.state_pressed}, on);
        s.addState(new int[]{}, new ColorDrawable(0));
        return s;
    }

    static ImageView button(Context c, int icon, String label, Runnable action) {
        ImageView v = new ImageView(c);
        v.setImageResource(icon);
        v.setImageTintList(ColorStateList.valueOf(Theme.text));
        v.setPadding(Theme.px(12), Theme.px(12), Theme.px(12), Theme.px(12));
        v.setContentDescription(label);
        v.setFocusable(true);
        v.setDefaultFocusHighlightEnabled(false);
        v.setForeground(selector());
        v.setOnClickListener(x -> action.run());
        return v;
    }

    /** A list that keeps the D-pad cursor framed. */
    static ListView list(Context c) {
        ListView l = new ListView(c);
        l.setDivider(new ColorDrawable(0));
        l.setDividerHeight(Theme.px(6));
        l.setSelector(Theme.shape(0, Theme.text, 2.5f, 6));
        l.setDrawSelectorOnTop(true);
        l.setVerticalScrollBarEnabled(false);
        l.setClipToPadding(false);
        l.setPadding(Theme.px(10), Theme.px(4), Theme.px(10), Theme.px(4));
        return l;
    }

    static TextView hint(Context c, String s) {
        TextView t = text(c, s, 16, Theme.dim);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Theme.px(8), 0, Theme.px(8));
        t.setVisibility(Prefs.on(c, Prefs.HIDE_HINT) ? View.GONE : View.VISIBLE);
        return t;
    }

    /** A list of choices; OK or a tap runs one, Back closes. */
    static void menu(Activity a, String title, Map<String, Runnable> choices) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = column(a);
        box.setBackground(Theme.shape(Theme.surface, Theme.text, 1.5f, 7));
        box.setPadding(Theme.px(4), Theme.px(10), Theme.px(4), Theme.px(8));
        TextView head = text(a, "// " + title, 18, Theme.dim);
        oneLine(head);
        head.setPadding(Theme.px(12), 0, Theme.px(12), Theme.px(6));
        box.addView(head);
        List<String> names = new ArrayList<>(choices.keySet());
        ListView list = list(a);
        list.setAdapter(new ArrayAdapter<String>(a, 0, names) {
            @Override
            public View getView(int pos, View old, ViewGroup parent) {
                TextView t = text(a, names.get(pos), 21, Theme.text);
                t.setPadding(Theme.px(10), Theme.px(12), Theme.px(10), Theme.px(12));
                return t;
            }
        });
        list.setOnItemClickListener((p, v, pos, id) -> {
            d.dismiss();
            choices.get(names.get(pos)).run();
        });
        box.addView(list);
        d.setContentView(box);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        d.getWindow().setLayout(Theme.px(440), WRAP);
        d.show();
    }

    static void confirm(Activity a, String question, String yes, Runnable action) {
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Cancel", () -> {});
        m.put(yes, action);
        menu(a, question, m);
    }
}
