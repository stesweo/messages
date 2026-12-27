package app.qinmessages;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionManager;
import android.util.Log;
import android.widget.Toast;

import app.qinmessages.pdu.AcknowledgeInd;
import app.qinmessages.pdu.GenericPdu;
import app.qinmessages.pdu.NotificationInd;
import app.qinmessages.pdu.PduComposer;
import app.qinmessages.pdu.PduHeaders;
import app.qinmessages.pdu.PduParser;
import app.qinmessages.pdu.RetrieveConf;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;

/** Everything that arrives while no screen need be open. */
public final class Receivers {
    private Receivers() {}

    static final String SENT = "app.qinmessages.SENT", DELIVERED = "app.qinmessages.DELIVERED",
            MMS_SENT = "app.qinmessages.MMS_SENT", DOWNLOADED = "app.qinmessages.DOWNLOADED",
            REPLY = "app.qinmessages.REPLY", READ = "app.qinmessages.READ";

    /** Runs [work] off the main thread, keeping the process alive until it ends. */
    private static void later(BroadcastReceiver r, Runnable work) {
        BroadcastReceiver.PendingResult result = r.goAsync();
        App.io.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                Log.e("Messages", "receiver", e);
            } finally {
                result.finish();
            }
        });
    }

    public static final class Sms extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(i.getAction())) return;
            SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(i);
            if (parts == null || parts.length == 0) return;
            int sub = i.getIntExtra("subscription", SubscriptionManager.getDefaultSmsSubscriptionId());
            later(this, () -> {
                StringBuilder body = new StringBuilder();
                for (SmsMessage m : parts) body.append(m.getDisplayMessageBody());
                String from = parts[0].getDisplayOriginatingAddress();
                if (from == null) from = "Unknown";
                long thread = Data.threadFor(c, Collections.singletonList(from));
                ContentValues v = new ContentValues();
                v.put(Telephony.Sms.ADDRESS, from);
                v.put(Telephony.Sms.BODY, body.toString());
                v.put(Telephony.Sms.DATE, System.currentTimeMillis());
                v.put(Telephony.Sms.DATE_SENT, parts[0].getTimestampMillis());
                v.put(Telephony.Sms.READ, 0);
                v.put(Telephony.Sms.SEEN, 0);
                v.put(Telephony.Sms.SUBSCRIPTION_ID, sub);
                v.put(Telephony.Sms.THREAD_ID, thread);
                c.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI, v);
                Prefs.setArchived(c, thread, false);
                Notif.incoming(c, thread, from, body.toString());
            });
        }
    }

    /** The network announcing a picture message. */
    public static final class Mms extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(i.getAction())) return;
            byte[] data = i.getByteArrayExtra("data");
            if (data == null) return;
            int sub = i.getIntExtra("subscription", SubscriptionManager.getDefaultSmsSubscriptionId());
            later(this, () -> {
                GenericPdu pdu = new PduParser(data, true).parse();
                if (!(pdu instanceof NotificationInd)) return;
                NotificationInd n = (NotificationInd) pdu;
                Uri stored = MmsStore.saveNotice(c, n, sub);
                if (stored == null) return;
                if (Prefs.on(c, Prefs.AUTO_MMS)) {
                    download(c, stored, new String(n.getContentLocation()), sub);
                } else {
                    String from = MmsStore.from(n.getFrom());
                    Notif.incoming(c, Data.threadFor(c, Collections.singletonList(from)), from,
                            "Picture message to download");
                }
            });
        }
    }

    static void download(Context c, Uri notice, String location, int sub) {
        String name = Files.newName();
        Intent done = new Intent(c, Status.class).setAction(DOWNLOADED).setData(notice)
                .putExtra("file", name).putExtra("location", location).putExtra("sub", sub);
        PendingIntent pi = PendingIntent.getBroadcast(c, name.hashCode(), done, PendingIntent.FLAG_UPDATE_CURRENT);
        SmsManager m = SubscriptionManager.isValidSubscriptionId(sub)
                ? SmsManager.getSmsManagerForSubscriptionId(sub) : SmsManager.getDefault();
        try {
            m.downloadMultimediaMessage(c, location, Files.uri(name), null, pi);
        } catch (RuntimeException e) {
            Log.e("Messages", "download", e);
        }
    }

    /** Results of sending, delivery and downloading. */
    public static final class Status extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            int code = getResultCode();
            Uri uri = i.getData();
            String action = i.getAction();
            if (uri == null || action == null) return;
            if (action.equals(SENT)) {
                if (code != Activity.RESULT_OK) {
                    Send.setSms(c, uri, Telephony.Sms.MESSAGE_TYPE_FAILED);
                    Notif.failed(c);
                } else if (i.getBooleanExtra("last", true)) {
                    // A failure of an earlier part must stay a failure.
                    ContentValues v = new ContentValues();
                    v.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT);
                    c.getContentResolver().update(uri, v, Telephony.Sms.TYPE + "!=" + Telephony.Sms.MESSAGE_TYPE_FAILED, null);
                }
            } else if (action.equals(DELIVERED)) {
                if (code == Activity.RESULT_OK && i.getBooleanExtra("last", true)) {
                    ContentValues v = new ContentValues();
                    v.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE);
                    c.getContentResolver().update(uri, v, null, null);
                }
            } else if (action.equals(MMS_SENT)) {
                String file = i.getStringExtra("file");
                if (file != null) Files.file(c, file).delete();
                boolean ok = code == Activity.RESULT_OK;
                MmsStore.setBox(c, uri, ok ? Telephony.Mms.MESSAGE_BOX_SENT : Telephony.Mms.MESSAGE_BOX_FAILED);
                if (!ok) Notif.failed(c);
            } else if (action.equals(DOWNLOADED)) {
                if (code != Activity.RESULT_OK) {
                    Toast.makeText(c, "Picture message not downloaded. Check mobile data.", Toast.LENGTH_LONG).show();
                    return;
                }
                later(this, () -> downloaded(c, i));
            }
        }

        private static void downloaded(Context c, Intent i) {
            File file = Files.file(c, i.getStringExtra("file"));
            int sub = i.getIntExtra("sub", -1);
            try (FileInputStream in = new FileInputStream(file)) {
                GenericPdu pdu = new PduParser(Data.readAll(in), true).parse();
                if (!(pdu instanceof RetrieveConf)) return;
                RetrieveConf r = (RetrieveConf) pdu;
                long thread = MmsStore.saveReceived(c, r, i.getStringExtra("location"), sub);
                c.getContentResolver().delete(i.getData(), null, null);
                Prefs.setArchived(c, thread, false);
                String from = MmsStore.from(r.getFrom());
                List<Data.Message> all = Data.messages(c, thread);
                String body = all.isEmpty() ? "" : all.get(all.size() - 1).body;
                Notif.incoming(c, thread, from, body.isEmpty() ? "Picture message" : body);
                acknowledge(c, r, sub);
            } catch (IOException e) {
                Log.e("Messages", "save", e);
            } finally {
                file.delete();
            }
        }

        /** Tells the network the message arrived, so it is not offered again. */
        private static void acknowledge(Context c, RetrieveConf r, int sub) {
            if (r.getTransactionId() == null) return;
            try {
                byte[] pdu = new PduComposer(c,
                        new AcknowledgeInd(PduHeaders.CURRENT_MMS_VERSION, r.getTransactionId())).make();
                SmsManager m = SubscriptionManager.isValidSubscriptionId(sub)
                        ? SmsManager.getSmsManagerForSubscriptionId(sub) : SmsManager.getDefault();
                if (pdu != null) m.sendMultimediaMessage(c, Files.write(c, pdu), null, null, null);
            } catch (Exception e) {
                Log.w("Messages", "acknowledge", e);
            }
        }
    }

    /** The buttons on a notification. */
    public static final class Action extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            long thread = i.getLongExtra("thread", -1);
            if (thread < 0) return;
            Bundle typed = RemoteInput.getResultsFromIntent(i);
            CharSequence reply = typed == null ? null : typed.getCharSequence("reply");
            boolean isReply = REPLY.equals(i.getAction());
            later(this, () -> {
                if (isReply && reply != null && reply.toString().trim().length() > 0) {
                    try {
                        Send.send(c, Data.numbersOf(c, thread), reply.toString(), null);
                    } catch (IOException e) {
                        Notif.failed(c);
                    }
                }
                Data.markRead(c, thread);
                Notif.cancel(c, thread);
            });
        }
    }
}
