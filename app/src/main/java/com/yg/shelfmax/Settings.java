package com.yg.shelfmax;

import android.content.Context;
import android.content.SharedPreferences;

/** 模块设置：写在模块自己的 SharedPreferences 里，速览进程通过 SettingsProvider 读。 */
public final class Settings {

    public static final String PREFS = "shelf_ext";

    /** 卡片整体透明度，0-100（100 = 原样）。 */
    public int alpha = 100;
    /** 自选照片卡片是否允许 GIF。 */
    public boolean gif = true;
    /** 自选照片卡片是否允许实况照片。 */
    public boolean motion = true;
    /** 透明度是否也作用于速览页内的卡片。 */
    public boolean shelfPage = true;
    /** 透明度是否作用于桌面上所有小组件（关掉时只匹配相册/速览）。 */
    public boolean allWidgets = false;

    public static Settings load(Context c) {
        Settings s = new Settings();
        try {
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            s.alpha = p.getInt("alpha", 100);
            s.gif = p.getBoolean("gif", true);
            s.motion = p.getBoolean("motion", true);
            s.shelfPage = p.getBoolean("shelfPage", true);
            s.allWidgets = p.getBoolean("allWidgets", false);
        } catch (Throwable ignored) {
        }
        if (s.alpha < 0) s.alpha = 0;
        if (s.alpha > 100) s.alpha = 100;
        return s;
    }

    public void save(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            p.edit().putInt("alpha", alpha)
                    .putBoolean("gif", gif).putBoolean("motion", motion)
                    .putBoolean("shelfPage", shelfPage).putBoolean("allWidgets", allWidgets)
                    .apply();
        } catch (Throwable ignored) {
        }
    }
}
