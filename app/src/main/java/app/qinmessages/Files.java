package app.qinmessages;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;

/** Temporary files the phone's MMS service reads from and writes to. */
public class Files extends ContentProvider {
    private static final String AUTHORITY = "app.qinmessages.files";

    static File file(Context c, String name) {
        File dir = new File(c.getCacheDir(), "mms");
        dir.mkdirs();
        return new File(dir, new File(name).getName());
    }

    static Uri uri(String name) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build();
    }

    static String newName() {
        return UUID.randomUUID() + ".pdu";
    }

    static Uri write(Context c, byte[] data) throws IOException {
        String name = newName();
        try (FileOutputStream out = new FileOutputStream(file(c, name))) {
            out.write(data);
        }
        return uri(name);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(getContext(), uri.getLastPathSegment()),
                ParcelFileDescriptor.parseMode(mode));
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "application/vnd.wap.mms-message"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
