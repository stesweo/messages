package app.qinmessages;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Telephony;
import android.text.InputType;
import android.text.format.DateUtils;
import android.text.util.Linkify;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One conversation and the box to reply in. */
public class ThreadActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Data.Message> messages = new ArrayList<>();
    private final LruCache<Long, Bitmap> pictures = new LruCache<>(20);
    private final Runnable reload = this::reload;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override
        public void onChange(boolean self) {
            handler.removeCallbacks(reload);
            handler.postDelayed(reload, 300);
        }
    };
    private long thread;
    private List<String> numbers = new ArrayList<>();
    private String title = "";
    private Uri picture;
    private TextView name, attached, unsubscribe;
    private Avatar avatar;
    private ListView list;
    private EditText box;
    private boolean visible;

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return messages.size(); }
        @Override public Object getItem(int i) { return messages.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View old, ViewGroup parent) { return bubble(i); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.init(this);
        Theme.bars(getWindow());
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Theme.surface);

        LinearLayout top = Ui.row(this);
        top.setPadding(Theme.px(4), Theme.px(6), Theme.px(4), Theme.px(6));
        top.addView(Ui.button(this, R.drawable.ic_back, "Back", this::finish), Ui.lp(Theme.px(48), Theme.px(48)));
        avatar = new Avatar(this, 40);
        top.addView(avatar);
        name = Ui.text(this, "", 21, Theme.text);
        Ui.oneLine(name);
        name.setPadding(Theme.px(10), 0, 0, 0);
        top.addView(name, Ui.lp(0, Ui.WRAP, 1f));
        top.addView(Ui.button(this, R.drawable.ic_call, "Call", this::call), Ui.lp(Theme.px(48), Theme.px(48)));
        top.addView(Ui.button(this, R.drawable.ic_more, "Options", this::options), Ui.lp(Theme.px(48), Theme.px(48)));
        root.addView(top);
        View line = new View(this);
        line.setBackgroundColor(Theme.line);
        root.addView(line, Ui.lp(Ui.MATCH, 1));

        list = Ui.list(this);
        list.setId(View.generateViewId());
        list.setStackFromBottom(true);
        list.setTranscriptMode(ListView.TRANSCRIPT_MODE_NORMAL);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> messageMenu(messages.get(i)));
        root.addView(list, Ui.lp(Ui.MATCH, 0, 1f));

        attached = Ui.text(this, "", 16, Theme.dim);
        attached.setPadding(Theme.px(16), Theme.px(4), Theme.px(16), Theme.px(4));
        attached.setVisibility(View.GONE);
        attached.setOnClickListener(v -> attach(null));
        root.addView(attached);

        unsubscribe = Ui.text(this, "Unsubscribe to stop receiving messages", 16, Theme.text);
        unsubscribe.setId(View.generateViewId());
        unsubscribe.setGravity(Gravity.CENTER);
        unsubscribe.setPadding(Theme.px(12), Theme.px(10), Theme.px(12), Theme.px(10));
        unsubscribe.setBackground(Theme.shape(Theme.surface, Theme.line, 1, 6));
        unsubscribe.setFocusable(true);
        unsubscribe.setVisibility(View.GONE);
        unsubscribe.setOnFocusChangeListener((v, on) -> v.setBackground(
                Theme.shape(on ? Theme.cardHi : Theme.surface, on ? Theme.text : Theme.line, 1, 6)));
        unsubscribe.setOnClickListener(v -> unsubscribe());
        root.addView(unsubscribe);

        LinearLayout bottom = Ui.row(this);
        bottom.setPadding(Theme.px(2), Theme.px(4), Theme.px(8), Theme.px(6));
        bottom.addView(Ui.button(this, R.drawable.ic_add, "Attach a picture", this::choosePicture),
                Ui.lp(Theme.px(48), Theme.px(52)));
        box = new EditText(this);
        box.setId(View.generateViewId());
        box.setBackground(Theme.shape(Theme.surface, Theme.line, 1, 6));
        box.setPadding(Theme.px(12), Theme.px(10), Theme.px(12), Theme.px(10));
        box.setTextSize(TypedValue.COMPLEX_UNIT_PX, Theme.textPx(19));
        box.setTypeface(Theme.regular);
        box.setTextColor(Theme.text);
        box.setHintTextColor(Theme.dim);
        box.setHint("Text message");
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        box.setMaxLines(3);
        box.setNextFocusUpId(list.getId());
        box.setOnFocusChangeListener((v, on) -> v.setBackground(
                Theme.shape(on ? Theme.cardHi : Theme.surface, on ? Theme.text : Theme.line, 1, 6)));
        list.setNextFocusDownId(box.getId());
        bottom.addView(box, Ui.lp(0, Ui.WRAP, 1f));
        ImageView send = Ui.button(this, R.drawable.ic_send, "Send", this::send);
        LinearLayout.LayoutParams sp = Ui.lp(Theme.px(52), Theme.px(52));
        sp.leftMargin = Theme.px(4);
        bottom.addView(send, sp);
        root.addView(bottom);
        root.addView(Ui.hint(this, "OK:send  UP:messages  MENU:options"));
        setContentView(root);

        open(getIntent());
        box.requestFocus();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        saveDraft();
        open(i);
        reload();
    }

    private void open(Intent i) {
        thread = i.getLongExtra("thread", -1);
        String[] given = i.getStringArrayExtra("numbers");
        numbers = given == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(given));
        String draft = i.getStringExtra("draft");
        box.setText(draft != null ? draft : Prefs.draft(this, thread));
        box.setSelection(box.length());
        attach(i.getParcelableExtra("picture"));
        messages.clear();
        adapter.notifyDataSetChanged();
        retitle();
    }

    private void retitle() {
        App.io.execute(() -> {
            if (numbers.isEmpty()) numbers = Data.numbersOf(this, thread);
            String t = Data.title(this, numbers);
            boolean business = numbers.size() == 1 && Rcs.businessName(numbers.get(0)) != null;
            handler.post(() -> {
                // The bar sits between the messages and the text box, for the D-pad too.
                unsubscribe.setVisibility(business ? View.VISIBLE : View.GONE);
                box.setNextFocusUpId(business ? unsubscribe.getId() : list.getId());
                list.setNextFocusDownId(business ? unsubscribe.getId() : box.getId());
                unsubscribe.setNextFocusUpId(list.getId());
                unsubscribe.setNextFocusDownId(box.getId());
                title = t;
                name.setText(t);
                avatar.setName(t);
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        Notif.showing = thread;
        Notif.cancel(this, thread);
        if (Data.has(this, Manifest.permission.READ_SMS)) {
            getContentResolver().registerContentObserver(Data.CHANGES, true, observer);
        }
        reload();
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        Notif.showing = -1;
        getContentResolver().unregisterContentObserver(observer);
        saveDraft();
    }

    private void saveDraft() {
        Prefs.setDraft(this, thread, box.getText().toString());
    }

    private void reload() {
        long wanted = thread;
        App.io.execute(() -> {
            List<Data.Message> out = Data.messages(this, wanted);
            if (visible) Data.markRead(this, wanted);
            handler.post(() -> {
                if (wanted != thread) return;
                Notif.showing = visible ? thread : -1;
                messages.clear();
                messages.addAll(out);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private View bubble(int i) {
        Data.Message m = messages.get(i);
        LinearLayout col = Ui.column(this);
        col.setGravity(m.mine ? Gravity.END : Gravity.START);
        if (i == 0 || !day(messages.get(i - 1).date).equals(day(m.date))) {
            TextView d = Ui.text(this, "// " + day(m.date), 15, Theme.dim);
            d.setGravity(Gravity.CENTER);
            d.setPadding(0, Theme.px(6), 0, Theme.px(10));
            col.addView(d, Ui.lp(Ui.MATCH, Ui.WRAP));
        }
        LinearLayout body = Ui.column(this);
        body.setBackground(Theme.shape(m.mine ? Theme.cardHi : Theme.surface,
                m.failed ? Theme.hang : m.mine ? Theme.text : Theme.line, 1, 6));
        body.setPadding(Theme.px(14), Theme.px(10), Theme.px(14), Theme.px(10));
        if (m.pending) body.addView(Ui.text(this, "Picture message. OK to download", 18, Theme.dim));
        for (Data.Part p : m.parts) {
            if (p.type.startsWith("image/")) {
                ImageView v = new ImageView(this);
                v.setAdjustViewBounds(true);
                v.setMaxHeight(Theme.px(240));
                v.setMaxWidth(Theme.px(300));
                thumbnail(v, p);
                body.addView(v, Ui.lp(Theme.px(260), Ui.WRAP));
            } else {
                body.addView(Ui.text(this, "[" + (p.name != null ? p.name : p.type) + "]", 17, Theme.dim));
            }
        }
        if (!m.body.isEmpty()) {
            TextView t = Ui.text(this, m.body, 19, Theme.text);
            t.setTypeface(Theme.regular);
            t.setShadowLayer(0, 0, 0, 0);
            t.setLineSpacing(0, 1.2f);
            t.setMaxWidth(Theme.px(360));
            // Underlined, but OK and taps still belong to the message: links open from its menu.
            t.setAutoLinkMask(0);
            t.setLinkTextColor(Theme.dim);
            Linkify.addLinks(t, Linkify.WEB_URLS | Linkify.PHONE_NUMBERS);
            t.setMovementMethod(null);
            t.setFocusable(false);
            t.setClickable(false);
            t.setLongClickable(false);
            body.addView(t);
        }
        col.addView(body, Ui.lp(Ui.WRAP, Ui.WRAP));
        String who = numbers.size() > 1 && !m.mine && m.from != null ? Data.nameFor(this, m.from) + " · " : "";
        String state = m.failed ? " · Not sent" : m.sending ? " · Sending" : m.delivered ? " · Delivered" : "";
        TextView stamp = Ui.text(this, who + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(m.date)) + state,
                13, m.failed ? Theme.hang : Theme.dim);
        stamp.setPadding(Theme.px(2), Theme.px(4), Theme.px(2), 0);
        col.addView(stamp, Ui.lp(Ui.WRAP, Ui.WRAP));
        return col;
    }

    private static String day(long date) {
        if (DateUtils.isToday(date)) return "Today";
        if (DateUtils.isToday(date + DateUtils.DAY_IN_MILLIS)) return "Yesterday";
        return new SimpleDateFormat("MMM d, yyyy", Locale.US).format(new Date(date));
    }

    private Bitmap decode(Uri uri, int max) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), uri), (d, info, src) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float scale = Math.min(1f, max / (float) Math.max(w, h));
            d.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
        });
    }

    private void thumbnail(ImageView v, Data.Part p) {
        Bitmap hit = pictures.get(p.id);
        if (hit != null) {
            v.setImageBitmap(hit);
            return;
        }
        v.setMinimumHeight(Theme.px(180));
        App.io.execute(() -> {
            try {
                Bitmap b = decode(p.uri(), 320);
                pictures.put(p.id, b);
                handler.post(adapter::notifyDataSetChanged);
            } catch (IOException | RuntimeException ignored) {
            }
        });
    }

    private void view(Data.Part p) {
        App.io.execute(() -> {
            try {
                Bitmap b = decode(p.uri(), 1280);
                handler.post(() -> {
                    Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
                    ImageView v = new ImageView(this);
                    v.setImageBitmap(b);
                    v.setOnClickListener(x -> d.dismiss());
                    d.setContentView(v);
                    d.show();
                });
            } catch (IOException | RuntimeException e) {
                handler.post(() -> toast("Could not open the picture"));
            }
        });
    }

    /** Copies an attachment into the phone's Pictures or Downloads. */
    private void save(Data.Part p) {
        App.io.execute(() -> {
            boolean image = p.type.startsWith("image/");
            ContentValues v = new ContentValues();
            String ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(p.type);
            v.put(MediaStore.MediaColumns.DISPLAY_NAME,
                    "message-" + p.id + (ext == null ? "" : "." + ext));
            v.put(MediaStore.MediaColumns.MIME_TYPE, p.type);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    image ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_DOWNLOADS);
            boolean ok = false;
            try {
                Uri out = getContentResolver().insert(image ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                try (InputStream in = getContentResolver().openInputStream(p.uri());
                     OutputStream to = getContentResolver().openOutputStream(out)) {
                    to.write(Data.readAll(in));
                    ok = true;
                }
            } catch (IOException | RuntimeException ignored) {
            }
            boolean done = ok;
            handler.post(() -> toast(done ? image ? "Saved to Pictures" : "Saved to Downloads" : "Could not save"));
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private boolean isDefault() {
        if (getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(this))) return true;
        toast("Set Messages as the default app first");
        return false;
    }

    private void send() {
        String text = box.getText().toString().trim();
        if (text.isEmpty() && picture == null) return;
        if (numbers.isEmpty() || !isDefault()) return;
        Uri pic = picture;
        List<String> to = new ArrayList<>(numbers);
        box.setText("");
        attach(null);
        Prefs.setDraft(this, thread, "");
        Prefs.setArchived(this, thread, false);
        list.setTranscriptMode(ListView.TRANSCRIPT_MODE_ALWAYS_SCROLL);
        App.io.execute(() -> {
            try {
                Send.send(this, to, text, pic);
            } catch (IOException | RuntimeException e) {
                handler.post(() -> {
                    box.setText(text);
                    attach(pic);
                    toast("Not sent: " + e.getMessage());
                });
            }
            handler.post(() -> {
                reload();
                list.setTranscriptMode(ListView.TRANSCRIPT_MODE_NORMAL);
            });
        });
    }

    private void attach(Uri uri) {
        picture = uri;
        attached.setText("// Picture attached (tap or MENU to remove)");
        attached.setVisibility(uri == null ? View.GONE : View.VISIBLE);
    }

    private void choosePicture() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(i, 1);
        } catch (android.content.ActivityNotFoundException e) {
            toast("No app to choose pictures with");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == 1 && result == RESULT_OK && data != null) attach(data.getData());
    }

    /** Only an RCS app can tell the business to stop, so this leads there. */
    private void unsubscribe() {
        Ui.confirm(this, "Unsubscribe in Google Messages? Open this chat there with RCS on.", "Open", () -> {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.google.android.apps.messaging");
            if (i == null) toast("Google Messages is not installed");
            else startActivity(i);
        });
    }

    private void call() {
        if (numbers.size() != 1) return;
        boolean direct = Data.has(this, Manifest.permission.CALL_PHONE);
        startActivity(new Intent(direct ? Intent.ACTION_CALL : Intent.ACTION_DIAL,
                Uri.fromParts("tel", numbers.get(0), null)));
    }

    private void options() {
        Map<String, Runnable> m = new LinkedHashMap<>();
        if (picture != null) m.put("Remove picture", () -> attach(null));
        m.put("Attach picture", this::choosePicture);
        if (numbers.size() == 1) {
            m.put("Call", this::call);
            m.put("Add to contacts", () -> startActivity(new Intent(Intent.ACTION_INSERT_OR_EDIT)
                    .setType("vnd.android.cursor.item/contact").putExtra("phone", numbers.get(0))));
        }
        m.put("Delete conversation", () -> Ui.confirm(this, "Delete conversation?", "Delete", () -> {
            if (!isDefault()) return;
            box.setText("");
            App.io.execute(() -> {
                Data.deleteThread(this, thread);
                handler.post(this::finish);
            });
        }));
        Ui.menu(this, title, m);
    }

    private void messageMenu(Data.Message m) {
        Map<String, Runnable> menu = new LinkedHashMap<>();
        if (m.pending && m.location != null) menu.put("Download", () -> {
            if (!isDefault()) return;
            toast("Downloading");
            Receivers.download(this, m.uri(), m.location,
                    android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId());
        });
        if (m.failed) menu.put("Send again", () -> {
            if (!isDefault()) return;
            List<String> to = new ArrayList<>(numbers);
            App.io.execute(() -> {
                try {
                    Send.retry(this, m, to);
                } catch (IOException | RuntimeException e) {
                    handler.post(() -> toast("Not sent: " + e.getMessage()));
                }
            });
        });
        for (Data.Part p : m.parts) {
            boolean image = p.type.startsWith("image/");
            if (image) menu.put("Open picture", () -> view(p));
            menu.put(image ? "Save picture" : "Save " + (p.name != null ? p.name : "file"), () -> save(p));
        }
        if (!m.body.isEmpty()) {
            menu.put("Copy text", () -> {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("message", m.body));
                toast("Copied");
            });
            android.text.SpannableString s = new android.text.SpannableString(m.body);
            Linkify.addLinks(s, Linkify.WEB_URLS | Linkify.PHONE_NUMBERS);
            for (android.text.style.URLSpan u : s.getSpans(0, s.length(), android.text.style.URLSpan.class)) {
                String url = u.getURL();
                menu.put("Open " + url.replaceFirst("^(tel:|https?://)", ""), () -> {
                    try {
                        startActivity(new Intent(url.startsWith("tel:") ? Intent.ACTION_DIAL : Intent.ACTION_VIEW,
                                Uri.parse(url)));
                    } catch (android.content.ActivityNotFoundException e) {
                        toast("No app to open it");
                    }
                });
            }
        }
        if (!m.pending && (!m.body.isEmpty() || !m.parts.isEmpty())) menu.put("Forward", () -> {
            Intent i = new Intent(this, MainActivity.class).setAction("app.qinmessages.FORWARD")
                    .putExtra("sms_body", m.body)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            for (Data.Part p : m.parts) {
                if (p.type.startsWith("image/")) {
                    i.putExtra(Intent.EXTRA_STREAM, p.uri());
                    break;
                }
            }
            saveDraft();
            startActivity(i);
            finish();
        });
        menu.put("Details", () -> {
            Map<String, Runnable> d = new LinkedHashMap<>();
            d.put((m.mms ? "Picture or group message" : "Text message"), () -> {});
            d.put((m.mine ? "To " : "From ") + (m.mine ? title : m.from == null ? "Unknown" : Data.pretty(m.from)), () -> {});
            d.put(new SimpleDateFormat("MMM d yyyy, HH:mm", Locale.US).format(new Date(m.date)), () -> {});
            // What the message is made of, for telling why something does not show.
            for (Data.Part p : m.parts) d.put(p.type, () -> {});
            Ui.menu(this, "Details", d);
        });
        menu.put("Delete", () -> Ui.confirm(this, "Delete message?", "Delete", () -> {
            if (!isDefault()) return;
            App.io.execute(() -> {
                Data.delete(this, m);
                handler.post(this::reload);
            });
        }));
        Ui.menu(this, "Message", menu);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER;
        if (ok && box.hasFocus()) {
            if (e.getAction() == KeyEvent.ACTION_UP) send();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (e.getAction() == KeyEvent.ACTION_UP) options();
            return true;
        }
        // Holding # opens the menu, except while typing, where # belongs to the keyboard.
        if (code == KeyEvent.KEYCODE_POUND && !box.hasFocus()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 1) options();
            return true;
        }
        if (code == KeyEvent.KEYCODE_CALL) {
            if (e.getAction() == KeyEvent.ACTION_UP) call();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
}
