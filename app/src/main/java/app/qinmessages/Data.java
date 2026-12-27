package app.qinmessages;

import android.Manifest;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.BlockedNumberContract;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telephony.PhoneNumberUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Reads and changes the phone's own message store. Call off the main thread. */
final class Data {
    private Data() {}

    static final Uri CONVERSATIONS = Uri.parse("content://mms-sms/conversations?simple=true");
    static final Uri CHANGES = Uri.parse("content://mms-sms/");

    static final class Conversation {
        long id, date;
        List<String> numbers = new ArrayList<>();
        String title, snippet;
        int unread;
    }

    static final class Part {
        long id;
        String type, name;

        Uri uri() {
            return Uri.parse("content://mms/part/" + id);
        }
    }

    static final class Message {
        long id, date;
        boolean mms, mine, sending, failed, delivered, pending;
        String from, body = "", location;
        List<Part> parts = new ArrayList<>();

        Uri uri() {
            return ContentUris.withAppendedId(mms ? Telephony.Mms.CONTENT_URI : Telephony.Sms.CONTENT_URI, id);
        }
    }

    static final class Contact {
        String name, number, label;
    }

    private static final ConcurrentHashMap<String, String> names = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, String> addresses = new ConcurrentHashMap<>();

    static boolean has(Context c, String perm) {
        return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    static void forgetNames() {
        names.clear();
    }

    /** The saved name for [number], else the number itself in "xxxxx xxxxx" form. */
    static String nameFor(Context c, String number) {
        if (number == null || number.isEmpty()) return "Unknown";
        String hit = names.get(number);
        if (hit != null) return hit;
        String out = contactName(c, number);
        if (out == null) out = Rcs.businessName(number);
        if (out == null) out = Rcs.headerName(number);
        if (out == null) out = pretty(number);
        names.put(number, out);
        return out;
    }

    private static String contactName(Context c, String number) {
        String out = null;
        if (has(c, Manifest.permission.READ_CONTACTS)) {
            Uri u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
            try (Cursor q = c.getContentResolver().query(u,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
                if (q != null && q.moveToFirst()) out = q.getString(0);
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    /** The name the Dialer got from the network (CNAP) on a call from [number], or null. */
    private static String networkName(Context c, String number) {
        Uri u = Uri.withAppendedPath(Uri.parse("content://app.qindialer.names"), Uri.encode(number));
        try (Cursor q = c.getContentResolver().query(u, null, null, null, null)) {
            return q != null && q.moveToFirst() ? q.getString(0) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "+91 98765 43210"; anything that is not a ten-digit number is left alone. */
    static String pretty(String n) {
        String id = Rcs.decodedId(n);
        if (id != null) return id;
        String d = n.replaceAll("[ ()-]", "");
        if (!d.matches("\\+?[0-9]{10,15}")) return n;
        int cut = d.length() - 10;
        String local = d.substring(cut, cut + 5) + " " + d.substring(cut + 5);
        return cut == 0 ? local : d.substring(0, cut) + " " + local;
    }

    static String title(Context c, List<String> numbers) {
        StringBuilder b = new StringBuilder();
        for (String n : numbers) {
            if (b.length() > 0) b.append(", ");
            b.append(nameFor(c, n));
        }
        return b.length() == 0 ? "Unknown" : b.toString();
    }

    private static String address(Context c, long id) {
        String hit = addresses.get(id);
        if (hit != null) return hit;
        try (Cursor q = c.getContentResolver().query(
                Uri.parse("content://mms-sms/canonical-address/" + id), null, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) {
                addresses.put(id, q.getString(0));
                return q.getString(0);
            }
        }
        return "";
    }

    static List<String> numbersOf(Context c, long thread) {
        try (Cursor q = c.getContentResolver().query(CONVERSATIONS, new String[]{"recipient_ids"},
                "_id=" + thread, null, null)) {
            if (q != null && q.moveToFirst()) return numbers(c, q.getString(0));
        } catch (RuntimeException ignored) {
        }
        return new ArrayList<>();
    }

    private static List<String> numbers(Context c, String ids) {
        List<String> out = new ArrayList<>();
        if (ids == null) return out;
        for (String s : ids.trim().split(" ")) {
            if (s.isEmpty()) continue;
            String a = address(c, Long.parseLong(s));
            if (!a.isEmpty()) out.add(a);
        }
        return out;
    }

    static long threadFor(Context c, List<String> numbers) {
        return Telephony.Threads.getOrCreateThreadId(c, new HashSet<>(numbers));
    }

    private static HashMap<Long, Integer> unread(Context c) {
        HashMap<Long, Integer> out = new HashMap<>();
        for (Uri u : new Uri[]{Telephony.Sms.Inbox.CONTENT_URI, Telephony.Mms.Inbox.CONTENT_URI}) {
            try (Cursor q = c.getContentResolver().query(u, new String[]{"thread_id"}, "read=0", null, null)) {
                while (q != null && q.moveToNext()) out.merge(q.getLong(0), 1, Integer::sum);
            }
        }
        return out;
    }

    static List<Conversation> conversations(Context c) {
        List<Conversation> out = new ArrayList<>();
        if (!has(c, Manifest.permission.READ_SMS)) return out;
        HashMap<Long, Integer> unread = unread(c);
        try (Cursor q = c.getContentResolver().query(CONVERSATIONS,
                new String[]{"_id", "date", "message_count", "recipient_ids", "snippet"},
                null, null, "date DESC")) {
            while (q != null && q.moveToNext()) {
                if (q.getInt(2) == 0) continue;
                Conversation v = new Conversation();
                v.id = q.getLong(0);
                v.date = q.getLong(1);
                v.numbers = numbers(c, q.getString(3));
                v.title = title(c, v.numbers);
                v.snippet = q.getString(4) == null || q.getString(4).isEmpty() ? "Picture message" : q.getString(4);
                Integer n = unread.get(v.id);
                v.unread = n == null ? 0 : n;
                out.add(v);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    /** Conversations with a text message containing [text]. */
    static Set<Long> search(Context c, String text) {
        Set<Long> out = new HashSet<>();
        if (!has(c, Manifest.permission.READ_SMS)) return out;
        try (Cursor q = c.getContentResolver().query(Telephony.Sms.CONTENT_URI, new String[]{"thread_id"},
                "body LIKE ?", new String[]{"%" + text + "%"}, null)) {
            while (q != null && q.moveToNext()) out.add(q.getLong(0));
        }
        return out;
    }

    /** Oldest first. */
    static List<Message> messages(Context c, long thread) {
        List<Message> out = new ArrayList<>();
        if (!has(c, Manifest.permission.READ_SMS)) return out;
        try (Cursor q = c.getContentResolver().query(Telephony.Sms.CONTENT_URI,
                new String[]{"_id", "address", "body", "date", "type", "status"},
                "thread_id=" + thread, null, "date DESC")) {
            while (q != null && out.size() < 500 && q.moveToNext()) {
                Message m = new Message();
                m.id = q.getLong(0);
                m.from = q.getString(1);
                m.body = q.getString(2) == null ? "" : q.getString(2);
                m.date = q.getLong(3);
                int type = q.getInt(4);
                if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue;
                m.mine = type != Telephony.Sms.MESSAGE_TYPE_INBOX;
                m.sending = type == Telephony.Sms.MESSAGE_TYPE_OUTBOX || type == Telephony.Sms.MESSAGE_TYPE_QUEUED;
                m.failed = type == Telephony.Sms.MESSAGE_TYPE_FAILED;
                m.delivered = m.mine && q.getInt(5) == Telephony.Sms.STATUS_COMPLETE;
                out.add(m);
            }
        }
        // 128 is a sent picture message, 132 a downloaded one, 130 one still on the network.
        try (Cursor q = c.getContentResolver().query(Telephony.Mms.CONTENT_URI,
                new String[]{"_id", "date", "msg_box", "m_type", "ct_l"},
                "thread_id=" + thread + " AND m_type IN (128,130,132)", null, "date DESC")) {
            int count = 0;
            while (q != null && count++ < 200 && q.moveToNext()) {
                Message m = new Message();
                m.mms = true;
                m.id = q.getLong(0);
                m.date = q.getLong(1) * 1000;
                int box = q.getInt(2);
                m.mine = box != Telephony.Mms.MESSAGE_BOX_INBOX;
                m.sending = box == Telephony.Mms.MESSAGE_BOX_OUTBOX;
                m.failed = box == Telephony.Mms.MESSAGE_BOX_FAILED;
                m.pending = q.getInt(3) == 130;
                m.location = q.getString(4);
                if (!m.pending) readParts(c, m);
                if (!m.mine) m.from = sender(c, m.id);
                out.add(m);
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(a.date, b.date));
        return out;
    }

    private static void readParts(Context c, Message m) {
        StringBuilder text = new StringBuilder();
        try (Cursor q = c.getContentResolver().query(Uri.parse("content://mms/" + m.id + "/part"),
                new String[]{"_id", "ct", "text", "cl", "name"}, null, null, "seq ASC")) {
            while (q != null && q.moveToNext()) {
                String type = q.getString(1);
                if (type == null || type.equals("application/smil")) continue;
                if (type.equals("text/plain")) {
                    String s = q.getString(2);
                    if (s == null) s = readText(c, q.getLong(0));
                    if (text.length() > 0) text.append('\n');
                    text.append(s);
                    continue;
                }
                if (type.contains("json") || type.startsWith("application/vnd.gsma")
                        || type.equals("application/octet-stream")) {
                    String stored = q.getString(2);
                    String card = Rcs.cardText(stored != null ? stored : readText(c, q.getLong(0)));
                    if (card != null) {
                        if (text.length() > 0) text.append('\n');
                        text.append(card);
                        continue;
                    }
                }
                Part p = new Part();
                p.id = q.getLong(0);
                p.type = type;
                p.name = q.getString(3) != null ? q.getString(3) : q.getString(4);
                m.parts.add(p);
            }
        }
        m.body = text.toString();
    }

    private static String readText(Context c, long part) {
        try (InputStream in = c.getContentResolver().openInputStream(Uri.parse("content://mms/part/" + part))) {
            return new String(readAll(in), "UTF-8");
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String sender(Context c, long mmsId) {
        try (Cursor q = c.getContentResolver().query(Uri.parse("content://mms/" + mmsId + "/addr"),
                new String[]{"address"}, "type=137", null, null)) {
            return q != null && q.moveToFirst() ? q.getString(0) : null;
        }
    }

    static void markRead(Context c, long thread) {
        ContentValues v = new ContentValues();
        v.put("read", 1);
        v.put("seen", 1);
        for (Uri u : new Uri[]{Telephony.Sms.CONTENT_URI, Telephony.Mms.CONTENT_URI}) {
            String unread = "thread_id=" + thread + " AND read=0";
            try (Cursor q = c.getContentResolver().query(u, new String[]{"_id"}, unread, null, null)) {
                // Writing when nothing is unread could set off the change watchers for no reason.
                if (q != null && q.getCount() > 0) c.getContentResolver().update(u, v, unread, null);
            } catch (RuntimeException ignored) {
                // Only the default messaging app may change the store.
            }
        }
    }

    static void deleteThread(Context c, long thread) {
        c.getContentResolver().delete(
                ContentUris.withAppendedId(Uri.parse("content://mms-sms/conversations/"), thread), null, null);
        Prefs.setArchived(c, thread, false);
        Prefs.setDraft(c, thread, "");
    }

    static void delete(Context c, Message m) {
        c.getContentResolver().delete(m.uri(), null, null);
    }

    static boolean block(Context c, String number) {
        try {
            ContentValues v = new ContentValues();
            v.put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number);
            c.getContentResolver().insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, v);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static final class Blocked {
        String number, name;      // name is null if none is known
    }

    /** The phone's block list, or null if this app is not allowed to see it. */
    static List<Blocked> blocked(Context c) {
        List<Blocked> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                new String[]{BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER}, null, null, null)) {
            while (q != null && q.moveToNext()) {
                Blocked b = new Blocked();
                b.number = q.getString(0);
                b.name = contactName(c, b.number);
                if (b.name == null) b.name = networkName(c, b.number);
                if (b.name == null) b.name = Rcs.businessName(b.number);
                if (b.name == null) b.name = Rcs.headerName(b.number);
                out.add(b);
            }
        } catch (RuntimeException e) {
            return null;
        }
        return out;
    }

    static boolean unblock(Context c, String number) {
        try {
            BlockedNumberContract.unblock(c, number);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Contacts whose name or number contains [text]; all of them for "". */
    static List<Contact> contacts(Context c, String text) {
        List<Contact> out = new ArrayList<>();
        if (!has(c, Manifest.permission.READ_CONTACTS)) return out;
        String want = text.trim().toLowerCase(java.util.Locale.getDefault());
        String digits = PhoneNumberUtils.normalizeNumber(want);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        try (Cursor q = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.LABEL},
                null, null, "starred DESC, sort_key COLLATE LOCALIZED ASC")) {
            while (q != null && q.moveToNext()) {
                Contact k = new Contact();
                k.name = q.getString(0);
                k.number = q.getString(1);
                if (k.number == null) continue;
                if (k.name == null) k.name = k.number;
                String plain = PhoneNumberUtils.normalizeNumber(k.number);
                if (!want.isEmpty() && !k.name.toLowerCase(java.util.Locale.getDefault()).contains(want)
                        && (digits.isEmpty() || !plain.contains(digits))) continue;
                if (!seen.add(k.name + "|" + plain)) continue;
                k.label = ContactsContract.CommonDataKinds.Phone
                        .getTypeLabel(c.getResources(), q.getInt(2), q.getString(3)).toString();
                out.add(k);
                if (out.size() >= 500) break;
            }
        }
        return out;
    }
}
