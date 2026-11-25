package dev.flexy.fluidmotion;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import java.util.WeakHashMap;

/**
 * Additional One UI 8.5 SystemUI animations:
 *  - Volume panel iOS spring slide/scale + seekbar spring polish
 *  - Heads-Up & Notification row arrival/expand springs
 *  - Predictive Back pill iOS spring tuning
 *  - QS tile tactile press/release bounce (when QSTileViewImpl is used)
 */
final class SystemUiEffects {

    private static final String VOL_WINDOW = "com.android.systemui.volume.view.standard.VolumePanelWindow";
    private static final String VOL_SUB_WINDOW = "com.android.systemui.volume.view.subscreen.full.SubFullLayoutVolumePanelWindow";
    private static final String VOL_MOTION = "com.android.systemui.volume.view.VolumePanelMotion";
    private static final String NOTIF_ROW = "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow";
    private static final String BACK_CTRL = "com.android.systemui.navigationbar.gestural.BackPanelController";
    private static final String QS_TILE = "com.android.systemui.qs.tileimpl.QSTileViewImpl";

    private static volatile boolean volumeEnabled = Settings.DEF_VOLUME_ENABLED;
    private static volatile boolean notifCardEnabled = Settings.DEF_NOTIF_CARD_ENABLED;
    private static volatile boolean backEnabled = Settings.DEF_BACK_GESTURE_ENABLED;
    private static volatile boolean qsTileEnabled = Settings.DEF_QS_TILE_BOUNCE_ENABLED;

    private static final WeakHashMap<View, Long> LAST_VOL_ANIM = new WeakHashMap<>();

    private SystemUiEffects() {
    }

    static void install(ClassLoader cl) {
        int n = 0;

        // 1. Volume panel entrance spring
        SafeHook volStart = SafeHook.after("volume panel spring", p -> {
            loadSettings();
            if (!volumeEnabled || p.thisObject == null) return;
            Object pv = Refl.get(p.thisObject, "panelView");
            if (!(pv instanceof View)) return;
            View panel = (View) pv;
            Long prev = LAST_VOL_ANIM.get(panel);
            long now = System.currentTimeMillis();
            if (prev != null && now - prev < 180L) return;
            LAST_VOL_ANIM.put(panel, now);

            panel.setAlpha(0f);
            panel.post(() -> {
                if (!panel.isAttachedToWindow()) return;
                float dp = panel.getResources().getDisplayMetrics().density;
                int screenW = panel.getResources().getDisplayMetrics().widthPixels;
                int[] loc = new int[2];
                panel.getLocationOnScreen(loc);
                float centerX = loc[0] + panel.getWidth() * 0.5f;
                float slideX = (centerX >= screenW * 0.5f ? 28f : -28f) * dp;

                panel.setPivotX(panel.getWidth() * (centerX >= screenW * 0.5f ? 0.85f : 0.15f));
                panel.setPivotY(panel.getHeight() * 0.5f);
                SpringSolver.on(panel, "volume")
                        .translationX(slideX, 0f)
                        .scale(0.88f, 1.0f)
                        .alpha(0f, 1.0f)
                        .spring(420f, 0.76f)
                        .hardwareLayer(true)
                        .start();
            });
        });
        n += Refl.hookAll(cl, VOL_WINDOW, "onStart", volStart);
        n += Refl.hookAll(cl, VOL_SUB_WINDOW, "onStart", volStart);

        // Tune Samsung's VolumePanelMotion seekbar spring (touch down/up)
        n += Refl.hookAll(cl, VOL_MOTION, "getSeekBarTouchUpAnimation", SafeHook.after("volume seekbar spring", p -> {
            loadSettings();
            if (!volumeEnabled) return;
            tuneSpringAnim(p.getResult(), 520f, 0.65f);
        }));

        // 2. Notification / Heads-up row entrance & gesture expand spring
        n += Refl.hookAll(cl, NOTIF_ROW, "performAddAnimation", SafeHook.after("notif row add", p -> {
            loadSettings();
            if (!notifCardEnabled || !(p.thisObject instanceof View)) return;
            View row = (View) p.thisObject;
            if (row.getAnimationMatrix() != null) return; // Don't collide with ShadeFlyIn

            SpringSolver.runOnMain(() -> {
                if (!row.isAttachedToWindow()) return;
                float dp = row.getResources().getDisplayMetrics().density;
                boolean isHeadsUp = false;
                try {
                    Object hu = Refl.call(row, "isHeadsUpState");
                    if (Boolean.TRUE.equals(hu)) isHeadsUp = true;
                } catch (Throwable ignored) {
                }
                float drop = (isHeadsUp ? -22f : 14f) * dp;
                float startScale = isHeadsUp ? 0.92f : 0.95f;
                row.setPivotX(row.getWidth() > 0 ? row.getWidth() * 0.5f : 0f);
                row.setPivotY(row.getHeight() > 0 ? row.getHeight() * 0.5f : 0f);
                SpringSolver.on(row, "notifAdd")
                        .translationY(drop, 0f)
                        .scale(startScale, 1.0f)
                        .spring(isHeadsUp ? 400f : 350f, 0.76f)
                        .hardwareLayer(true)
                        .start();
            });
        }));

        n += Refl.hookAll(cl, NOTIF_ROW, "onExpandedByGesture", SafeHook.after("notif expand spring", p -> {
            loadSettings();
            if (!notifCardEnabled || !(p.thisObject instanceof View)) return;
            View row = (View) p.thisObject;
            SpringSolver.runOnMain(() -> {
                if (!row.isAttachedToWindow()) return;
                row.setPivotX(row.getWidth() > 0 ? row.getWidth() * 0.5f : 0f);
                row.setPivotY(row.getHeight() > 0 ? row.getHeight() * 0.35f : 0f);
                SpringSolver.on(row, "notifExpand")
                        .scale(0.975f, 1.0f)
                        .spring(460f, 0.70f)
                        .hardwareLayer(true)
                        .start();
            });
        }));

        // 3. Predictive Back Panel iOS spring tuning
        n += Refl.hookAll(cl, BACK_CTRL, "updateActiveIndicatorSpringParams", SafeHook.before("back gesture spring", p -> {
            loadSettings();
            if (!backEnabled || p.args.length < 2) return;
            if (p.args[0] instanceof Float && p.args[1] instanceof Float) {
                float k = (Float) p.args[0];
                float d = (Float) p.args[1];
                p.args[0] = Math.max(120f, Math.min(1800f, k * 1.25f));
                p.args[1] = Math.max(0.56f, Math.min(0.95f, d * 0.84f));
            }
        }));

        // 4. QSTileViewImpl tactile press/release bounce (when classic views are active)
        n += Refl.hookAll(cl, QS_TILE, "onTouchEvent", SafeHook.after("qs tile touch", p -> {
            loadSettings();
            if (!qsTileEnabled || !(p.thisObject instanceof View) || p.args.length == 0 || !(p.args[0] instanceof MotionEvent)) {
                return;
            }
            View tile = (View) p.thisObject;
            MotionEvent ev = (MotionEvent) p.args[0];
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                tile.setPivotX(tile.getWidth() * 0.5f);
                tile.setPivotY(tile.getHeight() * 0.5f);
                SpringSolver.on(tile, "qsPress")
                        .scaleTo(0.93f)
                        .spring(580f, 0.82f)
                        .hardwareLayer(true)
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                tile.setPivotX(tile.getWidth() * 0.5f);
                tile.setPivotY(tile.getHeight() * 0.5f);
                SpringSolver.on(tile, "qsPress")
                        .scaleTo(1.0f)
                        .spring(480f, 0.64f)
                        .hardwareLayer(true)
                        .start();
            }
        }));

        XLog.i("systemui effects hooks: " + n);
    }

    private static void loadSettings() {
        try {
            RemoteSettings.watch();
            Bundle s = RemoteSettings.get();
            volumeEnabled = s.getBoolean(Settings.VOLUME_ENABLED, Settings.DEF_VOLUME_ENABLED);
            notifCardEnabled = s.getBoolean(Settings.NOTIF_CARD_ENABLED, Settings.DEF_NOTIF_CARD_ENABLED);
            backEnabled = s.getBoolean(Settings.BACK_GESTURE_ENABLED, Settings.DEF_BACK_GESTURE_ENABLED);
            qsTileEnabled = s.getBoolean(Settings.QS_TILE_BOUNCE_ENABLED, Settings.DEF_QS_TILE_BOUNCE_ENABLED);
        } catch (Throwable ignored) {
        }
    }

    private static void tuneSpringAnim(Object springAnim, float stiffness, float damping) {
        if (springAnim == null) return;
        try {
            Object force = Refl.call(springAnim, "getSpring");
            if (force != null) {
                Refl.call(force, "setStiffness", stiffness);
                Refl.call(force, "setDampingRatio", damping);
            }
        } catch (Throwable ignored) {
        }
    }
}
