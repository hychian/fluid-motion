package dev.flexy.fluidmotion;

import android.graphics.Matrix;
import android.graphics.Rect;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

final class UnlockFlyIn implements Choreographer.FrameCallback {
    private static final String CELL_LAYOUT = "com.honeyspace.ui.common.CellLayout";
    private static final UnlockFlyIn INSTANCE = new UnlockFlyIn();
    private static final String STUB = "com.android.systemui.shared.system.smartspace.ILauncherUnlockAnimationController$Stub";
    private static boolean hooked;

    private Class<?> cellLayout;
    private long lastNs;
    private boolean running;
    private long startNs;
    private float stiffness = 320.0f;
    private float damping = ((float) Math.sqrt(320.0d)) * 1.3f;
    private float startScale = 1.8f;
    private float anchorY = 0.1f;
    private long staggerNs = 30000000L;
    private long maxDelayNs = 280000000L;
    private float fade = 1.5f;
    private boolean enabled = true;
    private final List<Item> items = new ArrayList<>();
    private final Matrix matrix = new Matrix();

    private static final class Item {
        float ax;
        float ay;
        long delayNs;
        int origLayerType = View.LAYER_TYPE_NONE;
        boolean layerSwapped;
        float v;
        View view;
        float x;
    }

    static void install(ClassLoader cl) {
        Class<?> cell = Refl.findClass(CELL_LAYOUT, cl);
        INSTANCE.cellLayout = cell;
        int n = Refl.hookConstructors(cl, STUB, SafeHook.after("unlock controller", p -> {
            if (p.thisObject != null) {
                hookController(p.thisObject.getClass());
            }
        }));
        Refl.hookAll(cl, "com.android.systemui.shared.system.InteractionJankMonitorWrapper", "begin",
                SafeHook.before("jank begin", p -> {
                    if (p.args.length > 0 && (p.args[0] instanceof View) && !((View) p.args[0]).isAttachedToWindow()) {
                        p.setResult(null);
                    }
                }));
        XLog.i("unlock hooks: stub ctors=" + n + " cellLayout=" + (cell != null));
    }

    private static synchronized void hookController(Class<?> cls) {
        if (hooked) {
            return;
        }
        for (Method m : cls.getDeclaredMethods()) {
            Class<?>[] t = m.getParameterTypes();
            if (t.length == 3 && t[0] == View.class && t[1] == Long.TYPE && t[2] == Long.TYPE) {
                XposedBridge.hookMethod(m, SafeHook.before("unlock animation", p -> {
                    RemoteSettings.watch();
                    INSTANCE.loadSettings();
                    if (INSTANCE.enabled && p.args[0] instanceof View) {
                        View root = (View) p.args[0];
                        p.args[0] = new View(root.getContext());
                        long delayMs = p.args[2] instanceof Long ? (Long) p.args[2] : 0L;
                        INSTANCE.start(root, delayMs);
                    }
                }));
                hooked = true;
                XLog.i("unlock animation hooked: " + cls.getName() + "." + m.getName());
                RemoteSettings.watch();
            }
        }
        if (!hooked) {
            XLog.i("unlock animation method not found in " + cls.getName());
        }
    }

    private int setting(String key, int def) {
        return RemoteSettings.get().getInt(key, def);
    }

    private void loadSettings() {
        try {
            this.enabled = RemoteSettings.get().getBoolean(Settings.UNLOCK_ENABLED, Settings.DEF_ENABLED);
            float zeta = Settings.dampingRatio(setting(Settings.UNLOCK_BOUNCE, Settings.DEF_BOUNCE));
            this.stiffness = Settings.stiffness(setting(Settings.UNLOCK_DURATION, Settings.DEF_DURATION), zeta);
            this.damping = 2.0f * zeta * ((float) Math.sqrt(this.stiffness));
            this.startScale = setting(Settings.UNLOCK_SCALE, Settings.DEF_SCALE) / 100.0f;
            this.anchorY = setting(Settings.UNLOCK_ANCHOR, Settings.DEF_ANCHOR) / 100.0f;
            int stagger = setting(Settings.UNLOCK_STAGGER, Settings.DEF_STAGGER);
            this.staggerNs = ((long) stagger) * 1000000L;
            this.maxDelayNs = (this.staggerNs * 28L) / 3L;
            this.fade = setting(Settings.UNLOCK_FADE, Settings.DEF_FADE) / 100.0f;
        } catch (Throwable t) {
            XLog.e("unlock settings", t);
        }
    }

    private void start(View root, long delayMs) {
        finish();
        root.setAlpha(1.0f);
        root.setScaleX(1.0f);
        root.setScaleY(1.0f);
        collect(root);
        if (this.items.isEmpty()) {
            XLog.i("unlock: nothing to animate");
            return;
        }
        int w = root.getWidth();
        int h = root.getHeight();
        if (w <= 0 || h <= 0) {
            this.items.clear();
            return;
        }
        int[] loc = new int[2];
        int[] rloc = new int[2];
        root.getLocationOnScreen(rloc);
        float ax = rloc[0] + (w / 2.0f);
        float ay = rloc[1] + (h * this.anchorY);
        for (Item it : this.items) {
            it.view.getLocationOnScreen(loc);
            it.ax = ax - loc[0];
            it.ay = ay - loc[1];
            float cy = loc[1] + (it.view.getHeight() / 2.0f);
            float rows = Math.max(0.0f, (cy - ay) / (h * 0.1f));
            it.delayNs = Math.min(this.maxDelayNs, (long) (this.staggerNs * rows));
            it.x = 0.0f;
            it.v = 0.0f;
            if (it.view.isAttachedToWindow() && it.view.getWidth() > 0 && it.view.getHeight() > 0
                    && it.view.getWidth() <= 4096 && it.view.getHeight() <= 4096) {
                it.origLayerType = it.view.getLayerType();
                if (it.origLayerType != View.LAYER_TYPE_HARDWARE) {
                    try {
                        it.view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                        it.layerSwapped = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
            apply(it);
        }
        this.startNs = System.nanoTime() + (Math.max(0L, delayMs) * 1000000L);
        this.lastNs = System.nanoTime();
        this.running = true;
        Choreographer.getInstance().postFrameCallback(this);
        XLog.i("unlock fly-in: " + this.items.size() + " elements");
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!this.running) {
            return;
        }
        try {
            long now = System.nanoTime();
            float dt = Math.min(0.033333335f, Math.max(0.001f, (now - this.lastNs) / 1.0E9f));
            float subDt = dt * 0.25f;
            this.lastNs = now;
            boolean moving = false;
            for (Item it : this.items) {
                if (now - this.startNs >= it.delayNs) {
                    for (int step = 0; step < 4; step++) {
                        float a = (this.stiffness * (1.0f - it.x)) - (this.damping * it.v);
                        it.v += a * subDt;
                        it.x += it.v * subDt;
                    }
                }
                if (Math.abs(1.0f - it.x) > 0.001f || Math.abs(it.v) > 0.01f) {
                    moving = true;
                }
                apply(it);
            }
            if (moving && (now - this.startNs) < 2000000000L) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                finish();
            }
        } catch (Throwable t) {
            XLog.e("unlock frame", t);
            finish();
        }
    }

    private void apply(Item it) {
        View v = it.view;
        float p = it.x;
        float inv = 1.0f - p;
        float s = ((this.startScale - 1.0f) * inv) + 1.0f;
        this.matrix.setScale(s, s, it.ax, it.ay);
        v.setAnimationMatrix(this.matrix);
        v.setTransitionAlpha(Math.max(0.0f, Math.min(1.0f, this.fade * p)));
    }

    private void finish() {
        this.running = false;
        for (Item it : this.items) {
            it.view.setAnimationMatrix(null);
            it.view.setTransitionAlpha(1.0f);
            if (it.layerSwapped) {
                try {
                    it.view.setLayerType(it.origLayerType, null);
                } catch (Throwable ignored) {
                }
                it.layerSwapped = false;
            }
        }
        this.items.clear();
    }

    private void collect(View root) {
        this.items.clear();
        List<ViewGroup> cells = new ArrayList<>();
        List<View> extras = new ArrayList<>();
        findCells(root, cells, extras);
        Rect r = new Rect();
        for (View e : extras) {
            if (e.isShown() && e.getWidth() != 0 && e.getGlobalVisibleRect(r)) {
                Item item = new Item();
                item.view = e;
                this.items.add(item);
            }
        }
        for (ViewGroup cell : cells) {
            if (cell.isShown() && cell.getGlobalVisibleRect(r)) {
                for (int i = 0; i < cell.getChildCount(); i++) {
                    View c = cell.getChildAt(i);
                    if (c.getVisibility() == View.VISIBLE && c.getWidth() != 0 && c.getGlobalVisibleRect(r)) {
                        Item item = new Item();
                        item.view = c;
                        this.items.add(item);
                    }
                }
            }
        }
    }

    private void findCells(View v, List<ViewGroup> out, List<View> extras) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        if (this.cellLayout != null && this.cellLayout.isInstance(v)) {
            out.add((ViewGroup) v);
            return;
        }
        String name = v.getClass().getName();
        if (name.endsWith(".QSBContainer") || name.endsWith(".PageIndicatorView") || name.contains("TaskbarView")) {
            extras.add(v);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                findCells(g.getChildAt(i), out, extras);
            }
        }
    }
}
