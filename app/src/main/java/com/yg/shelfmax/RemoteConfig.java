package com.yg.shelfmax;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;

/**
 * 在「速览」进程里读取模块设置。
 * 模块 app 用 SettingsProvider 暴露 {@code alpha / gif / motion}，这里带 5 秒缓存地取。
 */
final class RemoteConfig {

    private static final Uri URI = Uri.parse("content://com.yg.shelfmax.settings/config");
    private static final long TTL_MS = 5000L;

    private static long lastRead = 0L;
    private static int alpha = 100;
    private static boolean gif = true;
    private static boolean motion = true;
    private static boolean shelfPage = true;
    private static boolean allWidgets = false;
    private static boolean everRead = false;

    private RemoteConfig() {
    }

    private static void refreshIfStale() {
        long now = System.currentTimeMillis();
        if (everRead && now - lastRead < TTL_MS) return;
        lastRead = now;
        try {
            Context ctx = appContext();
            if (ctx == null) return;
            ContentResolver cr = ctx.getContentResolver();
            Cursor c = cr.query(URI, null, null, null, null);
            if (c == null) return;
            try {
                if (c.moveToFirst()) {
                    alpha = c.getInt(0);
                    gif = c.getInt(1) != 0;
                    motion = c.getInt(2) != 0;
                    if (c.getColumnCount() > 3) shelfPage = c.getInt(3) != 0;
                    if (c.getColumnCount() > 4) allWidgets = c.getInt(4) != 0;
                    everRead = true;
                }
            } finally {
                c.close();
            }
        } catch (Throwable ignored) {
        }
        if (alpha < 0) alpha = 0;
        if (alpha > 100) alpha = 100;
    }

    /** 0-100。 */
    static int alpha() {
        refreshIfStale();
        return alpha;
    }

    static boolean gif() {
        refreshIfStale();
        return gif;
    }

    static boolean motion() {
        refreshIfStale();
        return motion;
    }

    static boolean shelfPage() {
        refreshIfStale();
        return shelfPage;
    }

    static boolean allWidgets() {
        refreshIfStale();
        return allWidgets;
    }

    private static Context appContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            return app instanceof Context ? (Context) app : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
