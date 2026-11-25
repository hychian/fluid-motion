package dev.flexy.fluidmotion;

import de.robv.android.xposed.XC_MethodHook;

public abstract class SafeHook extends XC_MethodHook {
    private final String name;

    public interface Body {
        void run(XC_MethodHook.MethodHookParam param) throws Throwable;
    }

    protected SafeHook(String name) {
        this.name = name;
    }

    @Override
    protected final void beforeHookedMethod(XC_MethodHook.MethodHookParam param) {
        try {
            before(param);
        } catch (Throwable t) {
            XLog.e("before " + this.name, t);
        }
    }

    @Override
    protected final void afterHookedMethod(XC_MethodHook.MethodHookParam param) {
        try {
            after(param);
        } catch (Throwable t) {
            XLog.e("after " + this.name, t);
        }
    }

    protected void before(XC_MethodHook.MethodHookParam param) throws Throwable {
    }

    protected void after(XC_MethodHook.MethodHookParam param) throws Throwable {
    }

    public static SafeHook before(String name, final Body body) {
        return new SafeHook(name) {
            @Override
            protected void before(XC_MethodHook.MethodHookParam param) throws Throwable {
                body.run(param);
            }
        };
    }

    public static SafeHook after(String name, final Body body) {
        return new SafeHook(name) {
            @Override
            protected void after(XC_MethodHook.MethodHookParam param) throws Throwable {
                body.run(param);
            }
        };
    }
}
