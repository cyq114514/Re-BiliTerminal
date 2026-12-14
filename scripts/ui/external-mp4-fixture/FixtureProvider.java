package org.rebiliterminal.fixture.externalmp4;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

public final class FixtureProvider extends ContentProvider {
    static final String AUTHORITY = "org.rebiliterminal.fixture.externalmp4.media";

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (!"r".equals(mode) || getContext() == null
                || !("granted.mp4".equals(name) || "denied.mp4".equals(name) || "revoked.mp4".equals(name)))
            throw new FileNotFoundException("unknown fixture file");
        Log.i("ExternalMp4Fixture", "provider open " + name + " uid=" + Binder.getCallingUid());
        File target = new File(getContext().getCacheDir(), "color.mp4");
        try {
            if (!target.isFile()) {
                try (InputStream in = getContext().getAssets().open("color.mp4");
                     FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                }
            }
            return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            throw new FileNotFoundException("fixture unavailable");
        }
    }

    @Override public String getType(Uri uri) { return "video/mp4"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String sort) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
