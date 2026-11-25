package dev.flexy.fluidmotion;

import android.app.KeyguardManager;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.os.Bundle;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ShadeFlyIn implements Choreographer.FrameCallback {
    private static final String BINDER = "com.android.systemui.blur.ui.viewbinder.SecPanelWindowBlurBinder";
    private static final String COMPOSE = "androidx.compose.ui.platform.AndroidComposeView";
    private static final String DEPTH = "com.android.systemui.statusbar.NotificationShadeDepthController";
    private static final long HOLD_NS = 1500000000L;
    private static final String PKG = "com.android.systemui";
    private static final float ROW_SHRINK = 0.06f;
    private static final String SPLIT = "com.android.systemui.shade.SecPanelSplitHelper";
    private static final long WAIT_NS = 1200000000L;
    private static final Set<String> ELEMENTS = Set.of("OnClick", "OnLongClick", "SetProgress", "ToggleableState", "Selected", "Text");
    private static final ShadeFlyIn INSTANCE = new ShadeFlyIn();

    private Class<?> composeClass;
    private boolean introDone;
    private float lastFraction;
    private long lastNs;
    private ViewTreeObserver observer;
    private boolean open;
    private boolean posted;
    private boolean qsRunning;
    private long qsSettledNs;
    private boolean qsSide;
    private boolean qsSideNext;
    private long qsStartNs;
    private float qsTarget;
    private View qsView;
    private long qsWaitUntil;
    private boolean qsWanted;
    private boolean rowsRunning;
    private long rowsSettledNs;
    private boolean rowsSide;
    private boolean rowsSideNext;
    private long rowsStartNs;
    private float rowsTarget;
    private float rowsTop;
    private long rowsWaitUntil;
    private boolean rowsWanted;
    private Object splitHelper;
    private ViewGroup stack;
    private View windowRoot;

    private float stiffness = 320.0f;
    private float damping = ((float) Math.sqrt(320.0d)) * 1.3f;
    private float startScale = 0.92f;
    private float dropDp = 36.0f;
    private long staggerNs = 30000000L;
    private long maxDelayNs = 280000000L;
    private float fade = 1.5f;
    private boolean qsEnabled = true;
    private boolean notifEnabled = true;
    private boolean tabletSideEnabled = true;

    private final List<Piece> pieces = new ArrayList<>();
    private final RenderNode content = new RenderNode("FluidMotionQs");
    private final RenderNode rest = new RenderNode("FluidMotionQsRest");
    private final List<Row> rows = new ArrayList<>();
    private final Matrix matrix = new Matrix();
    private final Rect rect = new Rect();
    private final float[] xv = new float[2];
    private final ViewTreeObserver.OnPreDrawListener rowsPreDraw = () -> {
        try {
            ViewGroup g = this.stack;
            long now = System.nanoTime();
            if (!this.rowsRunning || g == null || this.rowsTarget != 1.0f) {
                return true;
            }
            if ((this.lastFraction < 0.999f || now - this.rowsStartNs < 350000000L) && now - this.rowsStartNs < 1500000000L) {
                addNewRows(g, 0.0f, now - this.rowsStartNs);
            }
        } catch (Throwable t) {
            XLog.e("rows pre-draw", t);
        }
        return true;
    };

    private static final class Piece {
        long delayNs;
        final RenderNode node = new RenderNode("FluidMotionPiece");
        final Rect r = new Rect();
        float v;
        float x;
    }

    private static final class Row {
        long delayNs;
        boolean late;
        boolean layerSwapped;
        int origLayerType = View.LAYER_TYPE_NONE;
        float v;
        View view;
        float x;
    }

    static void install(ClassLoader cl) {
        INSTANCE.composeClass = Refl.findClass(COMPOSE, cl);
        Refl.hookConstructors(cl, SPLIT, SafeHook.after("shade split helper", p -> {
            if (p.thisObject != null) {
                INSTANCE.splitHelper = p.thisObject;
            }
        }));
        int n = Refl.hookAll(cl, SPLIT, "onPanelExpansionChanged", SafeHook.before("shade expansion", p -> {
            INSTANCE.splitHelper = p.thisObject;
            if (p.args.length > 0) {
                INSTANCE.onExpansion(p.args[0]);
            }
        }));
        n += Refl.hookAll(cl, SPLIT, "updateState", SafeHook.after("shade split state", p -> {
            INSTANCE.splitHelper = p.thisObject;
            INSTANCE.onSplitStateChange();
        }));
        n += Refl.hookAll(cl, SPLIT, "updateTransitionVisibility", SafeHook.after("shade transition vis", p -> {
            INSTANCE.splitHelper = p.thisObject;
            INSTANCE.onSplitStateChange();
        }));
        if (n == 0) {
            n += Refl.hookAll(cl, DEPTH, "onPanelExpansionChanged", SafeHook.before("shade expansion depth", p -> {
                if (p.args.length > 0) {
                    INSTANCE.onExpansion(p.args[0]);
                }
            }));
        }
        n += Refl.hookConstructors(cl, BINDER, SafeHook.after("shade window", p -> {
            if (p.args.length > 0 && (p.args[0] instanceof View)) {
                INSTANCE.windowRoot = (View) p.args[0];
            }
        }));
        if (INSTANCE.composeClass != null) {
            n += Refl.hookAll(INSTANCE.composeClass, "dispatchDraw", SafeHook.before("qs fly-in draw", p -> {
                if (p.thisObject != INSTANCE.qsView || !INSTANCE.qsRunning || p.args.length == 0 || !(p.args[0] instanceof Canvas)) {
                    return;
                }
                Canvas c = (Canvas) p.args[0];
                if (c.isHardwareAccelerated() && INSTANCE.drawPieces((View) p.thisObject, c, p.method)) {
                    p.setResult(null);
                }
            }));
        }
        XLog.i("shade fly-in hooks: " + n);
    }

    private void onSplitStateChange() {
        if (!this.open && this.lastFraction <= 0.01f) {
            return;
        }
        this.open = true;
        this.lastNs = System.nanoTime();
        post();
    }

    private void onExpansion(Object event) {
        Object f = Refl.get(event, "fraction");
        if (!(f instanceof Float)) {
            return;
        }
        float fraction = (Float) f;
        float last = this.lastFraction;
        this.lastFraction = fraction;
        if (fraction <= 0.0f) {
            if (last > 0.0f) {
                this.open = false;
                stopAll();
            }
            return;
        }
        if (last > 0.0f) {
            return;
        }
        RemoteSettings.watch();
        loadSettings();
        stopAll();
        this.open = true;
        this.introDone = false;
        this.qsWanted = false;
        this.rowsWanted = false;
        this.lastNs = System.nanoTime();
        post();
    }

    private int setting(String key, int def) {
        return RemoteSettings.get().getInt(key, def);
    }

    private void loadSettings() {
        try {
            Bundle s = RemoteSettings.get();
            this.qsEnabled = s.getBoolean(Settings.SHADE_QS, Settings.DEF_SHADE_QS);
            this.notifEnabled = s.getBoolean(Settings.SHADE_NOTIF, Settings.DEF_SHADE_NOTIF);
            this.tabletSideEnabled = s.getBoolean(Settings.SHADE_TABLET_SIDE, Settings.DEF_SHADE_TABLET_SIDE);
            float zeta = Settings.dampingRatio(setting(Settings.UNLOCK_BOUNCE, Settings.DEF_BOUNCE));
            this.stiffness = Settings.stiffness(setting(Settings.UNLOCK_DURATION, Settings.DEF_DURATION), zeta);
            this.damping = 2.0f * zeta * ((float) Math.sqrt(this.stiffness));
            this.startScale = setting(Settings.SHADE_SCALE, Settings.DEF_SHADE_SCALE) / 100.0f;
            this.dropDp = setting(Settings.SHADE_DROP, Settings.DEF_SHADE_DROP);
            this.staggerNs = ((long) setting(Settings.UNLOCK_STAGGER, Settings.DEF_STAGGER)) * 1000000L;
            this.maxDelayNs = (this.staggerNs * 28L) / 3L;
            this.fade = setting(Settings.UNLOCK_FADE, Settings.DEF_FADE) / 100.0f;
        } catch (Throwable t) {
            XLog.e("shade settings", t);
        }
    }

    private void post() {
        if (this.posted) {
            return;
        }
        this.posted = true;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        this.posted = false;
        try {
            long now = System.nanoTime();
            float dt = Math.min(0.033333335f, Math.max(0.0f, (now - this.lastNs) / 1.0E9f));
            this.lastNs = now;
            if (this.open) {
                track(now);
            }
            if (this.qsRunning && !stepQs(now, dt)) {
                stopQs();
            }
            if (this.rowsRunning && !stepRows(now, dt)) {
                stopRows();
            }
            if (this.open || this.qsRunning || this.rowsRunning) {
                post();
            }
        } catch (Throwable t) {
            XLog.e("shade frame", t);
            stopAll();
        }
    }

    private void track(long now) {
        boolean qs;
        boolean shade;
        int state = Refl.getInt(this.splitHelper, "currentState", -1);
        boolean sliding = state == 2;
        if (state == 2) {
            int to = Refl.getInt(this.splitHelper, "stateToChange", -1);
            if (to == 0 || to == 1) {
                state = to;
            }
        }
        if (state >= 0) {
            qs = state == 0 || state == 3;
            shade = state == 1 || state == 3;
        } else {
            View v = qsComposeView();
            qs = v != null && visible(v);
            View s = byName("notification_stack_scroller");
            shade = s != null && s.isShown();
        }
        boolean qsWantedNow = qs && this.qsEnabled;
        boolean shadeWantedNow = shade && this.notifEnabled;
        boolean horizontal = sliding && !slidingDown();
        boolean side = horizontal && (this.tabletSideEnabled || !largeScreen());

        if (qsWantedNow != this.qsWanted) {
            this.qsWanted = qsWantedNow;
            if (!qsWantedNow) {
                if (side) {
                    qsOut(now);
                } else {
                    this.qsWaitUntil = 0L;
                    if (this.qsRunning) {
                        stopQs();
                    }
                }
            } else if (side && this.introDone) {
                this.qsSideNext = true;
                if (this.qsRunning) {
                    qsBack(now);
                } else {
                    this.qsWaitUntil = now + WAIT_NS;
                }
            } else if (horizontal && this.introDone) {
                this.qsWaitUntil = 0L;
            } else {
                if (!side && this.qsRunning) {
                    stopQs();
                }
                this.qsSideNext = false;
                this.qsWaitUntil = now + WAIT_NS;
            }
        }

        if (shadeWantedNow != this.rowsWanted) {
            this.rowsWanted = shadeWantedNow;
            if (!shadeWantedNow) {
                if (side) {
                    rowsOut(now);
                } else {
                    this.rowsWaitUntil = 0L;
                    if (this.rowsRunning) {
                        stopRows();
                    }
                }
            } else if (side && this.introDone) {
                this.rowsSideNext = true;
                if (this.rowsRunning) {
                    rowsBack(now);
                } else {
                    this.rowsWaitUntil = now + WAIT_NS;
                }
            } else if (horizontal && this.introDone) {
                this.rowsWaitUntil = 0L;
            } else {
                if (!side && this.rowsRunning) {
                    stopRows();
                }
                this.rowsSideNext = false;
                this.rowsWaitUntil = now + WAIT_NS;
            }
        }

        if ((qsWantedNow || shadeWantedNow) && this.qsWaitUntil == 0L && this.rowsWaitUntil == 0L) {
            this.introDone = true;
        }
        if (this.qsWanted && this.qsWaitUntil != 0L && (qsIn(now) || now > this.qsWaitUntil)) {
            this.qsWaitUntil = 0L;
        }
        if (this.rowsWanted && this.rowsWaitUntil != 0L) {
            if (rowsIn(now)) {
                this.rowsWaitUntil = 0L;
            } else if (now > this.rowsWaitUntil) {
                this.rowsWaitUntil = 0L;
            }
        }
    }

    private boolean spring(long elapsed, long delay, float[] state, float target, float dt) {
        if (elapsed >= delay) {
            float clamped = Math.max(0.001f, Math.min(0.0333f, dt));
            float subDt = clamped * 0.25f;
            for (int i = 0; i < 4; i++) {
                float a = ((target - state[0]) * this.stiffness) - (state[1] * this.damping);
                state[1] += a * subDt;
                state[0] += state[1] * subDt;
            }
        }
        return Math.abs(target - state[0]) > 0.001f || Math.abs(state[1]) > 0.01f;
    }

    private float scaleAt(float x) {
        return this.startScale + ((1.0f - this.startScale) * x);
    }

    private boolean reversed() {
        Object r = Refl.call(this.splitHelper, "isReversed");
        return (r instanceof Boolean) && (Boolean) r;
    }

    private float sideAt(View v, float x, boolean qs) {
        float dir = (qs != reversed()) ? 1.0f : -1.0f;
        float span = largeScreen() ? v.getWidth() * 0.45f : v.getRootView().getWidth();
        return span * dir * (qs ? 0.35f : 1.0f) * (1.0f - x);
    }

    private float dropAt(View v, float x) {
        return (-this.dropDp) * v.getResources().getDisplayMetrics().density * (1.0f - x);
    }

    private float alphaAt(float x) {
        return Math.max(0.0f, Math.min(1.0f, this.fade * x));
    }

    private long delayFor(float y, float top, float screen) {
        float r = Math.max(0.0f, (y - top) / (0.1f * screen));
        return Math.min(this.maxDelayNs, (long) (this.staggerNs * r));
    }

    private View root() {
        if (this.windowRoot != null) {
            return this.windowRoot;
        }
        Object v = Refl.get(this.splitHelper, "shadeRootView");
        if (v instanceof View) {
            this.windowRoot = ((View) v).getRootView();
        }
        return this.windowRoot;
    }

    private boolean slidingDown() {
        Object handler = Refl.get(this.splitHelper, "panelSlideEventHandler");
        Object direction = Refl.get(handler, "direction");
        return direction != null && "DOWN".equals(direction.toString());
    }

    private boolean largeScreen() {
        View r = root();
        return r != null && r.getResources().getConfiguration().smallestScreenWidthDp >= 600;
    }

    private View byName(String name) {
        View r = root();
        if (r == null) {
            return null;
        }
        int id = r.getResources().getIdentifier(name, "id", PKG);
        if (id == 0) {
            return null;
        }
        return r.findViewById(id);
    }

    private boolean visible(View v) {
        if (v == null || !v.isShown() || v.getWidth() == 0 || v.getHeight() == 0 || !v.getGlobalVisibleRect(this.rect)) {
            return false;
        }
        float a = 1.0f;
        for (Object o = v; o instanceof View; o = ((View) o).getParent()) {
            View x = (View) o;
            a *= x.getAlpha() * x.getTransitionAlpha();
        }
        return a > 0.02f;
    }

    private View qsComposeView() {
        Object direct = Refl.get(this.splitHelper, "composeRoot");
        if (direct instanceof View) {
            View c = findCompose((View) direct);
            if (c != null) {
                return c;
            }
        }
        View byId = findCompose(byName("sec_quick_panel_compose_root"));
        if (byId != null) {
            return byId;
        }
        Object frame = Refl.get(this.splitHelper, "qsFrame");
        if (frame instanceof View) {
            return findCompose((View) frame);
        }
        return findCompose(byName("qs_frame"));
    }

    private View findCompose(View v) {
        if (v == null || this.composeClass == null) {
            return null;
        }
        if (this.composeClass.isInstance(v)) {
            return v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = findCompose(g.getChildAt(i));
                if (f != null) {
                    return f;
                }
            }
        }
        return null;
    }

    private boolean qsIn(long now) {
        if (this.qsRunning && this.qsView != null) {
            this.qsTarget = 1.0f;
            this.qsStartNs = now;
            this.qsSettledNs = 0L;
            return true;
        }
        View v = qsComposeView();
        if (v == null || !v.isShown()) {
            return false;
        }
        List<Rect> found = readRects(v);
        if (found.isEmpty() || !onScreen(v, found)) {
            return false;
        }
        this.qsView = v;
        this.qsSide = this.qsSideNext;
        buildPieces(v, found, 0.0f);
        this.qsTarget = 1.0f;
        this.qsStartNs = now;
        this.qsSettledNs = 0L;
        this.qsRunning = true;
        v.invalidate();
        XLog.i("qs fly-in: " + this.pieces.size() + " pieces" + (this.qsSide ? " side" : ""));
        return true;
    }

    private void qsBack(long now) {
        this.qsTarget = 1.0f;
        this.qsStartNs = now;
        this.qsSettledNs = 0L;
        for (Piece p : this.pieces) {
            p.delayNs = 0L;
        }
    }

    private void rowsBack(long now) {
        this.rowsTarget = 1.0f;
        this.rowsStartNs = now;
        this.rowsSettledNs = 0L;
        for (Row r : this.rows) {
            r.delayNs = 0L;
        }
    }

    private void qsOut(long now) {
        this.qsWaitUntil = 0L;
        this.qsSide = true;
        if (this.qsRunning && this.qsView != null) {
            this.qsTarget = 0.0f;
            this.qsStartNs = now;
            this.qsSettledNs = 0L;
            return;
        }
        View v = qsComposeView();
        if (v == null || !visible(v)) {
            return;
        }
        List<Rect> found = readRects(v);
        if (found.isEmpty() || !onScreen(v, found)) {
            return;
        }
        this.qsView = v;
        buildPieces(v, found, 1.0f);
        this.qsTarget = 0.0f;
        this.qsStartNs = now;
        this.qsSettledNs = 0L;
        this.qsRunning = true;
        v.invalidate();
        XLog.i("qs fly-out: " + this.pieces.size() + " pieces");
    }

    private List<Rect> readRects(View v) {
        List<Rect> out = new ArrayList<>();
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0) {
            return out;
        }
        try {
            Object owner = Refl.get(v, "semanticsOwner");
            Object node = Refl.call(owner, "getUnmergedRootSemanticsNode");
            collect(node, out, w, h, 0);
        } catch (Throwable t) {
            XLog.e("qs semantics", t);
        }
        return out;
    }

    private boolean onScreen(View v, List<Rect> rects) {
        for (Rect r : rects) {
            if (r.intersects(0, 0, v.getWidth(), v.getHeight())) {
                return true;
            }
        }
        return false;
    }

    private void buildPieces(View v, List<Rect> found, float x) {
        List<Piece> old = new ArrayList<>(this.pieces);
        this.pieces.clear();
        float top = Float.MAX_VALUE;
        for (Rect r : found) {
            top = Math.min(top, r.top);
        }
        float screen = Math.max(1, v.getRootView().getHeight());
        for (int i = 0; i < found.size(); i++) {
            Piece p = i < old.size() ? old.get(i) : new Piece();
            p.r.set(found.get(i));
            if (i >= old.size()) {
                p.delayNs = delayFor(p.r.exactCenterY(), top, screen);
                p.x = x;
                p.v = 0.0f;
            }
            this.pieces.add(p);
        }
        for (int i = this.pieces.size(); i < old.size(); i++) {
            old.get(i).node.discardDisplayList();
        }
    }

    private void collect(Object node, List<Rect> out, int w, int h, int depth) throws Throwable {
        if (node == null || depth > 48) {
            return;
        }
        Object b = Refl.call(node, "getBoundsInRoot");
        Object l = Refl.get(b, "left");
        Object t = Refl.get(b, "top");
        Object r = Refl.get(b, "right");
        Object bt = Refl.get(b, "bottom");
        if (depth > 0 && (l instanceof Float) && (t instanceof Float) && (r instanceof Float) && (bt instanceof Float) && element(node)) {
            Rect rr = new Rect(
                    Math.round((Float) l),
                    Math.round((Float) t),
                    Math.round((Float) r),
                    Math.round((Float) bt));
            if (rr.width() > 0 && rr.height() > 0 && (rr.width() * rr.height()) < (w * 0.4f * h)) {
                for (Rect o : out) {
                    if (Rect.intersects(o, rr)) {
                        return;
                    }
                }
                out.add(rr);
                return;
            }
        }
        // One UI 8.5 (Android 16) Compose uses getChildren$ui_release; older builds use getChildren$ui
        Method m = Refl.methodAny(node.getClass(), 2, "getChildren$ui_release", "getChildren$ui");
        if (m == null) {
            return;
        }
        Object kids = m.invoke(node, true, false);
        if (kids instanceof List) {
            for (Object k : (List<?>) kids) {
                collect(k, out, w, h, depth + 1);
            }
        }
    }

    private boolean element(Object node) {
        Object config = Refl.call(node, "getConfig");
        if (!(config instanceof Iterable)) {
            return false;
        }
        for (Object e : (Iterable<?>) config) {
            if (e instanceof Map.Entry) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) e;
                Object name = Refl.get(entry.getKey(), "name");
                if ((name instanceof String) && ELEMENTS.contains(name)) {
                    return true;
                }
                if ("TestTag".equals(name) && String.valueOf(entry.getValue()).endsWith("tile_layout_background")) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean stepQs(long now, float dt) {
        View v = this.qsView;
        if (v == null || !v.isAttachedToWindow()) {
            return false;
        }
        if (this.qsTarget == 0.0f && !v.isShown()) {
            return false;
        }
        List<Rect> found = readRects(v);
        if (found.isEmpty()) {
            return false;
        }
        if (found.size() != this.pieces.size()) {
            buildPieces(v, found, this.qsTarget == 0.0f ? 1.0f : 0.0f);
        } else {
            for (int i = 0; i < found.size(); i++) {
                this.pieces.get(i).r.set(found.get(i));
            }
        }
        boolean moving = false;
        for (Piece p : this.pieces) {
            this.xv[0] = p.x;
            this.xv[1] = p.v;
            if (spring(now - this.qsStartNs, p.delayNs, this.xv, this.qsTarget, dt)) {
                moving = true;
            }
            p.x = this.xv[0];
            p.v = this.xv[1];
        }
        v.invalidate();
        if (moving) {
            return true;
        }
        if (this.qsTarget == 1.0f) {
            return false;
        }
        if (this.qsSettledNs == 0L) {
            this.qsSettledNs = now;
        }
        return now - this.qsSettledNs < HOLD_NS;
    }

    private boolean drawPieces(View v, Canvas canvas, Member original) throws Throwable {
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0 || this.pieces.isEmpty()) {
            return false;
        }
        this.content.setPosition(0, 0, w, h);
        RecordingCanvas rc = this.content.beginRecording(w, h);
        try {
            XposedBridge.invokeOriginalMethod(original, v, new Object[]{rc});
        } finally {
            this.content.endRecording();
        }
        this.rest.setPosition(0, 0, w, h);
        RecordingCanvas restCanvas = this.rest.beginRecording(w, h);
        try {
            for (Piece p : this.pieces) {
                restCanvas.clipOutRect(p.r);
            }
            restCanvas.drawRenderNode(this.content);
        } finally {
            this.rest.endRecording();
        }
        Piece refPiece = (this.qsTarget != 1.0f) ? this.pieces.get(this.pieces.size() - 1) : this.pieces.get(0);
        this.rest.setAlpha(alphaAt(refPiece.x));
        canvas.drawRenderNode(this.rest);

        for (Piece p : this.pieces) {
            if (p.r.intersects(0, 0, w, h)) {
                RenderNode n = p.node;
                n.setPosition(p.r);
                RecordingCanvas pc = n.beginRecording(p.r.width(), p.r.height());
                try {
                    pc.translate(-p.r.left, -p.r.top);
                    pc.drawRenderNode(this.content);
                } finally {
                    n.endRecording();
                }
                float s = scaleAt(p.x);
                n.setPivotX(p.r.width() / 2.0f);
                n.setPivotY(p.r.height() / 2.0f);
                n.setScaleX(s);
                n.setScaleY(s);
                n.setTranslationX(this.qsSide ? sideAt(v, p.x, true) : 0.0f);
                n.setTranslationY(this.qsSide ? 0.0f : dropAt(v, p.x));
                n.setAlpha(alphaAt(p.x));
                canvas.drawRenderNode(n);
            }
        }
        return true;
    }

    private void stopQs() {
        boolean was = this.qsRunning;
        this.qsRunning = false;
        for (Piece p : this.pieces) {
            p.node.discardDisplayList();
        }
        this.pieces.clear();
        this.content.discardDisplayList();
        this.rest.discardDisplayList();
        View v = this.qsView;
        this.qsView = null;
        if (was && v != null) {
            v.invalidate();
        }
    }

    private boolean keyguardLocked(View v) {
        try {
            KeyguardManager km = v.getContext().getSystemService(KeyguardManager.class);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private ViewGroup stackView() {
        View s = byName("notification_stack_scroller");
        if (s instanceof ViewGroup && s.isShown() && ((ViewGroup) s).getChildCount() > 0) {
            return (ViewGroup) s;
        }
        Object direct = Refl.get(this.splitHelper, "shadeRootView");
        if (direct instanceof ViewGroup) {
            ViewGroup sg = (ViewGroup) direct;
            if (sg.isShown()) {
                View inner = findStackIn(sg);
                return (inner instanceof ViewGroup) ? (ViewGroup) inner : sg;
            }
        }
        return s instanceof ViewGroup ? (ViewGroup) s : null;
    }

    private View findStackIn(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.getClass().getSimpleName().contains("NotificationStackScrollLayout")) {
                return c;
            }
            if (c instanceof ViewGroup) {
                View found = findStackIn((ViewGroup) c);
                if (found != null) return found;
            }
        }
        return null;
    }

    private boolean rowsIn(long now) {
        if (this.rowsRunning) {
            this.rowsTarget = 1.0f;
            this.rowsStartNs = now;
            this.rowsSettledNs = 0L;
            return true;
        }
        ViewGroup g = stackView();
        if (g == null || !g.isShown() || g.getChildCount() == 0) {
            return false;
        }
        if (keyguardLocked(g) && !this.rowsSideNext) {
            return true;
        }
        this.rowsSide = this.rowsSideNext;
        if (!collectRows(g, 0.0f)) {
            return false;
        }
        this.rowsTarget = 1.0f;
        this.rowsStartNs = now;
        this.rowsSettledNs = 0L;
        this.rowsRunning = true;
        watchStack(g);
        XLog.i("notification fly-in: " + this.rows.size() + " rows" + (this.rowsSide ? " side" : ""));
        return true;
    }

    private void rowsOut(long now) {
        this.rowsWaitUntil = 0L;
        this.rowsSide = true;
        if (this.rowsRunning) {
            this.rowsTarget = 0.0f;
            this.rowsStartNs = now;
            this.rowsSettledNs = 0L;
            return;
        }
        ViewGroup g = stackView();
        if (g == null || !visible(g) || keyguardLocked(g) || !collectRows(g, 1.0f)) {
            return;
        }
        this.rowsTarget = 0.0f;
        this.rowsStartNs = now;
        this.rowsSettledNs = 0L;
        this.rowsRunning = true;
        XLog.i("notification fly-out: " + this.rows.size() + " rows");
    }

    private boolean collectRows(ViewGroup g, float x) {
        this.rows.clear();
        this.stack = g;
        this.rowsTop = Float.MAX_VALUE;
        int[] loc = new int[2];
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (rowReady(g, c, loc) && (this.rowsSide || !fixedOnOpen(c))) {
                this.rowsTop = Math.min(this.rowsTop, loc[1]);
            }
        }
        if (this.rowsTop == Float.MAX_VALUE) {
            return false;
        }
        addNewRows(g, x, 0L);
        return !this.rows.isEmpty();
    }

    private boolean rowReady(ViewGroup g, View c, int[] loc) {
        if (c.getVisibility() != View.VISIBLE || c.getWidth() == 0 || c.getHeight() == 0) {
            return false;
        }
        c.getLocationOnScreen(loc);
        return loc[1] <= g.getRootView().getHeight();
    }

    private void addNewRows(ViewGroup g, float x, long elapsed) {
        int[] loc = new int[2];
        float screen = Math.max(1, g.getRootView().getHeight());
        int batch = 0;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            boolean known = false;
            for (Row existing : this.rows) {
                if (existing.view == c) {
                    known = true;
                    break;
                }
            }
            if (!known && rowReady(g, c, loc) && (this.rowsSide || !fixedOnOpen(c))) {
                Row r = new Row();
                r.view = c;
                r.late = elapsed > 0L;
                if (r.late) {
                    r.delayNs = elapsed + Math.min(this.maxDelayNs / 2L, ((long) batch) * this.staggerNs);
                    batch++;
                } else {
                    r.delayNs = delayFor(loc[1], this.rowsTop, screen);
                }
                r.x = x;
                r.v = 0.0f;
                if (c.isAttachedToWindow() && c.getWidth() > 0 && c.getHeight() > 0
                        && c.getWidth() <= 4096 && c.getHeight() <= 4096) {
                    r.origLayerType = c.getLayerType();
                    if (r.origLayerType != View.LAYER_TYPE_HARDWARE) {
                        try {
                            c.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                            r.layerSwapped = true;
                        } catch (Throwable ignored) {
                        }
                    }
                }
                this.rows.add(r);
                apply(r);
            }
        }
    }

    private boolean stepRows(long now, float dt) {
        if (this.rowsTarget == 0.0f && (this.stack == null || !this.stack.isShown())) {
            return false;
        }
        boolean moving = false;
        for (Row r : this.rows) {
            this.xv[0] = r.x;
            this.xv[1] = r.v;
            if (spring(now - this.rowsStartNs, r.delayNs, this.xv, this.rowsTarget, dt)) {
                moving = true;
            }
            r.x = this.xv[0];
            r.v = this.xv[1];
            apply(r);
        }
        if (moving) {
            return true;
        }
        if (this.rowsTarget == 1.0f) {
            return (this.lastFraction < 0.999f || now - this.rowsStartNs < 350000000L) && now - this.rowsStartNs < HOLD_NS;
        }
        if (this.rowsSettledNs == 0L) {
            this.rowsSettledNs = now;
        }
        return now - this.rowsSettledNs < HOLD_NS;
    }

    private float visibleCenterY(View v) {
        int actual = Refl.getInt(v, "mActualHeight", -1);
        if (actual <= 0) {
            return v.getHeight() / 2.0f;
        }
        int clipTop = Math.max(0, Refl.getInt(v, "mClipTopAmount", 0));
        return (clipTop + actual) / 2.0f;
    }

    private boolean fixedOnOpen(View c) {
        String n = c.getClass().getSimpleName();
        return n.contains("Footer") || n.contains("Shelf") || n.contains("EmptyShade");
    }

    private void apply(Row r) {
        View v = r.view;
        if (this.rowsSide) {
            float s = scaleAt(r.x);
            this.matrix.setScale(s, s, v.getWidth() / 2.0f, visibleCenterY(v));
            this.matrix.postTranslate(sideAt(v, r.x, false), 0.0f);
            v.setAnimationMatrix(this.matrix);
            return;
        }
        float s2 = 1.0f - ((1.0f - r.x) * (ROW_SHRINK + 0.03f));
        this.matrix.setScale(s2, s2, v.getWidth() / 2.0f, visibleCenterY(v));
        this.matrix.postTranslate(0.0f, dropAt(v, r.x) * 0.35f);
        v.setAnimationMatrix(this.matrix);
    }

    private void watchStack(ViewGroup g) {
        unwatchStack();
        this.observer = g.getViewTreeObserver();
        this.observer.addOnPreDrawListener(this.rowsPreDraw);
    }

    private void unwatchStack() {
        if (this.observer != null && this.observer.isAlive()) {
            this.observer.removeOnPreDrawListener(this.rowsPreDraw);
        }
        this.observer = null;
    }

    private void stopRows() {
        unwatchStack();
        this.rowsRunning = false;
        for (Row r : this.rows) {
            r.view.setAnimationMatrix(null);
            if (r.layerSwapped) {
                try {
                    r.view.setLayerType(r.origLayerType, null);
                } catch (Throwable ignored) {
                }
                r.layerSwapped = false;
            }
        }
        this.rows.clear();
        this.stack = null;
    }

    private void stopAll() {
        this.qsWaitUntil = 0L;
        this.rowsWaitUntil = 0L;
        stopQs();
        stopRows();
    }
}
