package app.qinmessages;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;

final class Notif {
    private Notif() {}

    static final String CHANNEL = "messages";
    private static final int FAILED_ID = -1;

    /** The conversation on screen, which needs no notification. */
    static volatile long showing = -1;

    static void channel(Context c) {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH);
        c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private static PendingIntent open(Context c, long thread) {
        Intent i = new Intent(c, ThreadActivity.class).putExtra("thread", thread)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, (int) thread, i, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent action(Context c, String action, long thread) {
        Intent i = new Intent(c, Receivers.Action.class).setAction(action).putExtra("thread", thread);
        return PendingIntent.getBroadcast(c, (int) thread, i, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void incoming(Context c, long thread, String from, String body) {
        if (thread == showing) return;
        Notification.Action reply = new Notification.Action.Builder(null, "Reply",
                action(c, Receivers.REPLY, thread))
                .addRemoteInput(new RemoteInput.Builder("reply").setLabel("Reply").build()).build();
        Notification.Action read = new Notification.Action.Builder(null, "Mark read",
                action(c, Receivers.READ, thread)).build();
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(Theme.text)
                .setContentTitle(Data.nameFor(c, from))
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(open(c, thread))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .addAction(reply)
                .addAction(read)
                .build();
        c.getSystemService(NotificationManager.class).notify((int) thread, n);
    }

    static void failed(Context c) {
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(Theme.text)
                .setContentTitle("Message not sent")
                .setContentText("Open the conversation and press OK on it to retry")
                .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build();
        c.getSystemService(NotificationManager.class).notify(FAILED_ID, n);
    }

    static void cancel(Context c, long thread) {
        c.getSystemService(NotificationManager.class).cancel((int) thread);
    }
}
