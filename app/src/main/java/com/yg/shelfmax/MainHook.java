package com.yg.shelfmax;

import android.content.res.Resources;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * ShelfMax — 解除速览（Shelf）「自选照片」卡片的数量上限。
 *
 * 逆向结论（AssistantScreen.apk / ColorOS 15 版本）：
 *   com.oplus.assistantscreen.card.store.provider.AssistantContentProvider#addResidentCard
 *     → Nv.O#c(int type,int,int,int,From,Integer,Bundle)  (AddCardHelper)
 *        · 总上限：sget Nv.d.b （默认 0x78=120）
 *        · 同类上限：内联常量 const 1 / const 2  ← 用户撞的就是这个
 *        · 顺序：算同类数量 → 与常量比较 → 超了就返回 1，UI 弹「相同卡片添加数量达到最大值」
 *
 * 常量内联在字节码里，hook 拿不到，所以做法是：
 *   在 Nv.O#c 执行期间，把它内部 new 出来的那个 ArrayList（就是同类卡片收集表）的
 *   size() 拦成 0，比较自然通过，后面真正的入库逻辑照常执行（不伪造返回值）。
 */
public class MainHook implements IXposedHookLoadPackage {

    /** 卡片总数上限（写回 Nv.d.b）；同类上限由下面的 size() 技巧放开。 */
    public static final int MAX_TOTAL = 999;

    private static final String TAG = "ShelfMax";

    /** 版本相关的精确目标（AssistantScreen 15.x）。 */
    private static final String ADD_HELPER = "com.oplus.card.display.domain.w";   // AddCardHelper
    private static final String ADD_HELPER_METHOD = "c";    // addResidentCard 的实现
    private static final String LIMIT_CLASS = "com.oplus.card.display.domain.b";  // 总上限字段持有类
    private static final String LIMIT_FIELD = "c";
    private static final String TOAST_MAPPER = "";          // 新版未定位，留空即跳过
    /** 卡片市场的「添加到速览」管理器，上限判断就调它的 getSingleCardNum(type)。 */
    private static final String LAUNCHER_MGR = "com.oplus.assistantscreen.drag.c";  // AddLauncherCardManager
    /** 卡片根 View 的候选类（新版：cardcontainer.ui.*），方法 u(Context) 返回自身。 */
    private static final String[] CARD_VIEWS = {
            "com.oplus.assistantscreen.cardcontainer.ui.y",
            "com.oplus.assistantscreen.cardcontainer.ui.i0",
            "com.oplus.assistantscreen.cardcontainer.ui.CardStoreCardView",
    };
    /** 特殊卡片类型的单独上限判定用的魔法类型号。 */
    private static final int MAGIC_TYPE = 0xD3ECF26;

    /** 兜底方案用的宽泛规则（不写死混淆名，语速快的版本还能命中）。 */
    private static final String[] PKGS = {
            "com.coloros.assistantscreen",
            "com.oplus.assistantscreen",
            "com.heytap.assistantscreen",
            "com.coloros.smartsidebar",
            "com.oplus.shelf",
            "com.oppo.assistantscreen",
            "com.android.launcher",   // 速览页在桌面进程里渲染卡片
            "com.coloros.gallery3d",  // 相册：自选照片的选图与卡片编辑在这里
            "com.oplus.ohome",
    };
    private static final Pattern CLASS_KEY =
            Pattern.compile("(?i).*(card|shelf|album|photo|widget|glance|picker|gallery).*");
    private static final Pattern INT_FORCE =
            Pattern.compile("(?i).*((max|limit|capacity|ceiling).*(count|num|size|item|card|photo|qty)"
                    + "|(count|num|size|item|card|photo|qty).*(max|limit|capacity|ceiling)).*");
    private static final Pattern INT_LOG = Pattern.compile("(?i).*(max|limit|capacity|ceiling).*");
    private static final Pattern CAN_ADD =
            Pattern.compile("(?i)(can|isCan|checkCan|isAllow|allow|isEnable|enable).*(add|append|insert|pick).*");
    private static final Pattern IS_FULL =
            Pattern.compile("(?i)(is|has|check|get|need|hit|reach).*(full|reach|exceed|overflow|limit|max).*");

    private final Set<String> seen = new HashSet<String>();
    /** 自检：四个精确目标是否都挂上了。 */
    private static volatile boolean okHelper, okLimit, okToast, okMgr;
    /** ArrayList 那套 hook 只在需要时装一次。 */
    private static volatile boolean arrayHooked;

    /** 只在 Nv.O#c 执行期间为非空。 */
    private static final ThreadLocal<Boolean> IN_ADD = new ThreadLocal<Boolean>();
    /** Nv.O#c 里 new 出来的那个同类卡片收集表。 */
    private static final ThreadLocal<Object> ARMED_LIST = new ThreadLocal<Object>();
    /** 防止 getDeclaredMethods 触发类加载造成递归。 */
    private static final ThreadLocal<Boolean> IN_INSPECT = new ThreadLocal<Boolean>();

    private static void log(String s) {
        XposedBridge.log(TAG + ": " + s);
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (!isTarget(lp.packageName)) return;
        log("attach " + lp.packageName + " MAX_TOTAL=" + MAX_TOTAL);
        logVersion(lp.packageName);

        hookClassLoader();
        hookCardAlpha(lp.classLoader);
        hookCardAttach();
        hookWidgetViews(lp.classLoader);
        hookDesktopCards(lp.classLoader);
        hookSweep(lp.classLoader);
        hookGif(lp.classLoader);
        hookGalleryGifWhere(lp.classLoader);
        hookGallerySql(lp.classLoader);
        hookGalleryMediaQueries(lp.classLoader);

        // 目标类可能早就加载过了，再主动找一次（不触发静态初始化）
        ensureTargets(lp.classLoader);
        logSelfCheck(lp.packageName);
    }

    private void logSelfCheck(String pkg) {
        boolean all = okHelper && okLimit && okToast && okMgr;
        log("selfcheck " + pkg + " AddCardHelper=" + (okHelper ? "ok" : "-")
                + " 总上限字段=" + (okLimit ? "ok" : "-")
                + " toastMapper=" + (okToast ? "ok" : "-")
                + " AddLauncherCardManager=" + (okMgr ? "ok" : "-"));
        if (!okMgr) {
            log("⚠ 没找到 hr.c：速览可能已升级（本模块适配 17.0.54 / 170000054），需要重新定位");
        } else if (!all) {
            log("部分目标缺失，但关键路径在，通常不影响使用");
        }
    }

    /** 打印被 hook 的速览版本，方便以后版本对不上时快速定位。 */
    private void logVersion(String pkg) {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app == null) return;
            Object pm = app.getClass().getMethod("getPackageManager").invoke(app);
            Object info = pm.getClass().getMethod("getPackageInfo", String.class, int.class)
                    .invoke(pm, pkg, Integer.valueOf(0));
            Object name = info.getClass().getField("versionName").get(info);
            Object code = info.getClass().getField("versionCode").get(info);
            log("target version " + name + " (" + code + ")");
        } catch (Throwable ignored) {
        }
    }

    private static boolean isTarget(String pkg) {
        if (pkg == null) return false;
        for (String p : PKGS) if (p.equals(pkg)) return true;
        return false;
    }

    private void ensureTargets(ClassLoader cl) {
        if (cl == null) return;
        String[] names = {ADD_HELPER, LIMIT_CLASS, LAUNCHER_MGR};
        for (String n : names) {
            try {
                inspect(Class.forName(n, false, cl));
            } catch (Throwable ignored) {
            }
        }
    }

    /** 关键技巧：同类卡片表的 size() 在 Nv.O#c 里被读成 0。 */
    private void hookArrayList() {
        try {
            XposedBridge.hookAllConstructors(ArrayList.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (IN_ADD.get() == null) return;
                    Object self = p.thisObject;
                    if (self instanceof ArrayList) ARMED_LIST.set(self);
                }
            });

            XposedBridge.hookAllMethods(ArrayList.class, "size", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object armed = ARMED_LIST.get();
                    if (armed == null || armed != p.thisObject) return;
                    Object r = p.getResult();
                    int v = (r instanceof Integer) ? ((Integer) r).intValue() : 0;
                    if (v <= 0) return;
                    log("同类卡片表 size=" + v + " -> 0 (放行)");
                    p.setResult(Integer.valueOf(0));
                }
            });
            log("ArrayList ctor/size hooked");
        } catch (Throwable t) {
            log("hook ArrayList failed: " + t);
        }
    }

    private void hookClassLoader() {
        try {
            XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult();
                    if (!(r instanceof Class)) return;
                    try {
                        inspect((Class<?>) r);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            log("hook ClassLoader.loadClass failed: " + t);
        }
    }

    private void inspect(Class<?> c) {
        String name;
        try {
            name = c.getName();
        } catch (Throwable t) {
            return;
        }
        if (name == null || !seen.add(name)) return;

        if (ADD_HELPER.equals(name)) { okHelper = true; hookAddHelper(c); return; }
        if (LIMIT_CLASS.equals(name)) { okLimit = true; patchTotalLimit(c); return; }
        if (LAUNCHER_MGR.equals(name)) { okMgr = true; hookLauncherMgr(c); return; }

        if (!isAppClass(name)) return;
        if (!CLASS_KEY.matcher(name).matches()) return;
        if (IN_INSPECT.get() != null) return;
        IN_INSPECT.set(Boolean.TRUE);
        try {
            inspectInner(c);
        } finally {
            IN_INSPECT.remove();
        }
    }

    /** Nv.O#c —— 真正的添加入口，在这里布下 size 陷阱并记录返回码。 */
    private void hookAddHelper(Class<?> c) {
        if (!arrayHooked) {          // 只有走到 AddCardHelper 这条链才装，省常驻开销
            arrayHooked = true;
            hookArrayList();
        }
        int n = 0;
        for (Method m : runSafely(c.getDeclaredMethods())) {
            if (m == null) continue;
            try {
                if (!ADD_HELPER_METHOD.equals(m.getName())) continue;
                if (m.getReturnType() != int.class) continue;
                if (m.getParameterTypes().length != 7) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        IN_ADD.set(Boolean.TRUE);
                        ARMED_LIST.remove();
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        IN_ADD.remove();
                        ARMED_LIST.remove();
                        Throwable t = p.getThrowable();
                        if (t != null) {
                            log("Nv.O.c 抛异常: " + t);
                            return;
                        }
                        Object r = p.getResult();
                        int code = (r instanceof Integer) ? ((Integer) r).intValue() : -999;
                        log("Nv.O.c 返回码=" + code
                                + (code == 0 ? " (成功)" : " (非0=被拦，1同类上限/2总数上限/3配置异常/5特殊)"));
                        // size 陷阱被内联优化吃掉时的兜底：临时改掉已有卡片的类型再重试一次
                        if (code == 1 || code == 5) retryBypass(m, p);
                    }
                });
                n++;
            } catch (Throwable t) {
                log("hook Nv.O.c failed: " + t);
            }
        }
        log("Nv.O#c hooked x" + n);
    }

    /**
     * 兜底：如果 size() 被 ART 内联导致陷阱失效，就把已有卡片的类型字段临时改成 -1，
     * 再走一次原始方法，让同类计数变成 0；完成后立刻还原字段。
     * CardDisplayInfo.d 是 final int，普通反射改不了，用 sun.misc.Unsafe 写。
     */
    private void retryBypass(Method m, XC_MethodHook.MethodHookParam p) {
        Object self = p.thisObject;
        java.util.List<?> list;
        try {
            Field gf = findField(self.getClass(), "g");
            if (gf == null) { log("兜底失败：找不到 Nv.O.g"); return; }
            gf.setAccessible(true);
            Object o = gf.get(self);
            if (!(o instanceof java.util.List)) { log("兜底失败：Nv.O.g 不是 List"); return; }
            list = (java.util.List<?>) o;
        } catch (Throwable t) {
            log("兜底失败：取列表 " + t);
            return;
        }

        ArrayList<Object[]> changed = new ArrayList<Object[]>();
        try {
            for (Object e : new ArrayList<Object>(list)) {
                try {
                    Field af = e.getClass().getField("a");
                    Object info = af.get(e);
                    if (info == null) continue;
                    Field df = info.getClass().getField("d");
                    int old = df.getInt(info);
                    if (old == -1) continue;
                    if (forceSetInt(info, df, -1)) {
                        changed.add(new Object[]{info, Integer.valueOf(old)});
                    }
                } catch (Throwable ignored) {
                }
            }
            if (changed.isEmpty()) { log("兜底失败：没有可临时改写的卡片"); return; }

            log("兜底重试：临时改写 " + changed.size() + " 张卡片的类型");
            Object r = XposedBridge.invokeOriginalMethod(m, self, p.args);
            int again = (r instanceof Integer) ? ((Integer) r).intValue() : -999;
            log("兜底重试返回码=" + again + (again == 0 ? " (成功)" : " (仍被拦)"));
            if (again == 0) p.setResult(Integer.valueOf(0));
        } catch (Throwable t) {
            log("兜底重试异常 " + t);
        } finally {
            for (Object[] c : changed) {
                try {
                    forceSetInt(c[0], c[0].getClass().getField("d"), ((Integer) c[1]).intValue());
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Field findField(Class<?> c, String name) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                return k.getDeclaredField(name);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Object UNSAFE;
    private static Method UNSAFE_OFFSET;
    private static Method UNSAFE_PUT_INT;

    /** 用 Unsafe 写 final 字段（ART 上照写不误）。 */
    private static boolean forceSetInt(Object target, Field field, int value) {
        try {
            if (UNSAFE == null) {
                Class<?> uc = Class.forName("sun.misc.Unsafe");
                Field f = uc.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                UNSAFE = f.get(null);
                UNSAFE_OFFSET = uc.getMethod("objectFieldOffset", Field.class);
                UNSAFE_PUT_INT = uc.getMethod("putInt", Object.class, long.class, int.class);
            }
            long off = ((Long) UNSAFE_OFFSET.invoke(UNSAFE, field)).longValue();
            UNSAFE_PUT_INT.invoke(UNSAFE, target, Long.valueOf(off), Integer.valueOf(value));
            return true;
        } catch (Throwable t) {
            log("Unsafe 写字段失败 " + field.getName() + ": " + t);
            return false;
        }
    }

    /** 总上限 Nv.d.b（120 → MAX_TOTAL）。非 final，直接写。 */    private void patchTotalLimit(Class<?> c) {
        try {
            Field f = c.getDeclaredField(LIMIT_FIELD);
            f.setAccessible(true);
            int old = f.getInt(null);
            f.setInt(null, MAX_TOTAL);
            log("Nv.d.b " + old + " -> " + MAX_TOTAL);
        } catch (Throwable t) {
            log("patch Nv.d.b failed: " + t);
        }
    }

    /**
     * hr.c（AddLauncherCardManager）
     *   c(int type)   → 该类卡片现有数量，UI 与 provider 都拿它和 5（特殊类型 1）比较
     *   a(int type)   → 真正调 launcher 加卡，返回结果码
     *   b(int)        → 同族计数，只记日志
     * 把「会被判超限」的计数改成 0，比较自然通过。
     */
    private void hookLauncherMgr(Class<?> c) {
        int n = 0;
        for (Method m : runSafely(c.getDeclaredMethods())) {
            if (m == null) continue;
            try {
                final String mn = m.getName();
                Class<?>[] ps = m.getParameterTypes();

                // b(int): 同类卡片数量，UI/provider 拿它和 5 比较
                if ("b".equals(mn) && ps.length == 1 && ps[0] == int.class && m.getReturnType() == int.class) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            Object r = p.getResult();
                            if (!(r instanceof Integer)) return;
                            int v = ((Integer) r).intValue();
                            Object a0 = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                            int type = (a0 instanceof Integer) ? ((Integer) a0).intValue() : 0;
                            int limit = (type == MAGIC_TYPE) ? 1 : 5;
                            log("同类数量 count(type=" + type + ")=" + v + " 上限=" + limit);
                            if (v >= limit) {
                                log("  -> 改成 0 放行");
                                p.setResult(Integer.valueOf(0));
                            }
                        }
                    });
                    n++;
                } else if ("a".equals(mn) && m.getReturnType() == int.class) {
                    // a(int,int,boolean): 真正调 launcher 加卡
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            log("drag.c#a(" + (p.args != null && p.args.length > 0 ? p.args[0] : "?") + ") -> " + p.getResult());
                        }
                    });
                    n++;
                }
            } catch (Throwable t) {
                log("hook drag.c failed: " + t);
            }
        }
        log("drag.c hooked x" + n);
    }

    /** pp.u#d(int)：UI 把结果码翻译成 toast 的地方，打日志便于核对。 */
    private void hookToastMapper(Class<?> c) {
        int n = 0;
        for (Method m : runSafely(c.getDeclaredMethods())) {
            if (m == null) continue;
            try {
                if (!"d".equals(m.getName())) continue;
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length != 1 || ps[0] != int.class) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        Object a = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                        log("UI 收到结果码 " + a + "  from " + caller());
                    }
                });
                n++;
            } catch (Throwable t) {
                log("hook pp.u#d failed: " + t);
            }
        }
        if (n > 0) log("pp.u#d hooked x" + n);
    }

    private static Method[] runSafely(Method[] ms) {
        return ms == null ? new Method[0] : ms;
    }

    private static String caller() {
        try {
            StackTraceElement[] st = new Throwable().getStackTrace();
            StringBuilder sb = new StringBuilder();
            int start = 1;
            for (int i = start; i < st.length && sb.length() < 180; i++) {
                String cn = st[i].getClassName();
                if (cn.startsWith("de.robv.") || cn.startsWith("com.yg.shelfmax")) continue;
                sb.append(cn).append('#').append(st[i].getMethodName()).append(' ');
            }
            return sb.toString();
        } catch (Throwable t) {
            return "?";
        }
    }

    /**
     * 卡片透明度：
     *   mp.r#s(Context):View 返回的就是卡片根 View（return-object p0），每次取用时设 alpha；
     *   再挂一个 mp.r#P 绑定回调，重新绑定时也补一次，避免卡片复用时被应用重置。
     * alpha=100 时不动，交给应用自己的进场动画。
     */
    /**
     * 卡片被 add 进容器/列表时设一次 alpha。
     * 只认卡片自家包（com.oplus.assistantscreen.cardcontainer.*）或速览容器作为父级。
     */
    private void hookCardAttach() {
        try {
            XposedBridge.hookAllMethods(android.view.ViewGroup.class, "onViewAdded", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object child = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                        if (!(child instanceof android.view.View)) return;
                        Object parent = p.thisObject;
                        String cn = child.getClass().getName();
                        String pn = parent == null ? "" : parent.getClass().getName();
                        if (cn.startsWith("com.android.launcher") && !seenViews.contains(cn)) {
                            if (seenViews.size() < 40) {
                                seenViews.add(cn);
                                log("desktop view: " + cn);
                            }
                        }
                        if (parent instanceof android.appwidget.AppWidgetHostView) {
                            applyAlphaForced(parent);
                            return;
                        }
                        boolean card = cn.startsWith("com.oplus.assistantscreen.cardcontainer")
                                || cn.startsWith("com.oplus.card.ui")
                                || pn.startsWith("com.oplus.card.ui");
                        if (card) applyAlpha(child);
                    } catch (Throwable ignored) {
                    }
                }
            });
            // 桌面小组件：AppWidgetHostView 就是容器，把 alpha 设在它身上
            XposedBridge.hookAllMethods(android.appwidget.AppWidgetHostView.class, "setAppWidget",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object info = (p.args != null && p.args.length > 1) ? p.args[1] : null;
                            if (info == null) return;
                            Object cn = info.getClass().getField("provider").get(info);
                            String pkg = (String) cn.getClass().getField("packageName").get(cn);
                            boolean whitelisted = "com.coloros.gallery3d".equals(pkg)
                                    || "com.android.launcher".equals(pkg)
                                    || "com.oplus.assistantscreen".equals(pkg);
                            if (whitelisted || RemoteConfig.allWidgets()) {
                                applyAlphaForced(p.thisObject);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            // AppWidgetHost#createView 是小组件宿主的工厂，比 setAppWidget 可靠
            XposedBridge.hookAllMethods(android.appwidget.AppWidgetHost.class, "createView",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object view = p.getResult();
                            if (!(view instanceof android.view.View)) return;
                            String pkg = "";
                            if (p.args != null && p.args.length > 2 && p.args[2] != null) {
                                Object info = p.args[2];
                                Object cn2 = info.getClass().getField("provider").get(info);
                                pkg = (String) cn2.getClass().getField("packageName").get(cn2);
                            }
                            boolean whitelisted = "com.coloros.gallery3d".equals(pkg)
                                    || "com.android.launcher".equals(pkg)
                                    || "com.oplus.assistantscreen".equals(pkg)
                                    || "com.oplus.ohome".equals(pkg);
                            log("widget createView: " + pkg);
                            if (whitelisted || RemoteConfig.allWidgets()) {
                                applyAlphaForced(view);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            log("widget createView hooked");
        } catch (Throwable t) {
            log("card attach hook failed: " + t);
        }
    }

    private static Class<?>[] WIDGET_CLASSES = new Class<?>[0];

    /** 桌面小组件宿主（launcher 自己的子类），创建/刷新时设 alpha。 */
    /** 界面拿到焦点时扫一遍 View 树，给所有"卡片/小组件"类设 alpha（覆盖创建时机各异的实现）。 */
    private void hookSweep(ClassLoader cl) {
        final String[] names = {
                "com.android.launcher3.card.LauncherCardView",
                "com.android.launcher3.WrapWidgetViewContainer",
                "com.android.launcher3.widget.CustomLauncherAppWidgetHostView",
                "com.android.launcher3.widget.NavigableAppWidgetHostView",
                "com.android.launcher3.widget.LauncherAppWidgetHostView",
                "com.oplus.card.ui.AssistantScreenCardListView",
                "com.oplus.assistantscreen.cardcontainer.ui.y",
                "com.oplus.assistantscreen.cardcontainer.ui.i0",
                "com.oplus.assistantscreen.cardcontainer.ui.CardStoreCardView",
        };
        final java.util.ArrayList<Class<?>> list = new java.util.ArrayList<Class<?>>();
        for (String n : names) {
            try {
                list.add(Class.forName(n, false, cl));
            } catch (Throwable ignored) {
            }
        }
        if (list.isEmpty()) {
            log("sweep skipped (no target classes)");
            return;
        }
        SWEEP_CLASSES = list.toArray(new Class<?>[0]);

        try {
            XposedBridge.hookAllMethods(android.app.Activity.class, "onWindowFocusChanged",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            android.app.Activity a = (android.app.Activity) p.thisObject;
                            android.view.View root = a.getWindow() == null ? null : a.getWindow().getDecorView();
                            int n = sweep(root, 0);
                            if (n > 0) log("sweep applied " + n + " views in " + a.getClass().getSimpleName());
                        } catch (Throwable ignored) {
                        }
                    }
                });
            log("sweep hooked (" + SWEEP_CLASSES.length + " classes)");
        } catch (Throwable t) {
            log("sweep hook failed: " + t);
        }
    }

    private static Class<?>[] SWEEP_CLASSES = new Class<?>[0];

    private static final java.util.regex.Pattern VIEW_NAME =
            java.util.regex.Pattern.compile("(?i)(launcher3\\.card\\.|LauncherAppWidgetHostView|WrapWidgetViewContainer|cardcontainer|AssistantScreenCard)");

    private static boolean isTargetView(android.view.View v) {
        for (Class<?> c : SWEEP_CLASSES) {
            if (c.isInstance(v)) return true;
        }
        // 已知类没覆盖到的实现，按类名兜一层
        return VIEW_NAME.matcher(v.getClass().getName()).find();
    }

    private static int sweep(android.view.View v, int depth) {
        if (v == null || depth > 25) return 0;
        int n = 0;
        if (isTargetView(v)) {
            applyAlphaForced(v);
            String nm = v.getClass().getName();
            if (seenSweep.size() < 20 && !seenSweep.contains(nm)) {
                seenSweep.add(nm);
                log("alpha target: " + nm);
            }
            n++;
        }
        if ("com.android.launcher3.ShortcutAndWidgetContainer".equals(v.getClass().getName())
                && v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g0 = (android.view.ViewGroup) v;
            for (int i = 0; i < g0.getChildCount() && i < 40; i++) {
                android.view.View ch = g0.getChildAt(i);
                if (ch == null) continue;
                String nm = ch.getClass().getName();
                if (seenWorkspace.size() < 30 && !seenWorkspace.contains(nm)) {
                    seenWorkspace.add(nm);
                    log("workspace item: " + nm);
                }
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            int c = g.getChildCount();
            for (int i = 0; i < c && i < 200; i++) {
                n += sweep(g.getChildAt(i), depth + 1);
            }
        }
        return n;
    }

    /**
     * GIF：速览用 Coil 加载卡片图，但这个 Coil 没打包 GIF 解码器，只出首帧。
     * 在 ImageEntity#setImageSrcInterval(ImageView, src) 之前拦一把：
     * 如果 src 是 gif，用系统 ImageDecoder 解成 AnimatedImageDrawable 直接塞进 ImageView，
     * 然后跳过原加载（原加载对 gif 只会失败或出静态图）。
     */
    /**
     * 相册侧：自选照片的选图集合用 mode & 0x400 开关一段
     * "(media_type != 3 AND mime_type != 'image/gif')" 的 where 条件，把 GIF 排除了。
     * 这里把返回的 where 串里的这段去掉，让 GIF 正常出现在选择列表里。
     */
    /** 诊断：把相册里查 local_media 的 SQL 打出来，直接看是谁把 GIF 过滤了。 */
    private void hookGallerySql(ClassLoader cl) {
        try {
            Class<?> db = Class.forName("android.database.sqlite.SQLiteDatabase", false, cl);
            XC_MethodHook cb = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        String sql = null;
                        for (Object a : p.args) {
                            if (a instanceof String) { sql = (String) a; break; }
                        }
                        if (sql == null) return;
                        // 直接把“排除 gif”的条件从 SQL 里去掉，不管它是哪个类拼的
                        // 相册用 mime 白名单查图：mime_type IN ("image/jpeg",...)，GIF 不在里面
                        if (sql != null && !sql.toLowerCase().contains("image/gif")) {
                            String fixed = sql.replaceFirst(
                                    "(?i)(mime_type\\s+IN\\s*\\(\\s*)([\"'])", "$1$2image/gif$2,");
                            if (!fixed.equals(sql)) {
                                for (int i = 0; i < p.args.length; i++) {
                                    if (p.args[i] instanceof String && p.args[i].equals(sql)) {
                                        p.args[i] = fixed;
                                        log("sql 白名单加入 image/gif");
                                        sql = fixed;
                                        break;
                                    }
                                }
                            }
                        }
                        if (sql.contains("image/gif") && (sql.contains("!=") || sql.contains("<>"))) {
                            String fixed = sql.replaceAll("\\s*(AND|and)\\s+mime_type\\s*(!=|<>)\\s*'image/gif'", "");
                            if (!fixed.equals(sql)) {
                                for (int i = 0; i < p.args.length; i++) {
                                    if (p.args[i] instanceof String && p.args[i].equals(sql)) {
                                        p.args[i] = fixed;
                                        log("gallery sql 去掉 gif 排除");
                                        sql = fixed;
                                        break;
                                    }
                                }
                            }
                        }
                        if (!sql.contains("local_media") && !sql.contains("widget_display_list")) return;
                        synchronized (seenSql) {
                            if (seenSql.size() >= 6) return;
                            String key = sql.length() > 200 ? sql.substring(0, 200) : sql;
                            if (!seenSql.add(key)) return;
                        }
                        log("gallery sql: " + sql);
                    } catch (Throwable ignored) {
                    }
                }
            };
            XposedBridge.hookAllMethods(db, "rawQuery", cb);
            XposedBridge.hookAllMethods(db, "query", cb);
            XposedBridge.hookAllMethods(db, "rawQueryWithFactory", cb);
            XposedBridge.hookAllMethods(db, "queryWithFactory", cb);
            log("gallery sql hook ok");
        } catch (Throwable t) {
            log("gallery sql hook failed: " + t);
        }
    }

    private static final java.util.Set<String> seenSql = new java.util.HashSet<String>();

    /** 诊断 2：AndroidX/Room 的 SupportSQLiteDatabase、ContentResolver、SQLiteQueryBuilder 三处一起抓。 */
    private void hookGalleryMediaQueries(ClassLoader cl) {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    StringBuilder sb = new StringBuilder();
                    for (Object a : p.args) {
                        if (a instanceof String) sb.append((String) a).append(" | ");
                        else if (a instanceof android.net.Uri) sb.append(a.toString()).append(" | ");
                    }
                    String line = sb.toString();
                    if (line.isEmpty()) return;
                    String low = line.toLowerCase();
                    if (!low.contains("media") && !low.contains("gallery") && !low.contains("image")) return;
                    synchronized (seenSql2) {
                        if (seenSql2.size() >= 8) return;
                        String key = line.length() > 240 ? line.substring(0, 240) : line;
                        if (!seenSql2.add(key)) return;
                    }
                    log("media query: " + (line.length() > 260 ? line.substring(0, 260) : line));
                    // 如果 selection 里带“排除 gif”，就地改写掉
                    if (p.args != null) {
                        for (int i = 0; i < p.args.length; i++) {
                            if (!(p.args[i] instanceof String)) continue;
                            String sel = (String) p.args[i];
                            if (sel == null || !sel.contains("image/gif")) continue;
                            String fixed = sel.replaceAll(
                                    "(?i)\\s*(and|or)?\\s*(local_media\\.)?mime_type\\s*(!=|<>)\\s*'image/gif'", " AND 1=1");
                            if (!fixed.equals(sel)) {
                                p.args[i] = fixed;
                                log("selection 去掉 gif 排除");
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        int n = 0;
        String[] classes = {
                "androidx.sqlite.db.framework.FrameworkSQLiteDatabase",
                "android.database.sqlite.SQLiteQueryBuilder",
        };
        for (String cn : classes) {
            try {
                Class<?> c = Class.forName(cn, false, cl);
                XposedBridge.hookAllMethods(c, "query", cb);
                XposedBridge.hookAllMethods(c, "buildQueryString", cb);
                n++;
            } catch (Throwable ignored) {
            }
        }
        try {
            XposedBridge.hookAllMethods(android.content.ContentResolver.class, "query", cb);
            n++;
        } catch (Throwable ignored) {
        }
        log("media query hooks x" + n);
    }

    private static final java.util.Set<String> seenSql2 = new java.util.HashSet<String>();

    private void hookGalleryGifWhere(ClassLoader cl) {
        String[] classes = {
                "com.oplus.gallery.business_lib.model.data.base.set.w$a",
                "com.oplus.gallery.business_lib.model.data.base.set.b$a",
                "com.oplus.gallery.business_lib.model.data.base.set.l$a",
                "com.oplus.gallery.business_lib.model.data.base.set.v",
        };
        int n = 0;
        for (String cn : classes) {
            try {
                Class<?> c = Class.forName(cn, false, cl);
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getReturnType() != String.class) continue;
                    String mn = m.getName();
                    if (!"getWhere".equals(mn) && !"X0".equals(mn)) continue;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            Object r = p.getResult();
                            if (!(r instanceof String)) return;
                            String q = (String) r;
                            if (!q.contains("image/gif")) return;
                            String out = q.replaceAll("\\s*(AND|OR)\\s+mime_type\\s*!=\\s*'image/gif'", "");
                            if (!out.equals(q)) {
                                p.setResult(out);
                                log("gallery where 放行 GIF");
                            }
                        }
                    });
                    n++;
                }
            } catch (Throwable ignored) {
            }
        }
        if (n > 0) log("gallery gif where hooked x" + n);
    }

    private void hookGif(ClassLoader cl) {
        try {
            Class<?> ie = Class.forName("com.oplus.smartengine.entity.ImageEntity", false, cl);
            int n = 0;
            for (Method m : ie.getDeclaredMethods()) {
                if (!"setImageSrcInterval".equals(m.getName())) continue;
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length != 2 || ps[0] != android.widget.ImageView.class) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            if (!RemoteConfig.gif()) return;
                            Object src = (p.args != null && p.args.length > 1) ? p.args[1] : null;
                            if (src == null) return;
                            String s = String.valueOf(src);
                            if (!isGif(s, ((android.widget.ImageView) p.args[0]).getContext())) return;
                            android.widget.ImageView iv = (android.widget.ImageView) p.args[0];
                            android.graphics.drawable.Drawable d = decodeAnimated(iv.getContext(), s);
                            if (d == null) return;
                            iv.setImageDrawable(d);
                            p.setResult(null);
                            log("GIF -> AnimatedImageDrawable: " + s);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                n++;
            }
            if (n > 0) log("gif hook ok x" + n);
        } catch (Throwable t) {
            log("gif hook failed: " + t);
        }
    }

    private static boolean isGif(String s, android.content.Context ctx) {
        String low = s.toLowerCase();
        if (low.endsWith(".gif")) return true;
        if (!low.startsWith("content://")) return false;
        try {
            String type = ctx.getContentResolver().getType(android.net.Uri.parse(s));
            return "image/gif".equalsIgnoreCase(type);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用平台 ImageDecoder（API 28+）解动图；走反射以兼容编译期 stub。 */
    private static android.graphics.drawable.Drawable decodeAnimated(android.content.Context ctx, String s) {
        try {
            Class<?> dec = Class.forName("android.graphics.ImageDecoder");
            Class<?> srcCls = Class.forName("android.graphics.ImageDecoder$Source");
            Object source;
            android.net.Uri uri = android.net.Uri.parse(s);
            if ("content".equals(uri.getScheme()) || "file".equals(uri.getScheme())) {
                Method create = dec.getMethod("createSource", android.content.ContentResolver.class, android.net.Uri.class);
                source = create.invoke(null, ctx.getContentResolver(), uri);
            } else {
                Method create = dec.getMethod("createSource", java.io.File.class);
                source = create.invoke(null, new java.io.File(s));
            }
            Method decode = dec.getMethod("decodeDrawable", srcCls);
            Object d = decode.invoke(null, source);
            if (!(d instanceof android.graphics.drawable.Drawable)) return null;
            android.graphics.drawable.Drawable drawable = (android.graphics.drawable.Drawable) d;
            try {
                Class<?> anim = Class.forName("android.graphics.drawable.AnimatedImageDrawable");
                if (anim.isInstance(drawable)) anim.getMethod("start").invoke(drawable);
            } catch (Throwable ignored) {
            }
            return drawable;
        } catch (Throwable t) {
            return null;
        }
    }

    private void hookDesktopCards(ClassLoader cl) {
        try {
            Class<?> base = Class.forName("com.android.launcher3.card.LauncherCardView", false, cl);
            XposedBridge.hookAllConstructors(base, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    applyAlphaForced(p.thisObject);
                }
            });
            log("desktop card ctor hooked (LauncherCardView)");
        } catch (Throwable t) {
            log("desktop card hook failed: " + t);
        }
    }

    private void hookWidgetViews(ClassLoader cl) {
        String[] names = {
                "com.android.launcher3.widget.CustomLauncherAppWidgetHostView",
                "com.android.launcher3.widget.LauncherAppWidgetHostView",
        };
        for (final String n : names) {
            try {
                Class<?> c = Class.forName(n, false, cl);
                XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        applyAlphaForced(p.thisObject);
                    }
                });
                for (Method m : c.getDeclaredMethods()) {
                    if (!"animateWdigetAlpha".equals(m.getName())) continue;
                    Class<?>[] ps = m.getParameterTypes();
                    if (ps.length != 1 || ps[0] != float.class) continue;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            int a = RemoteConfig.alpha();
                            if (a >= 100) return;
                            if (p.args != null && p.args.length > 0) {
                                p.args[0] = Float.valueOf(a / 100f);
                            }
                        }
                    });
                    log("widget animateWdigetAlpha hooked " + n);
                }
                log("widget view hooked " + n);
            } catch (Throwable ignored) {
            }
        }
    }

    private void hookCardAlpha(ClassLoader cl) {
        for (final String cn : CARD_VIEWS) {
            try {
                Class<?> card = Class.forName(cn, false, cl);
                for (Method m : card.getDeclaredMethods()) {
                    if (!"u".equals(m.getName())) continue;
                    Class<?>[] ps = m.getParameterTypes();
                    if (ps.length != 1 || m.getReturnType() != android.view.View.class) continue;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            applyAlpha(p.getResult());
                        }
                    });
                    log("card alpha hooked " + cn + "#u");
                }
                // 卡片实例本身一构造出来就设一次，比等 u() 被调用可靠
                XposedBridge.hookAllConstructors(card, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        applyAlpha(p.thisObject);
                    }
                });
                log("card alpha ctor hooked " + cn);
            } catch (Throwable ignored) {
            }
        }
    }

    private static volatile boolean alphaLogged = false;
    private static final java.util.Set<String> seenViews = new java.util.HashSet<String>();
    private static final java.util.Set<String> seenSweep = new java.util.HashSet<String>();
    private static final java.util.Set<String> seenWorkspace = new java.util.HashSet<String>();

    /** 小组件用：不受「仅速览页」开关影响。 */
    private static void applyAlphaForced(Object view) {
        if (!(view instanceof android.view.View)) return;
        try {
            int a = RemoteConfig.alpha();
            if (a >= 100) return;
            android.view.View v = (android.view.View) view;
            float target = a / 100f;
            if (Math.abs(v.getAlpha() - target) > 0.01f) {
                v.setAlpha(target);
                if (!alphaLogged) {
                    alphaLogged = true;
                    log("小组件透明度 -> " + a + "% (" + v.getClass().getName() + ")");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void applyAlpha(Object view) {
        if (!RemoteConfig.shelfPage()) return;   // 只作用于桌面小组件时跳过速览页卡片
        if (!(view instanceof android.view.View)) return;
        try {
            int a = RemoteConfig.alpha();
            if (a >= 100) return;
            android.view.View v = (android.view.View) view;
            float target = a / 100f;
            if (Math.abs(v.getAlpha() - target) > 0.01f) {
                v.setAlpha(target);
                if (!alphaLogged) {
                    alphaLogged = true;
                    log("卡片透明度 -> " + a + "% (" + v.getClass().getName() + ")");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 上限写在 integer 资源里时的兜底。 */
    private void hookIntegerResources() {
        try {
            XposedBridge.hookAllMethods(Resources.class, "getInteger", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Resources res = (Resources) p.thisObject;
                        Integer id = (Integer) p.args[0];
                        Integer val = (Integer) p.getResult();
                        if (res == null || id == null || val == null) return;
                        if (val.intValue() < 1 || val.intValue() > 64) return;
                        String name = res.getResourceName(id.intValue());
                        if (name == null || !INT_LOG.matcher(name).matches()) return;
                        log("res " + name + "=" + val + " -> " + MAX_TOTAL);
                        p.setResult(Integer.valueOf(MAX_TOTAL));
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            log("hook Resources.getInteger failed: " + t);
        }
    }

    /** 宽泛规则：名字里带卡片/上限语义的方法。 */
    /** 只对我们关心的两家（速览/桌面）自家代码生效，框架类一律跳过。 */
    private static boolean isAppClass(String name) {
        return name.startsWith("com.oplus.") || name.startsWith("com.coloros.")
                || name.startsWith("com.heytap.");
    }

    private void inspectInner(Class<?> c) {
        for (Method m : runSafely(c.getDeclaredMethods())) {
            if (m == null) continue;
            try {
                if (Modifier.isAbstract(m.getModifiers())) continue;
                if (m.isSynthetic() || m.isBridge()) continue;
                String n = m.getName();
                int pc = m.getParameterTypes().length;
                Class<?> rt = m.getReturnType();
                if (rt == int.class && pc <= 2) {
                    if (INT_FORCE.matcher(n).matches()) hookInt(c, m, true);
                    else if (INT_LOG.matcher(n).matches()) hookInt(c, m, false);
                } else if (rt == boolean.class && pc <= 3) {
                    if (CAN_ADD.matcher(n).matches()) hookBool(c, m, true);
                    else if (IS_FULL.matcher(n).matches()) hookBool(c, m, false);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void hookInt(final Class<?> c, final Method m, final boolean force) {
        try {
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult();
                    if (!(r instanceof Integer)) return;
                    int v = ((Integer) r).intValue();
                    if (!force) {
                        log(c.getSimpleName() + "#" + m.getName() + "()=" + v + " (log only)");
                        return;
                    }
                    if (v < 1 || v > 64) return;
                    log(c.getSimpleName() + "#" + m.getName() + "()=" + v + " -> " + MAX_TOTAL);
                    p.setResult(Integer.valueOf(MAX_TOTAL));
                }
            });
        } catch (Throwable t) {
            log("hookMethod failed " + c.getName() + "#" + m.getName() + ": " + t);
        }
    }

    private void hookBool(final Class<?> c, final Method m, final boolean force) {
        try {
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult();
                    if (!(r instanceof Boolean)) return;
                    boolean v = ((Boolean) r).booleanValue();
                    if (v == force) return;
                    log(c.getSimpleName() + "#" + m.getName() + "()=" + v + " -> " + force);
                    p.setResult(Boolean.valueOf(force));
                }
            });
        } catch (Throwable t) {
            log("hookMethod failed " + c.getName() + "#" + m.getName() + ": " + t);
        }
    }
}
