package com.oriontv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;
import java.util.List;

public final class HomeCoverProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        List<String> path = uri.getPathSegments();
        if (!"r".equals(mode) || path.size() != 2 || !"cover".equals(path.get(0))) {
            throw new FileNotFoundException();
        }
        String action = path.get(1);
        boolean publicCover = HomeCatalog.titleFor(getContext(), action) != null;
        boolean privateCover = HomeResume.resolve(getContext(), action) != null;
        if (!publicCover && !privateCover) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(HomeCatalog.coverFile(getContext(), path.get(1)), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return "image/jpeg"; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
