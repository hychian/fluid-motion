package dev.flexy.fluidmotion;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceView;
import android.view.View;
import android.view.animation.LinearInterpolator;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 120Hz-ready sub-stepped spring physics engine with GPU hardware layer management
 * and velocity-preserving interruption handling.
 */
public final class SpringSolver {

    public static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int SUBSTEPS = 4;
    private static final long MAX_RUNTIME_NS = 2_200_000_000L;

    private static final WeakHashMap<View, int[]> LAYER_REFS = new WeakHashMap<>();
    private static final WeakHashMap<View, Map<String, ActiveSpring>> ACTIVE_BY_VIEW = new WeakHashMap<>();

    public static boolean isMainThread() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    public static void runOnMain(Runnable task) {
        if (task == null) return;
        if (isMainThread()) {
            task.run();
        } else {
            MAIN.post(task);
        }
    }

    public static Builder on(View view) {
        return on(view, "default");
    }

    public static Builder on(View view, String channel) {
        return new Builder(view, channel == null ? "default" : channel);
    }

    public static void cancel(View view, String channel) {
        if (view == null || !isMainThread()) return;
        Map<String, ActiveSpring> map = ACTIVE_BY_VIEW.get(view);
        if (map == null) return;
        ActiveSpring active = map.remove(channel);
        if (active != null) {
            active.cancel(false);
        }
    }

    public static void cancelAll(View view) {
        if (view == null || !isMainThread()) return;
        Map<String, ActiveSpring> map = ACTIVE_BY_VIEW.remove(view);
        if (map == null) return;
        for (ActiveSpring s : map.values()) {
            s.cancel(false);
        }
    }

    private static void acquireLayer(View v) {
        if (v == null || v instanceof SurfaceView || !v.isAttachedToWindow()) return;
        String name = v.getClass().getName();
        if (name.contains("ComposeView")) return;
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0 || w > 4096 || h > 4096) return;

        int[] state = LAYER_REFS.get(v);
        if (state == null) {
            state = new int[]{v.getLayerType(), 0};
            LAYER_REFS.put(v, state);
        }
        if (state[1] == 0 && state[0] != View.LAYER_TYPE_HARDWARE) {
            try {
                v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            } catch (Throwable ignored) {
                LAYER_REFS.remove(v);
                return;
            }
        }
        state[1]++;
    }

    private static void releaseLayer(View v) {
        if (v == null) return;
        int[] state = LAYER_REFS.get(v);
        if (state == null) return;
        state[1]--;
        if (state[1] <= 0) {
            LAYER_REFS.remove(v);
            try {
                if (v.getLayerType() == View.LAYER_TYPE_HARDWARE) {
                    v.setLayerType(state[0], null);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class ChannelSpec {
        final int prop; // 0=tx, 1=ty, 2=sx, 3=sy, 4=alpha
        boolean hasExplicitFrom;
        float from;
        final float to;
        boolean velocityOverride;
        float initialVelocity;

        ChannelSpec(int prop, boolean hasExplicitFrom, float from, float to) {
            this.prop = prop;
            this.hasExplicitFrom = hasExplicitFrom;
            this.from = from;
            this.to = to;
        }
    }

    public static final class Builder {
        private final View view;
        private final String channel;
        private final ChannelSpec[] specs = new ChannelSpec[5];
        private float stiffness = 300f;
        private float dampingRatio = 0.78f;
        private long delayMs = 0L;
        private boolean useHardwareLayer = true;
        private Runnable onEnd;

        private Builder(View view, String channel) {
            this.view = view;
            this.channel = channel;
        }

        public Builder translationX(float from, float to) {
            specs[0] = new ChannelSpec(0, true, from, to);
            return this;
        }

        public Builder translationXTo(float to) {
            specs[0] = new ChannelSpec(0, false, 0f, to);
            return this;
        }

        public Builder translationY(float from, float to) {
            specs[1] = new ChannelSpec(1, true, from, to);
            return this;
        }

        public Builder translationYTo(float to) {
            specs[1] = new ChannelSpec(1, false, 0f, to);
            return this;
        }

        public Builder scale(float from, float to) {
            specs[2] = new ChannelSpec(2, true, from, to);
            specs[3] = new ChannelSpec(3, true, from, to);
            return this;
        }

        public Builder scaleTo(float to) {
            specs[2] = new ChannelSpec(2, false, 1f, to);
            specs[3] = new ChannelSpec(3, false, 1f, to);
            return this;
        }

        public Builder alpha(float from, float to) {
            specs[4] = new ChannelSpec(4, true, from, to);
            return this;
        }

        public Builder alphaTo(float to) {
            specs[4] = new ChannelSpec(4, false, 1f, to);
            return this;
        }

        public Builder spring(float stiffness, float dampingRatio) {
            this.stiffness = Math.max(40f, Math.min(2000f, stiffness));
            this.dampingRatio = Math.max(0.35f, Math.min(1.5f, dampingRatio));
            return this;
        }

        public Builder velocity(int prop, float vel) {
            if (prop >= 0 && prop < specs.length && specs[prop] != null) {
                specs[prop].velocityOverride = true;
                specs[prop].initialVelocity = vel;
            }
            return this;
        }

        public Builder delay(long delayMs) {
            this.delayMs = Math.max(0L, delayMs);
            return this;
        }

        public Builder hardwareLayer(boolean enabled) {
            this.useHardwareLayer = enabled;
            return this;
        }

        public Builder onEnd(Runnable onEnd) {
            this.onEnd = onEnd;
            return this;
        }

        public void start() {
            if (view == null) return;
            runOnMain(() -> startOnMain());
        }

        private void startOnMain() {
            boolean any = false;
            for (ChannelSpec s : specs) {
                if (s != null) {
                    any = true;
                    break;
                }
            }
            if (!any) return;

            Map<String, ActiveSpring> map = ACTIVE_BY_VIEW.get(view);
            float[] inheritedVel = null;
            if (map != null) {
                ActiveSpring prev = map.remove(channel);
                if (prev != null) {
                    inheritedVel = prev.snapshotVelocities();
                    prev.cancel(false);
                }
            } else {
                map = new HashMap<>(4);
                ACTIVE_BY_VIEW.put(view, map);
            }

            ActiveSpring spring = new ActiveSpring(
                    view, channel, specs, stiffness, dampingRatio,
                    delayMs, useHardwareLayer, inheritedVel, onEnd
            );
            map.put(channel, spring);
            spring.start();
        }
    }

    private static final class ActiveSpring {
        final View view;
        final String channel;
        final float stiffness;
        final float dampingCoeff;
        final long delayNs;
        final boolean useHardwareLayer;
        final Runnable onEnd;

        final boolean[] active = new boolean[5];
        final float[] pos = new float[5];
        final float[] target = new float[5];
        final float[] vel = new float[5];

        ValueAnimator animator;
        long startNs;
        long lastTickNs;
        boolean layerAcquired;
        boolean finished;

        ActiveSpring(
                View view,
                String channel,
                ChannelSpec[] specs,
                float stiffness,
                float dampingRatio,
                long delayMs,
                boolean useHardwareLayer,
                float[] inheritedVel,
                Runnable onEnd
        ) {
            this.view = view;
            this.channel = channel;
            this.stiffness = stiffness;
            this.dampingCoeff = 2f * dampingRatio * (float) Math.sqrt(stiffness);
            this.delayNs = delayMs * 1_000_000L;
            this.useHardwareLayer = useHardwareLayer;
            this.onEnd = onEnd;

            for (int i = 0; i < 5; i++) {
                ChannelSpec spec = specs[i];
                if (spec == null) continue;
                active[i] = true;
                target[i] = spec.to;
                pos[i] = spec.hasExplicitFrom ? spec.from : readProp(view, i);
                if (spec.velocityOverride) {
                    vel[i] = spec.initialVelocity;
                } else if (inheritedVel != null) {
                    vel[i] = inheritedVel[i];
                }
                if (spec.hasExplicitFrom) {
                    writeProp(view, i, pos[i]);
                }
            }
        }

        float[] snapshotVelocities() {
            return new float[]{vel[0], vel[1], vel[2], vel[3], vel[4]};
        }

        void start() {
            startNs = System.nanoTime();
            lastTickNs = 0L;
            if (useHardwareLayer) {
                acquireLayer(view);
                layerAcquired = true;
            }
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(2500L);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> tick());
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    finish(true);
                }

                @Override
                public void onAnimationCancel(Animator animation) {
                    finish(false);
                }
            });
            animator.start();
        }

        private void tick() {
            if (finished) return;
            long now = System.nanoTime();
            if (now - startNs < delayNs) {
                return;
            }
            if (lastTickNs == 0L) {
                lastTickNs = now - 8_333_333L; // ~half 60Hz / 1x 120Hz seed frame
            }
            float totalDt = (now - lastTickNs) * 1e-9f;
            lastTickNs = now;
            if (totalDt <= 0f) totalDt = 0.00833f;
            if (totalDt > 0.0333f) totalDt = 0.0333f;

            float subDt = totalDt / SUBSTEPS;
            for (int step = 0; step < SUBSTEPS; step++) {
                for (int i = 0; i < 5; i++) {
                    if (!active[i]) continue;
                    float disp = pos[i] - target[i];
                    float acc = -stiffness * disp - dampingCoeff * vel[i];
                    vel[i] += acc * subDt;
                    pos[i] += vel[i] * subDt;
                }
            }

            boolean settled = (now - startNs - delayNs) > MAX_RUNTIME_NS;
            if (!settled) {
                settled = true;
                for (int i = 0; i < 5; i++) {
                    if (!active[i]) continue;
                    float posTol = (i <= 1) ? 0.35f : 0.0018f;
                    float velTol = (i <= 1) ? 8.0f : 0.03f;
                    if (Math.abs(pos[i] - target[i]) > posTol || Math.abs(vel[i]) > velTol) {
                        settled = false;
                        break;
                    }
                }
            }

            if (settled) {
                for (int i = 0; i < 5; i++) {
                    if (active[i]) writeProp(view, i, target[i]);
                }
                finish(true);
                if (animator != null && animator.isRunning()) {
                    animator.cancel();
                }
                return;
            }

            for (int i = 0; i < 5; i++) {
                if (active[i]) {
                    writeProp(view, i, pos[i]);
                }
            }
        }

        void cancel(boolean snapToTarget) {
            finish(snapToTarget);
            if (animator != null && animator.isRunning()) {
                animator.cancel();
            }
        }

        private void finish(boolean snapAndRunCallback) {
            if (finished) return;
            finished = true;
            if (snapAndRunCallback) {
                for (int i = 0; i < 5; i++) {
                    if (active[i]) {
                        writeProp(view, i, target[i]);
                    }
                }
            }
            Map<String, ActiveSpring> map = ACTIVE_BY_VIEW.get(view);
            if (map != null && map.get(channel) == this) {
                map.remove(channel);
                if (map.isEmpty()) ACTIVE_BY_VIEW.remove(view);
            }
            if (layerAcquired) {
                layerAcquired = false;
                releaseLayer(view);
            }
            if (snapAndRunCallback && onEnd != null) {
                try {
                    onEnd.run();
                } catch (Throwable ignored) {
                }
            }
        }

        private static float readProp(View v, int prop) {
            switch (prop) {
                case 0: return v.getTranslationX();
                case 1: return v.getTranslationY();
                case 2: return v.getScaleX();
                case 3: return v.getScaleY();
                case 4: return v.getAlpha();
                default: return 0f;
            }
        }

        private static void writeProp(View v, int prop, float value) {
            switch (prop) {
                case 0: v.setTranslationX(value); break;
                case 1: v.setTranslationY(value); break;
                case 2: v.setScaleX(value); break;
                case 3: v.setScaleY(value); break;
                case 4: v.setAlpha(Math.max(0f, Math.min(1f, value))); break;
            }
        }
    }
}
