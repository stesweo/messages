package app.qinmessages;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

final class Prefs {
    private Prefs() {}

    static final String REPORTS = "reports", GROUP = "group", AUTO_MMS = "autoMms", HIDE_HINT = "hideHint";

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("messages", Context.MODE_PRIVATE);
    }

    /** Group messaging and automatic picture downloads start on, the rest off. */
    static boolean on(Context c, String key) {
        return sp(c).getBoolean(key, key.equals(GROUP) || key.equals(AUTO_MMS) || key.equals(HIDE_HINT));
    }

    static void toggle(Context c, String key) {
        sp(c).edit().putBoolean(key, !on(c, key)).apply();
    }

    static Set<String> archived(Context c) {
        return new HashSet<>(sp(c).getStringSet("archived", new HashSet<>()));
    }

    static void setArchived(Context c, long thread, boolean on) {
        Set<String> s = archived(c);
        if (on ? s.add(String.valueOf(thread)) : s.remove(String.valueOf(thread))) {
            sp(c).edit().putStringSet("archived", s).apply();
        }
    }

    static String draft(Context c, long thread) {
        return sp(c).getString("draft" + thread, "");
    }

    static void setDraft(Context c, long thread, String text) {
        if (text.trim().isEmpty()) sp(c).edit().remove("draft" + thread).apply();
        else sp(c).edit().putString("draft" + thread, text).apply();
    }
}
