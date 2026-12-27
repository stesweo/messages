package app.qinmessages;

import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.PhoneNumberUtils;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;

import app.qinmessages.pdu.CharacterSets;
import app.qinmessages.pdu.EncodedStringValue;
import app.qinmessages.pdu.MultimediaMessagePdu;
import app.qinmessages.pdu.NotificationInd;
import app.qinmessages.pdu.PduBody;
import app.qinmessages.pdu.PduPart;
import app.qinmessages.pdu.RetrieveConf;
import app.qinmessages.pdu.SendReq;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Writes picture messages into the phone's message store. */
final class MmsStore {
    private MmsStore() {}

    private static final int FROM = 137, TO = 151;

    static void setBox(Context c, Uri message, int box) {
        ContentValues v = new ContentValues();
        v.put(Telephony.Mms.MESSAGE_BOX, box);
        c.getContentResolver().update(message, v, null, null);
    }

    static Uri saveSent(Context c, SendReq req, List<String> to) throws IOException {
        ContentValues v = base(c, Data.threadFor(c, to), req.getDate(), SubscriptionManager.getDefaultSmsSubscriptionId());
        v.put("m_type", 128);
        v.put("msg_box", Telephony.Mms.MESSAGE_BOX_OUTBOX);
        v.put("read", 1);
        v.put("seen", 1);
        v.put("tr_id", new String(req.getTransactionId()));
        Uri uri = c.getContentResolver().insert(Telephony.Mms.CONTENT_URI, v);
        if (uri == null) throw new IOException("Could not save the message");
        saveParts(c, uri, req.getBody());
        for (String n : to) address(c, uri, n, TO);
        return uri;
    }

    /** A message announced by the network and not downloaded yet. */
    static Uri saveNotice(Context c, NotificationInd n, int sub) {
        String location = new String(n.getContentLocation());
        try (Cursor q = c.getContentResolver().query(Telephony.Mms.CONTENT_URI, new String[]{"_id"},
                "ct_l=?", new String[]{location}, null)) {
            // The network announces a message again if it thinks we missed it.
            if (q != null && q.moveToFirst()) return null;
        }
        String from = from(n.getFrom());
        ContentValues v = base(c, Data.threadFor(c, Collections.singletonList(from)),
                System.currentTimeMillis() / 1000, sub);
        v.put("m_type", 130);
        v.put("msg_box", Telephony.Mms.MESSAGE_BOX_INBOX);
        v.put("ct_l", location);
        v.put("tr_id", new String(n.getTransactionId()));
        v.put("read", 0);
        v.put("seen", 0);
        Uri uri = c.getContentResolver().insert(Telephony.Mms.CONTENT_URI, v);
        if (uri != null) address(c, uri, from, FROM);
        return uri;
    }

    /** Stores a downloaded message and returns its thread. */
    static long saveReceived(Context c, RetrieveConf r, String location, int sub) throws IOException {
        String from = from(r.getFrom());
        List<String> others = new ArrayList<>();
        add(others, r.getTo());
        add(others, r.getCc());
        List<String> thread = new ArrayList<>();
        thread.add(from);
        // A group message: everyone on it except this phone.
        if (Prefs.on(c, Prefs.GROUP) && others.size() > 1) {
            String own = ownNumber(c, sub);
            if (own != null) {
                for (String n : others) {
                    if (!PhoneNumberUtils.compare(n, own) && !PhoneNumberUtils.compare(n, from)) thread.add(n);
                }
            }
        }
        long id = Data.threadFor(c, thread);
        ContentValues v = base(c, id, r.getDate(), sub);
        v.put("m_type", 132);
        v.put("msg_box", Telephony.Mms.MESSAGE_BOX_INBOX);
        v.put("ct_l", location);
        if (r.getMessageId() != null) v.put("m_id", new String(r.getMessageId()));
        v.put("read", 0);
        v.put("seen", 0);
        Uri uri = c.getContentResolver().insert(Telephony.Mms.CONTENT_URI, v);
        if (uri == null) throw new IOException("Could not save the message");
        saveParts(c, uri, r.getBody());
        address(c, uri, from, FROM);
        for (String n : others) address(c, uri, n, TO);
        return id;
    }

    static String from(EncodedStringValue v) {
        return v == null || v.getString().isEmpty() ? "Unknown" : v.getString();
    }

    private static void add(List<String> out, EncodedStringValue[] values) {
        if (values != null) for (EncodedStringValue e : values) out.add(e.getString());
    }

    private static String ownNumber(Context c, int sub) {
        try {
            SubscriptionInfo i = c.getSystemService(SubscriptionManager.class).getActiveSubscriptionInfo(sub);
            return i == null || i.getNumber() == null || i.getNumber().isEmpty() ? null : i.getNumber();
        } catch (SecurityException e) {
            return null;
        }
    }

    private static ContentValues base(Context c, long thread, long seconds, int sub) {
        ContentValues v = new ContentValues();
        v.put("thread_id", thread);
        v.put("date", seconds > 0 ? seconds : System.currentTimeMillis() / 1000);
        v.put("ct_t", "application/vnd.wap.multipart.related");
        v.put("v", 18);
        v.put("sub_id", sub);
        return v;
    }

    private static void saveParts(Context c, Uri message, PduBody body) throws IOException {
        if (body == null) return;
        Uri parts = Uri.parse("content://mms/" + ContentUris.parseId(message) + "/part");
        for (int i = 0; i < body.getPartsNum(); i++) {
            PduPart p = body.getPart(i);
            String type = p.getContentType() == null ? "application/octet-stream" : new String(p.getContentType());
            String name = p.getContentLocation() != null ? new String(p.getContentLocation())
                    : p.getName() != null ? new String(p.getName()) : "part" + i;
            ContentValues v = new ContentValues();
            v.put("seq", i);
            v.put("ct", type);
            v.put("cl", name);
            v.put("cid", p.getContentId() == null ? "<" + name + ">" : new String(p.getContentId()));
            byte[] data = p.getData();
            boolean text = type.equals("text/plain") || type.equals("application/smil");
            if (text && data != null) {
                int charset = p.getCharset() == 0 ? CharacterSets.UTF_8 : p.getCharset();
                v.put("chset", CharacterSets.UTF_8);
                v.put("text", new EncodedStringValue(charset, data).getString());
            }
            Uri uri = c.getContentResolver().insert(parts, v);
            if (uri == null || text || data == null) continue;
            try (OutputStream out = c.getContentResolver().openOutputStream(uri)) {
                out.write(data);
            }
        }
    }

    private static void address(Context c, Uri message, String number, int type) {
        ContentValues v = new ContentValues();
        v.put("address", number);
        v.put("type", type);
        v.put("charset", CharacterSets.UTF_8);
        c.getContentResolver().insert(Uri.parse("content://mms/" + ContentUris.parseId(message) + "/addr"), v);
    }
}
