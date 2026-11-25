package dev.flexy.fluidmotion;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.SurfaceControl;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

final class AppUnlock {
    private static final String CONTROLLER = "com.android.systemui.keyguard.KeyguardSecLegacyUnlockAnimationControllerImpl";
    private static final long GIVE_UP_MS = 4000L;
    private static final long READY_FALLBACK_MS = 700L;

    private static long aAnchor;
    private static long aDelay;
    private static long aStart;
    private static Display display;
    private static ValueAnimator last;
    private static int playing;
    private static PowerManager power;
    private static boolean waking;
    private static volatile boolean zooming;

    private static boolean enabled = Settings.DEF_APP_ENABLED;
    private static float startScale = Settings.DEF_APP_ZOOM_SCALE / 100.0f;
    private static int duration = Settings.DEF_APP_ZOOM_DURATION;
    private static float dampingRatio = Settings.dampingRatio(Settings.DEF_APP_ZOOM_BOUNCE);
    private static volatile float appAlpha = 1.0f;
    private static final List<ValueAnimator> stock = new ArrayList<>();

    private static float springX;
    private static float springV;
    private static long lastFrameNs;

    private AppUnlock() {
    }

    static void install(ClassLoader cl) {
        Class<?> cls = Refl.findClass(CONTROLLER, cl);
        if (cls == null) {
            return;
        }
        int n = Refl.hookAll(cls, "playAppUnlockAnimation", new SafeHook("app unlock") {
            @Override
            protected void before(XC_MethodHook.MethodHookParam p) {
                endStock();
                playing++;
                services();
                loadSettings();
                waking = !screenOn();
            }

            @Override
            protected void after(XC_MethodHook.MethodHookParam p) {
                if (playing > 0) {
                    playing--;
                }
                if (!enabled || p.thisObject == null) {
                    return;
                }
                start(p.thisObject);
            }
        });

        n += Refl.hookAll(cls, "updateLeashAlpha", SafeHook.before("app unlock alpha", p -> {
            if (!zooming || SystemClock.uptimeMillis() - aStart >= 3000L || p.args.length <= 0 || !(p.args[0] instanceof Float)) {
                return;
            }
            p.args[0] = Math.max((Float) p.args[0], appAlpha);
        }));

        try {
            Method setDuration = ValueAnimator.class.getDeclaredMethod("setDuration", Long.TYPE);
            XposedBridge.hookMethod(setDuration, SafeHook.before("app unlock stretch", p -> {
                if (playing <= 0 || !enabled || p.args.length == 0 || !(p.args[0] instanceof Long)) {
                    return;
                }
                long d = (Long) p.args[0];
                long stretch = ((long) duration) + (waking ? 1000L : 0L);
                if (d <= 0 || d >= stretch || !inController()) {
                    return;
                }
                p.args[0] = stretch;
                if (p.thisObject instanceof ValueAnimator) {
                    synchronized (stock) {
                        stock.add((ValueAnimator) p.thisObject);
                    }
                }
            }));
            n++;
        } catch (Throwable t) {
            XLog.e("app unlock stretch hook", t);
        }
        XLog.i("app unlock hooks: " + n);
    }

    private static void loadSettings() {
        RemoteSettings.watch();
        Bundle s = RemoteSettings.get();
        enabled = s.getBoolean(Settings.APP_ENABLED, Settings.DEF_APP_ENABLED);
        startScale = s.getInt(Settings.APP_ZOOM_SCALE, Settings.DEF_APP_ZOOM_SCALE) / 100.0f;
        duration = Math.max(120, s.getInt(Settings.APP_ZOOM_DURATION, Settings.DEF_APP_ZOOM_DURATION));
        int bounce = s.getInt(Settings.APP_ZOOM_BOUNCE, Settings.DEF_APP_ZOOM_BOUNCE);
        dampingRatio = Math.max(0.55f, Settings.dampingRatio(bounce));
    }

    private static void services() {
        if (display != null && power != null) {
            return;
        }
        try {
            Context ctx = (Context) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null);
            if (ctx == null) {
                return;
            }
            DisplayManager dm = ctx.getSystemService(DisplayManager.class);
            if (dm != null) {
                display = dm.getDisplay(0);
            }
            power = ctx.getSystemService(PowerManager.class);
        } catch (Throwable t) {
            XLog.e("app unlock services", t);
        }
    }

    private static boolean screenOn() {
        try {
            if (display == null || display.getState() == Display.STATE_ON) {
                return power == null || power.isInteractive();
            }
            return false;
        } catch (Throwable th) {
            return true;
        }
    }

    private static boolean inController() {
        for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
            if (e.getClassName().contains("KeyguardSecLegacyUnlockAnimationControllerImpl")) {
                return true;
            }
        }
        return false;
    }

    private static void endStock() {
        if (last != null && last.isRunning()) {
            last.cancel();
        }
        last = null;
        zooming = false;
        appAlpha = 1.0f;
        Object[] all;
        synchronized (stock) {
            all = stock.toArray();
            stock.clear();
        }
        for (Object o : all) {
            ValueAnimator a = (ValueAnimator) o;
            if (a.isRunning()) {
                a.end();
            }
        }
    }

    private static void start(final Object ctrl) {
        Object d = Refl.get(ctrl, "animStartDelay");
        long delay = d instanceof Long ? (Long) d : 0L;
        aStart = SystemClock.uptimeMillis();
        aAnchor = 0L;
        aDelay = delay;
        springX = 0.0f;
        springV = 0.0f;
        lastFrameNs = 0L;
        measureLeash(ctrl);
        appAlpha = 0.0f;
        zooming = true;

        ValueAnimator a = ValueAnimator.ofFloat(0.0f, 1.0f);
        a.setDuration(((long) duration) + delay + 3000L);
        a.addUpdateListener(anim -> frame(ctrl, anim));
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                appAlpha = 1.0f;
                zooming = false;
            }
        });
        last = a;
        a.start();
        XLog.i("app unlock zoom from " + startScale + " dur=" + duration + " delay=" + delay + " waking=" + waking);
    }

    private static void frame(Object ctrl, ValueAnimator anim) {
        try {
            long now = SystemClock.uptimeMillis();
            Object leash = Refl.get(ctrl, "curLeash");
            if ((leash instanceof SurfaceControl) && ((SurfaceControl) leash).isValid() && Refl.get(ctrl, "curTransaction") != null) {
                if (aAnchor == 0L) {
                    if (!screenOn() && now - aStart <= READY_FALLBACK_MS) {
                        return;
                    }
                    aAnchor = now;
                    lastFrameNs = System.nanoTime();
                }
                long elapsed = (now - aAnchor) - aDelay;
                long nowNs = System.nanoTime();
                float dt = Math.min(0.033333335f, Math.max(0.0f, (nowNs - lastFrameNs) / 1.0E9f));
                lastFrameNs = nowNs;

                boolean done;
                if (elapsed <= 0L) {
                    springX = 0.0f;
                    done = false;
                } else {
                    float stiffness = Settings.stiffness(duration, dampingRatio);
                    float damping = 2.0f * dampingRatio * (float) Math.sqrt(stiffness);
                    float subDt = dt * 0.25f;
                    for (int step = 0; step < 4; step++) {
                        float accel = (stiffness * (1.0f - springX)) - (damping * springV);
                        springV += accel * subDt;
                        springX += springV * subDt;
                    }
                    done = Math.abs(1.0f - springX) <= 0.001f && Math.abs(springV) <= 0.01f;
                    if (done) {
                        springX = 1.0f;
                    }
                }

                float scale = startScale + ((1.0f - startScale) * springX);
                Refl.set(ctrl, "reqLeashScale", Math.max(0.5f, scale));
                if (elapsed < 0L) {
                    appAlpha = 0.0f;
                } else {
                    float linearAlpha = Math.min(1.0f, elapsed / (duration * 0.48f));
                    float invAlpha = 1.0f - linearAlpha;
                    appAlpha = 1.0f - (invAlpha * invAlpha);
                }
                Object cur = Refl.get(ctrl, "reqLeashAlpha");
                if (!(cur instanceof Float) || ((Float) cur) < appAlpha) {
                    Refl.set(ctrl, "reqLeashAlpha", appAlpha);
                }
                Refl.call(ctrl, "applyTransaction");
                if (done) {
                    anim.cancel();
                }
                return;
            }
            if (now - aStart > GIVE_UP_MS) {
                anim.cancel();
            }
        } catch (Throwable t) {
            XLog.e("app unlock frame", t);
            anim.cancel();
        }
    }

    private static void measureLeash(Object controller) {
        Object w = Refl.get(controller, "curLeashWidth");
        if ((w instanceof Float) && ((Float) w) > 0.0f) {
            return;
        }
        Object surfaces = Refl.get(controller, "surfacesBehind");
        if (!(surfaces instanceof Object[]) || ((Object[]) surfaces).length == 0) {
            return;
        }
        Object task = Refl.get(((Object[]) surfaces)[0], "taskInfo");
        Object config = Refl.get(task, "configuration");
        Object b = Refl.call(Refl.get(config, "windowConfiguration"), "getBounds");
        if (!(b instanceof Rect) || ((Rect) b).isEmpty()) {
            return;
        }
        Rect bounds = (Rect) b;
        Refl.set(controller, "curLeashWidth", (float) bounds.width());
        Refl.set(controller, "curLeashHeight", (float) bounds.height());
    }
}
