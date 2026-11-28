package de.robv.android.xposed;

import java.lang.reflect.Member;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 测试用的假 XposedBridge：只记录 hook，不真改字节码。 */
public final class XposedBridge {
    public static final List<Object[]> HOOKS = new ArrayList<Object[]>();
    public static void log(String s) { System.out.println("[log] " + s); }
    public static void log(Throwable t) { System.out.println("[log] " + t); }
    public static Object hookMethod(Member m, XC_MethodHook cb) {
        HOOKS.add(new Object[]{m, cb});
        return null;
    }
    public static Set<Object> hookAllMethods(Class<?> c, String name, XC_MethodHook cb) {
        HOOKS.add(new Object[]{"all:" + (c == null ? "null" : c.getName()) + "#" + name, cb});
        return new HashSet<Object>();
    }
    public static Object invokeOriginalMethod(java.lang.reflect.Member m, Object thisObject, Object[] args) throws Throwable {
        System.out.println("[stub] invokeOriginalMethod " + m.getName());
        return null;
    }
    public static Set<Object> hookAllConstructors(Class<?> c, XC_MethodHook cb) { return new HashSet<Object>(); }
}
