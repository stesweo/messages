package app.qinmessages;

import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;

import app.qinmessages.pdu.CharacterSets;
import app.qinmessages.pdu.EncodedStringValue;
import app.qinmessages.pdu.PduBody;
import app.qinmessages.pdu.PduComposer;
import app.qinmessages.pdu.PduPart;
import app.qinmessages.pdu.SendReq;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Sending: plain texts as SMS; pictures and group messages as MMS. Call off the main thread. */
final class Send {
    private Send() {}

    /** Carriers commonly refuse picture messages above about 300 KB. */
    private static final int PICTURE_LIMIT = 280 * 1024;

    static void send(Context c, List<String> to, String text, Uri picture) throws IOException {
        if (picture != null || (to.size() > 1 && Prefs.on(c, Prefs.GROUP))) {
            mms(c, to, text, picture);
        } else {
            for (String number : to) sms(c, number, text);
        }
    }

    private static int sub() {
        return SubscriptionManager.getDefaultSmsSubscriptionId();
    }

    private static SmsManager manager() {
        int sub = sub();
        return SubscriptionManager.isValidSubscriptionId(sub)
                ? SmsManager.getSmsManagerForSubscriptionId(sub) : SmsManager.getDefault();
    }

    private static PendingIntent broadcast(Context c, String action, Uri uri, boolean last) {
        Intent i = new Intent(c, Receivers.Status.class).setAction(action).setData(uri).putExtra("last", last);
        return PendingIntent.getBroadcast(c, last ? 1 : 0, i, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void sms(Context c, String number, String text) {
        ContentValues v = new ContentValues();
        v.put(Telephony.Sms.ADDRESS, number);
        v.put(Telephony.Sms.BODY, text);
        v.put(Telephony.Sms.DATE, System.currentTimeMillis());
        v.put(Telephony.Sms.READ, 1);
        v.put(Telephony.Sms.SEEN, 1);
        v.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX);
        v.put(Telephony.Sms.THREAD_ID, Data.threadFor(c, java.util.Collections.singletonList(number)));
        v.put(Telephony.Sms.SUBSCRIPTION_ID, sub());
        Uri uri = c.getContentResolver().insert(Telephony.Sms.CONTENT_URI, v);
        if (uri != null) transmit(c, uri, number, text);
    }

    private static void transmit(Context c, Uri uri, String number, String text) {
        ArrayList<String> parts = manager().divideMessage(text);
        ArrayList<PendingIntent> sent = new ArrayList<>(), delivered = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            boolean last = i == parts.size() - 1;
            sent.add(broadcast(c, Receivers.SENT, uri, last));
            if (Prefs.on(c, Prefs.REPORTS)) delivered.add(broadcast(c, Receivers.DELIVERED, uri, last));
        }
        try {
            manager().sendMultipartTextMessage(number, null, parts, sent, delivered.isEmpty() ? null : delivered);
        } catch (RuntimeException e) {
            setSms(c, uri, Telephony.Sms.MESSAGE_TYPE_FAILED);
        }
    }

    static void setSms(Context c, Uri uri, int type) {
        ContentValues v = new ContentValues();
        v.put(Telephony.Sms.TYPE, type);
        c.getContentResolver().update(uri, v, null, null);
    }

    /** Sends a failed message again. */
    static void retry(Context c, Data.Message m, List<String> to) throws IOException {
        if (!m.mms) {
            setSms(c, m.uri(), Telephony.Sms.MESSAGE_TYPE_OUTBOX);
            transmit(c, m.uri(), m.from, m.body);
            return;
        }
        Uri picture = m.parts.isEmpty() ? null : m.parts.get(0).uri();
        mms(c, to, m.body, picture);
        Data.delete(c, m);
    }

    private static void mms(Context c, List<String> to, String text, Uri picture) throws IOException {
        SendReq req = new SendReq();
        for (String n : to) req.addTo(new EncodedStringValue(n));
        req.setDate(System.currentTimeMillis() / 1000);
        PduBody body = new PduBody();
        if (picture != null) body.addPart(part("image/jpeg", "image.jpg", shrink(c, picture)));
        if (!text.isEmpty()) {
            PduPart p = part("text/plain", "text.txt", text.getBytes(StandardCharsets.UTF_8));
            p.setCharset(CharacterSets.UTF_8);
            body.addPart(p);
        }
        req.setBody(body);
        try {
            // No layout (SMIL) part is sent, so the parts are simply "mixed".
            req.setContentType("application/vnd.wap.multipart.mixed".getBytes());
        } catch (RuntimeException e) {
            throw new IOException(e);
        }
        byte[] pdu = new PduComposer(c, req).make();
        if (pdu == null) throw new IOException("Could not build the message");

        Uri stored = MmsStore.saveSent(c, req, to);
        Uri file = Files.write(c, pdu);
        Intent done = new Intent(c, Receivers.Status.class).setAction(Receivers.MMS_SENT)
                .setData(stored).putExtra("file", file.getLastPathSegment());
        PendingIntent pi = PendingIntent.getBroadcast(c, (int) ContentUris.parseId(stored), done,
                PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            manager().sendMultimediaMessage(c, file, null, null, pi);
        } catch (RuntimeException e) {
            MmsStore.setBox(c, stored, Telephony.Mms.MESSAGE_BOX_FAILED);
        }
    }

    private static PduPart part(String type, String name, byte[] data) {
        PduPart p = new PduPart();
        p.setContentType(type.getBytes());
        p.setContentLocation(name.getBytes());
        p.setContentId(name.getBytes());
        p.setName(name.getBytes());
        p.setData(data);
        return p;
    }

    /** The picture as a JPEG small enough for the carrier. */
    private static byte[] shrink(Context c, Uri uri) throws IOException {
        for (int side = 1280; side >= 320; side = side * 3 / 4) {
            final int max = side;
            Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), uri),
                    (d, info, src) -> {
                        d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                        float scale = Math.min(1f, max / (float) Math.max(w, h));
                        d.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
                    });
            // JPEG has no transparency: put see-through pictures on white.
            Bitmap flat = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(flat);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(b, 0, 0, null);
            for (int q = 85; q >= 45; q -= 20) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                flat.compress(Bitmap.CompressFormat.JPEG, q, out);
                if (out.size() <= PICTURE_LIMIT) return out.toByteArray();
            }
        }
        throw new IOException("Picture too large");
    }
}
