package com.yg.shelfmax;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * 把模块设置暴露给被 hook 的进程（速览）。
 * 只读、只返回三个无害的配置值，不涉及任何隐私数据。
 */
public class SettingsProvider extends ContentProvider {

    public static final String AUTHORITY = "com.yg.shelfmax.settings";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY + "/config");
    public static final String[] COLUMNS = {"alpha", "gif", "motion", "shelf", "allwidget"};

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        Settings s = Settings.load(getContext());
        MatrixCursor c = new MatrixCursor(COLUMNS);
        c.addRow(new Object[]{s.alpha, s.gif ? 1 : 0, s.motion ? 1 : 0,
                s.shelfPage ? 1 : 0, s.allWidgets ? 1 : 0});
        return c;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/vnd.shelfext.config";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
