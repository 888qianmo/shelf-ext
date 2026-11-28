package com.yg.shelfmax;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XC_MethodHook.MethodHookParam;

import java.lang.reflect.Member;
import java.lang.reflect.Method;

public class HookLogicTest {

    private static int pass = 0, fail = 0;

    private static void check(String what, Object actual, Object expected) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        System.out.println((ok ? "PASS  " : "FAIL  ") + what + "  -> " + actual + " (期望 " + expected + ")");
        if (ok) pass++; else fail++;
    }

    private static XC_MethodHook hookFor(String methodName) {
        for (Object[] row : XposedBridge.HOOKS) {
            Object m = row[0];
            if (m instanceof Member && methodName.equals(((Member) m).getName())) {
                return (XC_MethodHook) row[1];
            }
        }
        return null;
    }

    private static Object run(XC_MethodHook h, Object originalResult) throws Exception {
        Method m = h.getClass().getDeclaredMethod("afterHookedMethod", MethodHookParam.class);
        m.setAccessible(true);
        MethodHookParam p = new MethodHookParam();
        p.thisObject = new Object();
        p.setResult(originalResult);
        m.invoke(h, p);
        return p.getResult();
    }

    public static void main(String[] args) throws Exception {
        Class<?> card = Class.forName("com.coloros.assistantscreen.card.CardLimitHelper");
        Class<?> other = Class.forName("com.coloros.assistantscreen.util.OtherHelper");

        MainHook instance = new MainHook();
        Method inspect = MainHook.class.getDeclaredMethod("inspect", Class.class);
        inspect.setAccessible(true);
        inspect.invoke(instance, card);

        int before = XposedBridge.HOOKS.size();
        inspect.invoke(instance, other);   // 非卡片类，应该一条都不加
        check("非卡片类不被 hook", XposedBridge.HOOKS.size(), before);
        // 第二次同一类不重复 hook
        inspect.invoke(instance, card);
        check("同一类不重复 hook", XposedBridge.HOOKS.size(), before);

        check("getMaxCount 5 被抬到 MAX", run(hookFor("getMaxCount"), 5), MainHook.MAX_TOTAL);
        check("canAddCard false 被翻成 true", run(hookFor("canAddCard"), Boolean.FALSE), Boolean.TRUE);
        check("isFull true 被翻成 false", run(hookFor("isFull"), Boolean.TRUE), Boolean.FALSE);
        check("getMaxWidth（只记日志）保持 40", run(hookFor("getMaxWidth"), 40), 40);
        check("getMinCount 不受影响", hookFor("getMinCount") == null ? "未 hook" : "被 hook", "未 hook");

        System.out.println("\n结果: pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
