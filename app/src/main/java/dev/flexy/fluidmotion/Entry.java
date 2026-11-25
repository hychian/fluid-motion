package dev.flexy.fluidmotion;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class Entry implements IXposedHookLoadPackage {
    private static final String LAUNCHER = "com.sec.android.app.launcher";
    private static final String SYSTEMUI = "com.android.systemui";
    private static boolean launcherInstalled;
    private static boolean systemUiInstalled;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (SYSTEMUI.equals(lpparam.packageName) && SYSTEMUI.equals(lpparam.processName) && !systemUiInstalled) {
            systemUiInstalled = true;
            try {
                AppUnlock.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("app unlock install failed", t);
            }
            try {
                ShadeFlyIn.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("shade install failed", t);
            }
            try {
                ScreenWakeLock.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("wake/lock install failed", t);
            }
            try {
                SystemUiEffects.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("systemui effects install failed", t);
            }
        }
        if (LAUNCHER.equals(lpparam.packageName) && LAUNCHER.equals(lpparam.processName) && !launcherInstalled) {
            launcherInstalled = true;
            try {
                UnlockFlyIn.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("unlock fly-in install failed", t);
            }
            try {
                LauncherAnimations.install(lpparam.classLoader);
            } catch (Throwable t) {
                XLog.e("launcher animations install failed", t);
            }
        }
    }
}
