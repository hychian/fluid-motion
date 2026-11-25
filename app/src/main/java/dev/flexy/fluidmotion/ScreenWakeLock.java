package dev.flexy.fluidmotion;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.util.ArrayList;
import java.util.List;

final class ScreenWakeLock implements Choreographer.FrameCallback {
    private static final String TOUCH_ANIMATOR = "com.android.systemui.keyguard.animator.KeyguardTouchAnimator";
    private static final String SCREEN_ON_CTRL = "com.android.systemui.keyguard.animator.ScreenOnAffordanceViewController";
    private static final String SCREEN_ON_FLOW = "com.android.systemui.keyguard.animator.ScreenOnAffordanceViewController$1$1";
    private static final String SCREEN_OFF_CTRL = "com.android.systemui.statusbar.phone.UnlockedScreenOffAnimationController";
    private static final String KEYGUARD_MEDIATOR = "com.android.systemui.keyguard.KeyguardViewMediator";
    private static final String SEC_LIFECYCLE = "com.android.systemui.keyguard.SecLifecycle";
    private static final String SECURITY_CONTAINER_CTRL = "com.android.keyguard.KeyguardSecSecurityContainerController";

    // Order of lockscreen views in KeyguardTouchAnimator:
    // 7=LockIcon, 1=Clock/FaceWidget, 14=Complication, 12=NowBar, 2=Notifications, 6=Indication, 4=LeftShortcut, 5=RightShortcut
    private static final int[] WAKE_VIEW_ORDER = {7, 1, 14, 12, 2, 6, 4, 5};
    private static final ScreenWakeLock INSTANCE = new ScreenWakeLock();

    private Object touchAnimator;
    private Object screenOnController;
    private boolean wakeEnabled = Settings.DEF_WAKE_ENABLED;
    private int wakeDuration = Settings.DEF_WAKE_DURATION;
    private float wakeDampingRatio = Settings.dampingRatio(Settings.DEF_WAKE_BOUNCE);
    private float wakeStartScale = Settings.DEF_WAKE_SCALE / 100.0f;
    private float wakeDropDp = Settings.DEF_WAKE_DROP;
    private long wakeStaggerNs = Settings.DEF_WAKE_STAGGER * 1000000L;

    private boolean lockEnabled = Settings.DEF_LOCK_ENABLED;
    private int lockDuration = Settings.DEF_LOCK_DURATION;
    private float lockTargetScale = Settings.DEF_LOCK_SCALE / 100.0f;
    private boolean bouncerEnabled = Settings.DEF_BOUNCER_ENABLED;

    private final List<WakeItem> wakeItems = new ArrayList<>();
    private boolean wakeRunning;
    private long wakeStartNs;
    private long wakeLastNs;
    private float wakeStiffness = 220.0f;
    private float wakeDamping = 20.0f;
    private long lastWakeTriggerMs;

    private ValueAnimator lockAnimator;
    private final List<View> lockAnimatedViews = new ArrayList<>();

    private static final class WakeItem {
        View view;
        float x;
        float v;
        long delayNs;
        int origLayerType = View.LAYER_TYPE_NONE;
        boolean layerSwapped;
    }

    static void install(ClassLoader cl) {
        int n = 0;

        n += Refl.hookConstructors(cl, TOUCH_ANIMATOR, SafeHook.after("wake touch animator", p -> {
            if (p.thisObject != null) {
                INSTANCE.touchAnimator = p.thisObject;
            }
        }));

        n += Refl.hookConstructors(cl, SCREEN_ON_CTRL, SafeHook.after("wake controller", p -> {
            if (p.thisObject != null) {
                INSTANCE.screenOnController = p.thisObject;
                if (p.args.length > 0 && p.args[0] != null) {
                    INSTANCE.touchAnimator = p.args[0];
                }
            }
        }));

        n += Refl.hookAll(cl, TOUCH_ANIMATOR, "reset", SafeHook.after("wake reset", p -> {
            if (p.thisObject != null) {
                INSTANCE.touchAnimator = p.thisObject;
            }
            boolean prepareWake = p.args.length > 0 && Boolean.TRUE.equals(p.args[0]);
            SpringSolver.runOnMain(() -> {
                if (prepareWake) {
                    INSTANCE.loadSettings();
                    if (INSTANCE.wakeEnabled) {
                        INSTANCE.preparePreWakeState();
                    }
                } else {
                    INSTANCE.stopWake(true);
                }
            });
        }));

        n += Refl.hookAll(cl, SCREEN_ON_FLOW, "emit", SafeHook.after("wake screen_on emit", p -> {
            if (p.args.length == 0 || p.args[0] == null) {
                return;
            }
            if (!"SCREEN_ON".equals(String.valueOf(p.args[0]))) {
                return;
            }
            SpringSolver.runOnMain(() -> {
                INSTANCE.loadSettings();
                if (!INSTANCE.wakeEnabled) {
                    return;
                }
                INSTANCE.lastWakeTriggerMs = SystemClock.uptimeMillis();
                INSTANCE.cancelStockScreenOnSprings();
                INSTANCE.startIosWake();
            });
        }));

        n += Refl.hookAll(cl, SEC_LIFECYCLE, "setLifecycle", SafeHook.after("wake lifecycle fallback", p -> {
            if (p.thisObject == null || !p.thisObject.getClass().getName().endsWith(".ScreenLifecycle")) {
                return;
            }
            if (p.args.length == 0 || !Integer.valueOf(2).equals(p.args[0])) {
                return;
            }
            SpringSolver.MAIN.postDelayed(() -> {
                INSTANCE.loadSettings();
                if (!INSTANCE.wakeEnabled || INSTANCE.wakeRunning) {
                    return;
                }
                if (SystemClock.uptimeMillis() - INSTANCE.lastWakeTriggerMs < 500L) {
                    return;
                }
                if (INSTANCE.isKeyguardShowing()) {
                    INSTANCE.lastWakeTriggerMs = SystemClock.uptimeMillis();
                    INSTANCE.preparePreWakeState();
                    INSTANCE.startIosWake();
                }
            }, 24L);
        }));

        n += Refl.hookAll(cl, SCREEN_OFF_CTRL, "onStartedWakingUp", SafeHook.after("lock cancel on wake", p ->
                SpringSolver.runOnMain(() -> INSTANCE.stopLock(true))));

        n += Refl.hookAll(cl, SCREEN_OFF_CTRL, "startAnimation", SafeHook.after("lock screen off", p -> {
            if (!Boolean.TRUE.equals(p.getResult())) {
                return;
            }
            final Object ctrl = p.thisObject;
            SpringSolver.runOnMain(() -> {
                INSTANCE.loadSettings();
                if (INSTANCE.lockEnabled) {
                    INSTANCE.startIosScreenOff(ctrl);
                }
            });
        }));

        n += Refl.hookAll(cl, SCREEN_OFF_CTRL, "animateInKeyguard", SafeHook.after("lock keyguard animate in", p -> {
            if (p.args.length == 0 || !(p.args[0] instanceof View)) {
                return;
            }
            final View target = (View) p.args[0];
            SpringSolver.runOnMain(() -> {
                INSTANCE.loadSettings();
                if (INSTANCE.lockEnabled) {
                    INSTANCE.animateInKeyguardSpring(target);
                }
            });
        }));

        n += Refl.hookAll(cl, KEYGUARD_MEDIATOR, "onStartedGoingToSleep", SafeHook.after("lock going to sleep", p ->
                SpringSolver.runOnMain(() -> {
                    INSTANCE.loadSettings();
                    if (INSTANCE.lockEnabled) {
                        INSTANCE.animateKeyguardElementsSleep();
                    }
                })));

        n += Refl.hookAll(cl, SECURITY_CONTAINER_CTRL, "startAppearAnimation", SafeHook.after("bouncer appear spring", p -> {
            Object vObj = Refl.get(p.thisObject, "mView");
            if (vObj instanceof View) {
                final View bouncerView = (View) vObj;
                SpringSolver.runOnMain(() -> {
                    INSTANCE.loadSettings();
                    if (INSTANCE.bouncerEnabled) {
                        INSTANCE.animateBouncerAppear(bouncerView);
                    }
                });
            }
        }));

        XLog.i("wake/lock hooks: " + n);
    }

    private void loadSettings() {
        try {
            RemoteSettings.watch();
            Bundle s = RemoteSettings.get();
            this.wakeEnabled = s.getBoolean(Settings.WAKE_ENABLED, Settings.DEF_WAKE_ENABLED);
            this.wakeDuration = Math.max(120, s.getInt(Settings.WAKE_DURATION, Settings.DEF_WAKE_DURATION));
            int bounce = s.getInt(Settings.WAKE_BOUNCE, Settings.DEF_WAKE_BOUNCE);
            this.wakeDampingRatio = Math.max(0.50f, Settings.dampingRatio(bounce));
            this.wakeStiffness = Settings.stiffness(this.wakeDuration, this.wakeDampingRatio);
            this.wakeDamping = 2.0f * this.wakeDampingRatio * (float) Math.sqrt(this.wakeStiffness);
            this.wakeStartScale = s.getInt(Settings.WAKE_SCALE, Settings.DEF_WAKE_SCALE) / 100.0f;
            this.wakeDropDp = s.getInt(Settings.WAKE_DROP, Settings.DEF_WAKE_DROP);
            this.wakeStaggerNs = s.getInt(Settings.WAKE_STAGGER, Settings.DEF_WAKE_STAGGER) * 1000000L;

            this.lockEnabled = s.getBoolean(Settings.LOCK_ENABLED, Settings.DEF_LOCK_ENABLED);
            this.lockDuration = Math.max(120, s.getInt(Settings.LOCK_DURATION, Settings.DEF_LOCK_DURATION));
            this.lockTargetScale = s.getInt(Settings.LOCK_SCALE, Settings.DEF_LOCK_SCALE) / 100.0f;
            this.bouncerEnabled = s.getBoolean(Settings.BOUNCER_ENABLED, Settings.DEF_BOUNCER_ENABLED);
        } catch (Throwable t) {
            XLog.e("wake/lock settings", t);
        }
    }

    private boolean isKeyguardShowing() {
        try {
            List<View> views = collectKeyguardViews();
            if (views.isEmpty()) return false;
            KeyguardManager km = views.get(0).getContext().getSystemService(KeyguardManager.class);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private List<View> collectKeyguardViews() {
        List<View> out = new ArrayList<>();
        Object ta = this.touchAnimator;
        if (ta == null) {
            return out;
        }
        for (int id : WAKE_VIEW_ORDER) {
            try {
                Object has = Refl.call(ta, "hasView$frameworks__base__packages__SystemUI__android_common__SystemUI_core", id);
                if (Boolean.TRUE.equals(has)) {
                    Object vObj = Refl.call(ta, "getView$frameworks__base__packages__SystemUI__android_common__SystemUI_core", id);
                    if (vObj instanceof View) {
                        View v = (View) vObj;
                        if (v.getVisibility() == View.VISIBLE) {
                            out.add(v);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private void preparePreWakeState() {
        stopLock(true);
        List<View> views = collectKeyguardViews();
        for (View v : views) {
            v.setScaleX(this.wakeStartScale);
            v.setScaleY(this.wakeStartScale);
            v.setAlpha(0.0f);
            float dp = v.getResources().getDisplayMetrics().density;
            v.setTranslationY(this.wakeDropDp * dp);
        }
    }

    private void cancelStockScreenOnSprings() {
        Object ctrl = this.screenOnController;
        if (ctrl == null) {
            return;
        }
        try {
            Object list = Refl.get(ctrl, "screenOnSpringAnimationList");
            if (list instanceof List) {
                for (Object anim : new ArrayList<>((List<?>) list)) {
                    Refl.call(anim, "cancel");
                }
                ((List<?>) list).clear();
            }
            Refl.set(ctrl, "animFinished", true);
        } catch (Throwable ignored) {
        }
    }

    private void startIosWake() {
        stopLock(true);
        stopWake(false);
        List<View> views = collectKeyguardViews();
        if (views.isEmpty()) {
            return;
        }
        if (this.touchAnimator != null) {
            Object pivotCtrl = Refl.get(this.touchAnimator, "pivotViewController");
            Refl.call(pivotCtrl, "setChildViewPivot$frameworks__base__packages__SystemUI__android_common__SystemUI_core");
        }
        for (int i = 0; i < views.size(); i++) {
            View v = views.get(i);
            WakeItem item = new WakeItem();
            item.view = v;
            item.x = 0.0f;
            item.v = 0.0f;
            item.delayNs = Math.min(240000000L, i * this.wakeStaggerNs);
            if (v.isAttachedToWindow() && v.getWidth() > 0 && v.getHeight() > 0
                    && v.getWidth() <= 4096 && v.getHeight() <= 4096) {
                item.origLayerType = v.getLayerType();
                if (item.origLayerType != View.LAYER_TYPE_HARDWARE) {
                    try {
                        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                        item.layerSwapped = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
            this.wakeItems.add(item);
            applyWake(item);
        }
        this.wakeStartNs = System.nanoTime();
        this.wakeLastNs = this.wakeStartNs;
        this.wakeRunning = true;
        Choreographer.getInstance().postFrameCallback(this);
        XLog.i("wake iOS anim: " + this.wakeItems.size() + " views");
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!this.wakeRunning) {
            return;
        }
        try {
            long now = System.nanoTime();
            float dt = Math.min(0.033333335f, Math.max(0.001f, (now - this.wakeLastNs) / 1.0E9f));
            float subDt = dt * 0.25f;
            this.wakeLastNs = now;
            boolean moving = false;
            for (WakeItem item : this.wakeItems) {
                if (now - this.wakeStartNs >= item.delayNs) {
                    for (int step = 0; step < 4; step++) {
                        float a = (this.wakeStiffness * (1.0f - item.x)) - (this.wakeDamping * item.v);
                        item.v += a * subDt;
                        item.x += item.v * subDt;
                    }
                }
                if (Math.abs(1.0f - item.x) > 0.001f || Math.abs(item.v) > 0.01f) {
                    moving = true;
                }
                applyWake(item);
            }
            if (moving && (now - this.wakeStartNs) < 1800000000L) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                stopWake(true);
                notifyWakeFinished();
            }
        } catch (Throwable t) {
            XLog.e("wake frame", t);
            stopWake(true);
        }
    }

    private void applyWake(WakeItem item) {
        View v = item.view;
        float p = item.x;
        float scale = this.wakeStartScale + ((1.0f - this.wakeStartScale) * p);
        float dp = v.getResources().getDisplayMetrics().density;
        v.setScaleX(scale);
        v.setScaleY(scale);
        v.setTranslationY(this.wakeDropDp * dp * (1.0f - p));
        v.setAlpha(Math.max(0.0f, Math.min(1.0f, p * 1.45f)));
    }

    private void stopWake(boolean restore) {
        this.wakeRunning = false;
        if (restore) {
            for (WakeItem item : this.wakeItems) {
                item.view.setScaleX(1.0f);
                item.view.setScaleY(1.0f);
                item.view.setTranslationY(0.0f);
                item.view.setAlpha(1.0f);
            }
        }
        for (WakeItem item : this.wakeItems) {
            if (item.layerSwapped) {
                try {
                    item.view.setLayerType(item.origLayerType, null);
                } catch (Throwable ignored) {
                }
                item.layerSwapped = false;
            }
        }
        this.wakeItems.clear();
    }

    private void notifyWakeFinished() {
        try {
            if (this.touchAnimator != null) {
                Object cb = Refl.get(this.touchAnimator, "callback");
                if (cb != null) {
                    Refl.call(cb, "onScreenOnOffAnimationEnd");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void animateKeyguardElementsSleep() {
        stopWake(false);
        stopLock(true);
        List<View> views = collectKeyguardViews();
        if (views.isEmpty()) {
            return;
        }
        this.lockAnimatedViews.addAll(views);
        ValueAnimator anim = ValueAnimator.ofFloat(0.0f, 1.0f);
        anim.setDuration(Math.min(260L, this.lockDuration));
        anim.setInterpolator(new PathInterpolator(0.32f, 0.0f, 0.67f, 1.0f));
        anim.addUpdateListener(va -> {
            float f = (Float) va.getAnimatedValue();
            float s = 1.0f - ((1.0f - this.lockTargetScale) * f);
            for (View v : this.lockAnimatedViews) {
                v.setScaleX(s);
                v.setScaleY(s);
                v.setAlpha(Math.max(0.0f, 1.0f - f));
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                for (View v : lockAnimatedViews) {
                    v.setScaleX(1.0f);
                    v.setScaleY(1.0f);
                    v.setAlpha(1.0f);
                }
                lockAnimatedViews.clear();
            }
        });
        this.lockAnimator = anim;
        anim.start();
    }

    private void startIosScreenOff(Object screenOffCtrl) {
        stopLock(true);
        Object scrimObj = Refl.get(screenOffCtrl, "lightRevealScrim");
        if (!(scrimObj instanceof View)) {
            return;
        }
        final View scrim = (View) scrimObj;
        // Animate scrim alpha smoothly (never shrink the scrim root itself, avoiding edge gaps)
        // and gently shrink any visible keyguard elements underneath.
        final List<View> views = collectKeyguardViews();
        this.lockAnimatedViews.addAll(views);
        ValueAnimator anim = ValueAnimator.ofFloat(0.0f, 1.0f);
        anim.setDuration(this.lockDuration);
        anim.setInterpolator(new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f));
        anim.addUpdateListener(va -> {
            float f = (Float) va.getAnimatedValue();
            float s = 1.0f - ((1.0f - this.lockTargetScale) * f);
            for (View v : this.lockAnimatedViews) {
                v.setScaleX(s);
                v.setScaleY(s);
                v.setAlpha(Math.max(0.0f, 1.0f - f));
            }
            if (scrim.getVisibility() == View.VISIBLE && scrim.getAlpha() < 1.0f) {
                scrim.setAlpha(Math.min(1.0f, Math.max(scrim.getAlpha(), f)));
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                for (View v : lockAnimatedViews) {
                    v.setScaleX(1.0f);
                    v.setScaleY(1.0f);
                    v.setAlpha(1.0f);
                }
                lockAnimatedViews.clear();
            }
        });
        this.lockAnimator = anim;
        anim.start();
    }

    private void animateInKeyguardSpring(View view) {
        SpringSolver.on(view, "keyguardIn")
                .scale(this.lockTargetScale, 1.0f)
                .alpha(0.0f, 1.0f)
                .spring(300f, 0.78f)
                .hardwareLayer(true)
                .start();
    }

    private void animateBouncerAppear(View view) {
        float dp = view.getResources().getDisplayMetrics().density;
        view.setPivotX(view.getWidth() > 0 ? view.getWidth() * 0.5f : view.getPivotX());
        view.setPivotY(view.getHeight() > 0 ? view.getHeight() * 0.65f : view.getPivotY());
        SpringSolver.on(view, "bouncer")
                .scale(0.91f, 1.0f)
                .translationY(24f * dp, 0f)
                .alpha(0.0f, 1.0f)
                .spring(360f, 0.78f)
                .hardwareLayer(true)
                .start();
    }

    private void stopLock(boolean restore) {
        if (this.lockAnimator != null && this.lockAnimator.isRunning()) {
            this.lockAnimator.cancel();
        }
        this.lockAnimator = null;
        if (restore) {
            for (View v : this.lockAnimatedViews) {
                v.setScaleX(1.0f);
                v.setScaleY(1.0f);
                v.setAlpha(1.0f);
            }
        }
        this.lockAnimatedViews.clear();
    }
}
