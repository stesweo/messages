package app.qinmessages;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import android.telephony.TelephonyManager;

/** "Reply with a message" while rejecting a call. */
public class RespondService extends Service {
    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        Uri data = i == null ? null : i.getData();
        String text = i == null ? null : i.getStringExtra(Intent.EXTRA_TEXT);
        if (data != null && text != null && TelephonyManager.ACTION_RESPOND_VIA_MESSAGE.equals(i.getAction())) {
            String number = data.getSchemeSpecificPart().split("\\?")[0];
            App.io.execute(() -> {
                for (String n : number.split("[,;]")) {
                    if (!n.trim().isEmpty()) Send.sms(this, n.trim(), text);
                }
                stopSelf(startId);
            });
        } else {
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
