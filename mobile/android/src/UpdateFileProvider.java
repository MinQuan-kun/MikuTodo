package com.minquankun.todoapp;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Grants the Android installer temporary read access to a single private APK. */
public final class UpdateFileProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://com.minquankun.todoapp.updates/update.apk");
    static final String MIME = "application/vnd.android.package-archive";

    static File apk(android.content.Context context) {
        return new File(context.getFilesDir(), "updates/update.apk");
    }

    private void requireApk(Uri uri) {
        if (!URI.equals(uri)) throw new IllegalArgumentException("Unknown update file");
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        requireApk(uri);
        return MIME;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        requireApk(uri);
        if (!"r".equals(mode)) throw new SecurityException("Read only");
        return ParcelFileDescriptor.open(apk(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        requireApk(uri);
        String[] columns = projection == null
            ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns);
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = "MikuTodo-update.apk";
            if (OpenableColumns.SIZE.equals(columns[i])) row[i] = apk(getContext()).length();
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
}
