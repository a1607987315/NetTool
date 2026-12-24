package com.nolan.nettool;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;

/** Serves exported script files (cacheDir/scripts) and downloaded update APKs
 *  (cacheDir/update) for share/install intents (no AndroidX FileProvider). */
public class ScriptProvider extends ContentProvider {
    public static final String AUTHORITY = "com.nolan.nettool.files";

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains(".."))
            throw new FileNotFoundException("bad name");
        String sub = name.toLowerCase().endsWith(".apk") ? "update" : "scripts";
        File dir = new File(getContext().getCacheDir(), sub);
        File f = new File(dir, name);
        try {
            if (!f.getCanonicalPath().startsWith(dir.getCanonicalPath()))
                throw new FileNotFoundException("bad path");
        } catch (java.io.IOException e) { throw new FileNotFoundException(e.getMessage()); }
        if (!f.exists()) throw new FileNotFoundException(name);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        String n = uri.getLastPathSegment();
        return n != null && n.toLowerCase().endsWith(".apk")
            ? "application/vnd.android.package-archive" : "text/plain";
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
