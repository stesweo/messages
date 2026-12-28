package app.qinmessages;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.provider.Telephony;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The conversation list, and the pages reached from it: new chat, archive and settings. */
public class MainActivity extends Activity {
    private static final int LIST = 0, ARCHIVED = 1, NEW = 2, SETTINGS = 3, BLOCKED = 4;

    /** One row of whichever page is open. */
    private static final class Item {
        String avatar, title, sub, right;
        boolean header, strong;
        Runnable action, menu;
        String number;              // what the Call key dials
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Item> items = new ArrayList<>();
    private final Runnable reload = this::reload;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override
        public void onChange(boolean self) {
            handler.removeCallbacks(reload);
            handler.postDelayed(reload, 300);
        }
    };
    private int page = LIST, generation;
    private LinearLayout header;
    private TextView title, hint;
    private EditText field;
    private ListView list;
    private String forward;         // text or picture waiting for a recipient
    private Uri forwardPicture;

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return items.get(i).action != null; }
        @Override public View getView(int i, View old, ViewGroup parent) { return row(items.get(i)); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.init(this);
        Theme.bars(getWindow());

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Theme.surface);

        title = Ui.text(this, "", 24, Theme.text);
        title.setPadding(Theme.px(16), Theme.px(14), Theme.px(16), Theme.px(8));
        root.addView(title);

        header = Ui.row(this);
        header.setBackground(Theme.shape(Theme.FIELD, Theme.line, 1, 6));
        header.setPadding(Theme.px(8), 0, Theme.px(4), 0);
        field = new EditText(this);
        field.setBackground(null);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setIncludeFontPadding(false);
        field.setMinHeight(0);
        field.setPadding(Theme.px(8), 0, 0, 0);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_ACTION_DONE);
        field.setTextSize(TypedValue.COMPLEX_UNIT_PX, Theme.textPx(20));
        field.setTypeface(Theme.regular);
        field.setTextColor(Theme.text);
        field.setHintTextColor(Theme.dim);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                reload();
            }
        });
        header.addView(Ui.button(this, R.drawable.ic_search, "Search", () -> field.requestFocus()),
                Ui.lp(Theme.px(48), Theme.px(48)));
        header.addView(field, Ui.lp(0, Ui.MATCH, 1f));
        header.addView(Ui.button(this, R.drawable.ic_more, "Options", this::options),
                Ui.lp(Theme.px(48), Theme.px(48)));
        LinearLayout.LayoutParams hp = Ui.lp(Ui.MATCH, Theme.px(58));
        hp.setMargins(Theme.px(10), Theme.px(8), Theme.px(10), Theme.px(4));
        root.addView(header, hp);

        list = Ui.list(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            if (items.get(i).action != null) items.get(i).action.run();
        });
        list.setOnItemLongClickListener((p, v, i, id) -> {
            if (items.get(i).menu == null) return false;
            items.get(i).menu.run();
            return true;
        });
        list.setBackground(Theme.card());
        list.setClipToPadding(true);
        list.setPadding(Theme.px(6), Theme.px(6), Theme.px(6), Theme.px(6));
        LinearLayout.LayoutParams lp = Ui.lp(Ui.MATCH, 0, 1f);
        lp.setMargins(Theme.px(10), 0, Theme.px(10), 0);
        root.addView(list, lp);
        hint = Ui.hint(this, "");
        root.addView(hint);
        setContentView(root);

        show(LIST);
        String[] wanted = {Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS, Manifest.permission.RECEIVE_MMS,
                Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.CALL_PHONE};
        requestPermissions(wanted, 1);
        if (b == null) handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handle(i);
    }

    /** "Send a message" from other apps, and forwarding from a conversation. */
    private void handle(Intent i) {
        String action = i.getAction();
        Uri data = i.getData();
        String text = i.getStringExtra("sms_body");
        if (text == null) text = i.getStringExtra(Intent.EXTRA_TEXT);
        Uri picture = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (Intent.ACTION_SENDTO.equals(action) && data != null) {
            String to = data.getSchemeSpecificPart().split("\\?")[0];
            if (!to.trim().isEmpty()) {
                List<String> numbers = new ArrayList<>();
                for (String n : to.split("[,;]")) if (!n.trim().isEmpty()) numbers.add(n.trim());
                chat(numbers, text, picture);
                return;
            }
        } else if (!Intent.ACTION_SEND.equals(action) && !"app.qinmessages.FORWARD".equals(action)) {
            return;
        }
        forward = text;
        forwardPicture = picture;
        show(NEW);
    }

    private void chat(List<String> numbers, String draft, Uri picture) {
        App.io.execute(() -> {
            long thread = Data.threadFor(this, numbers);
            handler.post(() -> {
                Intent i = new Intent(this, ThreadActivity.class).putExtra("thread", thread)
                        .putExtra("numbers", numbers.toArray(new String[0])).putExtra("draft", draft);
                if (picture != null) {
                    i.putExtra("picture", picture);
                    // A forwarded picture is in the message store, which this app already reads.
                    if (!"mms".equals(picture.getAuthority())) {
                        i.setClipData(android.content.ClipData.newRawUri(null, picture));
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                }
                forward = null;
                forwardPicture = null;
                if (page == NEW) show(LIST);
                startActivity(i);
            });
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        Data.forgetNames();
        watch();
        reload();
    }

    private void watch() {
        getContentResolver().unregisterContentObserver(observer);
        if (Data.has(this, Manifest.permission.READ_SMS)) {
            getContentResolver().registerContentObserver(Data.CHANGES, true, observer);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hint.setVisibility(Prefs.on(this, Prefs.HIDE_HINT) ? View.GONE : View.VISIBLE);
        Data.forgetNames();
        watch();
        reload();
        list.requestFocus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(observer);
    }

    private void show(int to) {
        page = to;
        title.setText(to == NEW ? "New chat" : to == ARCHIVED ? "Archived"
                : to == BLOCKED ? "Blocked numbers" : "Settings");
        title.setVisibility(to == LIST ? View.GONE : View.VISIBLE);
        header.setVisibility(to == LIST || to == NEW ? View.VISIBLE : View.GONE);
        field.setHint(to == NEW ? "Name or number" : "Search messages");
        hint.setText(to == NEW ? "OK: chat  CALL: call" : to == SETTINGS || to == BLOCKED ? "OK: select  BACK: close"
                : "OK: open  hold #: menu");
        field.setText("");
        items.clear();
        adapter.notifyDataSetChanged();
        reload();
        if (to == NEW) field.requestFocus();
        else list.requestFocus();
    }

    private boolean isDefault() {
        return getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(this));
    }

    private void askDefault() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (roles.isRoleAvailable(RoleManager.ROLE_SMS) && !roles.isRoleHeld(RoleManager.ROLE_SMS)) {
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_SMS), 2);
        }
    }

    private void reload() {
        int mine = ++generation;
        int where = page;
        String query = field.getText().toString().trim();
        if (where == SETTINGS) {
            replace(settings());
            return;
        }
        App.io.execute(() -> {
            List<Item> out = where == NEW ? people(query) : where == BLOCKED ? blockedNumbers()
                    : conversations(where == ARCHIVED, query);
            handler.post(() -> {
                if (mine == generation) replace(out);
            });
        });
    }

    private void replace(List<Item> out) {
        items.clear();
        items.addAll(out);
        adapter.notifyDataSetChanged();
    }

    private static Item item(String title, String sub, Runnable action) {
        Item i = new Item();
        i.title = title;
        i.sub = sub;
        i.action = action;
        return i;
    }

    private static Item header(String title) {
        Item i = item(title, null, null);
        i.header = true;
        return i;
    }

    private List<Item> conversations(boolean archived, String query) {
        List<Item> out = new ArrayList<>();
        if (!isDefault() && page == LIST) {
            out.add(item("Set as default", "Needed to send and receive", this::askDefault));
        }
        Set<String> hidden = Prefs.archived(this);
        Set<Long> matches = query.isEmpty() ? Collections.emptySet() : Data.search(this, query);
        String want = query.toLowerCase(Locale.getDefault());
        int shown = 0;
        for (Data.Conversation v : Data.conversations(this)) {
            if (query.isEmpty()) {
                if (hidden.contains(String.valueOf(v.id)) != archived) continue;
            } else if (!v.title.toLowerCase(Locale.getDefault()).contains(want) && !matches.contains(v.id)
                    && !String.join(" ", v.numbers).contains(want)) {
                continue;
            }
            String draft = Prefs.draft(this, v.id);
            Item i = item(v.title, draft.isEmpty() ? v.snippet : "Draft: " + draft, () -> open(v));
            i.avatar = v.title;
            i.right = when(v.date);
            i.strong = v.unread > 0;
            if (v.unread > 0) i.right = "(" + v.unread + ") " + i.right;
            if (v.numbers.size() == 1) i.number = v.numbers.get(0);
            i.menu = () -> conversationMenu(v);
            out.add(i);
            shown++;
        }
        if (shown == 0) {
            out.add(header(query.isEmpty() ? archived ? "Nothing archived" : "No messages yet" : "No match"));
        }
        if (page == LIST && query.isEmpty()) out.add(0, start());
        return out;
    }

    private Item start() {
        Item i = item(Icons.PLUS + "  Start chat", null, () -> show(NEW));
        i.strong = true;
        return i;
    }

    private void open(Data.Conversation v) {
        startActivity(new Intent(this, ThreadActivity.class).putExtra("thread", v.id)
                .putExtra("numbers", v.numbers.toArray(new String[0])));
    }

    private List<Item> people(String query) {
        List<Item> out = new ArrayList<>();
        String typed = query.replaceAll("[ ()-]", "");
        if (typed.matches("\\+?[0-9*#]{3,}")) {
            Item i = item("Send to " + query, null, () -> pick(typed));
            i.avatar = "#";
            i.number = typed;
            out.add(i);
        }
        for (Data.Contact k : Data.contacts(this, query)) {
            Item i = item(k.name, k.label + "  " + Data.pretty(k.number), () -> pick(k.number));
            i.avatar = k.name;
            i.number = k.number;
            out.add(i);
        }
        if (out.isEmpty()) out.add(header("No match"));
        return out;
    }

    private void pick(String number) {
        chat(Collections.singletonList(number), forward, forwardPicture);
    }

    private List<Item> settings() {
        List<Item> out = new ArrayList<>();
        out.add(header("General"));
        out.add(item("Default app", isDefault() ? "This app" : "Another app. OK to change", () -> {
            if (isDefault()) startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
            else askDefault();
        }));
        out.add(item("Notifications", "Sound and alerts", () -> startActivity(
                new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                        .putExtra(Settings.EXTRA_CHANNEL_ID, Notif.CHANNEL))));
        out.add(header("Messages"));
        out.add(item("Blocked numbers", null, () -> show(BLOCKED)));
        out.add(toggle("Delivery reports", Prefs.REPORTS));
        out.add(toggle("Group messaging", Prefs.GROUP));
        out.add(toggle("Auto-download MMS", Prefs.AUTO_MMS));
        out.add(toggle("Hide key hints", Prefs.HIDE_HINT));
        return out;
    }

    private List<Item> blockedNumbers() {
        List<Item> out = new ArrayList<>();
        List<Data.Blocked> blocked = Data.blocked(this);
        if (blocked == null) out.add(header("Set as default app first"));
        else if (blocked.isEmpty()) out.add(header("No blocked numbers"));
        else for (Data.Blocked b : blocked) {
            String number = Data.pretty(b.number);
            String who = b.name != null ? b.name : number;
            Item i = item(who, b.name != null ? number : null, () -> Ui.confirm(this, "Unblock " + who + "?",
                    "Unblock", () -> {
                        Toast.makeText(this, Data.unblock(this, b.number) ? "Unblocked" : "Could not unblock",
                                Toast.LENGTH_SHORT).show();
                        reload();
                    }));
            i.right = "Unblock";
            out.add(i);
        }
        return out;
    }

    private Item toggle(String name, String key) {
        Item i = item(name, null, () -> {
            Prefs.toggle(this, key);
            hint.setVisibility(Prefs.on(this, Prefs.HIDE_HINT) ? View.GONE : View.VISIBLE);
            reload();
        });
        i.right = Prefs.on(this, key) ? "[ON]" : "[OFF]";
        return i;
    }

    private View row(Item i) {
        if (i.header) {
            TextView t = Ui.text(this, i.title, 18, Theme.dim);
            t.setPadding(Theme.px(8), Theme.px(8), Theme.px(8), Theme.px(2));
            return t;
        }
        LinearLayout r = Ui.row(this);
        // Unread rows stand out by their bright, bold text; a fill would read as the cursor.
        r.setBackground(Theme.shape(Theme.surface, Theme.line, 1, 6));
        r.setMinimumHeight(Theme.px(i.avatar != null ? 72 : 56));
        r.setPadding(Theme.px(10), Theme.px(8), Theme.px(12), Theme.px(8));
        if (i.avatar != null) {
            Avatar a = new Avatar(this, 46);
            a.setName(i.avatar);
            LinearLayout.LayoutParams ap = Ui.lp(Ui.WRAP, Ui.WRAP);
            ap.rightMargin = Theme.px(12);
            r.addView(a, ap);
        }
        LinearLayout col = Ui.column(this);
        LinearLayout top = Ui.row(this);
        TextView name = Ui.text(this, i.title, 20, Theme.text);
        if (i.strong) name.setTypeface(Theme.bold);
        Ui.oneLine(name);
        top.addView(name, Ui.lp(0, Ui.WRAP, 1f));
        if (i.right != null) {
            TextView right = Ui.text(this, i.right, 15, i.strong ? Theme.text : Theme.dim);
            right.setPadding(Theme.px(8), 0, 0, 0);
            top.addView(right);
        }
        col.addView(top);
        if (i.sub != null) {
            TextView sub = Ui.text(this, i.sub, 16, i.strong ? Theme.text : Theme.dim);
            Ui.oneLine(sub);
            sub.setPadding(0, Theme.px(6), 0, 0);
            col.addView(sub);
        }
        r.addView(col, Ui.lp(0, Ui.WRAP, 1f));
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private static String when(long date) {
        if (DateUtils.isToday(date)) return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(date));
        return new SimpleDateFormat("MMM d", Locale.US).format(new Date(date));
    }

    private void options() {
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Start chat", () -> show(NEW));
        m.put("Archived", () -> show(ARCHIVED));
        m.put("Settings", () -> show(SETTINGS));
        Ui.menu(this, "Messages", m);
    }

    private void conversationMenu(Data.Conversation v) {
        Map<String, Runnable> m = new LinkedHashMap<>();
        m.put("Open", () -> open(v));
        if (v.numbers.size() == 1) m.put("Call", () -> call(v.numbers.get(0)));
        if (v.unread > 0) m.put("Mark read", () -> App.io.execute(() -> {
            Data.markRead(this, v.id);
            Notif.cancel(this, v.id);
        }));
        boolean archived = Prefs.archived(this).contains(String.valueOf(v.id));
        m.put(archived ? "Unarchive" : "Archive", () -> {
            Prefs.setArchived(this, v.id, !archived);
            reload();
        });
        m.put("Delete", () -> Ui.confirm(this, "Delete conversation?", "Delete", () -> {
            if (!isDefault()) {
                askDefault();
                return;
            }
            App.io.execute(() -> {
                Data.deleteThread(this, v.id);
                Notif.cancel(this, v.id);
                handler.post(this::reload);
            });
        }));
        if (v.numbers.size() == 1) m.put("Block number", () -> Ui.confirm(this, "Block " + v.title + "?", "Block",
                () -> Toast.makeText(this, Data.block(this, v.numbers.get(0)) ? "Blocked"
                        : "Set as default app first", Toast.LENGTH_SHORT).show()));
        if (page == LIST) {
            m.put("Archived", () -> show(ARCHIVED));
            m.put("Settings", () -> show(SETTINGS));
        }
        Ui.menu(this, v.title, m);
    }

    private void call(String number) {
        Uri u = Uri.fromParts("tel", number, null);
        boolean direct = Data.has(this, Manifest.permission.CALL_PHONE);
        startActivity(new Intent(direct ? Intent.ACTION_CALL : Intent.ACTION_DIAL, u));
    }

    private Item selected() {
        int i = list.hasFocus() ? list.getSelectedItemPosition() : -1;
        return i >= 0 && i < items.size() ? items.get(i) : null;
    }

    private void openMenu() {
        Item i = selected();
        if (i != null && i.menu != null) i.menu.run();
        else options();
    }

    /** Holding # opens the menu, except while typing, where # belongs to the keyboard. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_POUND && !(getCurrentFocus() instanceof EditText)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 1) openMenu();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        Item i = selected();
        if (code == KeyEvent.KEYCODE_MENU) {
            openMenu();
            return true;
        }
        if (code == KeyEvent.KEYCODE_CALL && i != null && i.number != null) {
            call(i.number);
            return true;
        }
        return super.onKeyUp(code, e);
    }

    @Override
    public void onBackPressed() {
        if (page == BLOCKED) {
            show(SETTINGS);
        } else if (page != LIST) {
            forward = null;
            forwardPicture = null;
            show(LIST);
        } else if (field.getText().length() > 0) {
            field.setText("");
            list.requestFocus();
        } else {
            super.onBackPressed();
        }
    }
}
