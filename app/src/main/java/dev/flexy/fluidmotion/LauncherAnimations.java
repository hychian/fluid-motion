package dev.flexy.fluidmotion;

import android.os.Bundle;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

final class LauncherAnimations implements Choreographer.FrameCallback {
    private static final String POPUP_FOLDER = "com.honeyspace.ui.honeypots.folder.presentation.OpenPopupFolderContainer";
    private static final String FULL_FOLDER = "com.honeyspace.ui.honeypots.folder.presentation.OpenFullFolderContainer";
    private static final String OPEN_FOLDER_CELL = "com.honeyspace.ui.honeypots.folder.presentation.OpenFolderCellLayout";
    private static final String RECT_SPRING_ANIM = "com.honeyspace.transition.anim.RectFSpringAnim";
    private static final String ICON_VIEW = "com.honeyspace.ui.common.iconview.IconViewImpl";
    private static final String APPLIST_CONTAINER = "com.honeyspace.ui.honeypots.applist.presentation.ApplistContainer";
    private static final String TASKLIST_CONTAINER = "com.honeyspace.ui.honeypots.tasklist.presentation.TaskListContainerView";
    private static final String TASK_VIEW = "com.honeyspace.ui.honeypots.tasklist.presentation.TaskView";
    private static final String TASKBAR_VIEW = "com.honeyspace.ui.honeypots.taskbar.presentation.TaskbarView";
    private static final String FAST_RECYCLER = "com.honeyspace.ui.common.FastRecyclerView";
    private static final LauncherAnimations INSTANCE = new LauncherAnimations();

    private boolean folderEnabled = Settings.DEF_FOLDER_ENABLED;
    private int folderDuration = Settings.DEF_FOLDER_DURATION;
    private float folderDampingRatio = Settings.dampingRatio(Settings.DEF_FOLDER_BOUNCE);
    private float folderStartScale = Settings.DEF_FOLDER_SCALE / 100.0f;

    private boolean appLaunchEnabled = Settings.DEF_APP_LAUNCH_ENABLED;
    private int appLaunchStiffness = Settings.DEF_APP_LAUNCH_STIFFNESS;
    private int appLaunchBounce = Settings.DEF_APP_LAUNCH_BOUNCE;

    private boolean iconPressEnabled = Settings.DEF_ICON_PRESS_ENABLED;
    private boolean applistEnabled = Settings.DEF_APPLIST_ENABLED;
    private boolean recentsEnabled = Settings.DEF_RECENTS_ENABLED;
    private boolean taskbarEnabled = Settings.DEF_TASKBAR_ENABLED;

    private View folderContainer;
    private int folderOrigLayer = View.LAYER_TYPE_NONE;
    private boolean folderLayerSwapped;
    private final List<FolderItem> folderItems = new ArrayList<>();
    private boolean folderRunning;
    private long folderStartNs;
    private long folderLastNs;
    private float folderStiffness = 300.0f;
    private float folderDamping = 20.0f;
    private float containerX;
    private float containerV;

    private static final WeakHashMap<View, Long> LAST_CONTAINER_ANIM = new WeakHashMap<>();

    private static final class FolderItem {
        View view;
        float x;
        float v;
        long delayNs;
        int origLayerType = View.LAYER_TYPE_NONE;
        boolean layerSwapped;
    }

    static void install(ClassLoader cl) {
        int n = 0;

        // 1. iOS Folder open spring
        SafeHook folderAttach = SafeHook.after("folder open", p -> {
            if (!(p.thisObject instanceof View)) {
                return;
            }
            INSTANCE.loadSettings();
            if (!INSTANCE.folderEnabled) {
                return;
            }
            View container = (View) p.thisObject;
            container.post(() -> INSTANCE.startFolderOpen(container));
        });

        SafeHook folderDetach = SafeHook.before("folder detach", p -> {
            if (p.thisObject == INSTANCE.folderContainer) {
                INSTANCE.finishFolder();
            }
        });

        n += Refl.hookAll(cl, POPUP_FOLDER, "onAttachedToWindow", folderAttach);
        n += Refl.hookAll(cl, FULL_FOLDER, "onAttachedToWindow", folderAttach);
        n += Refl.hookAll(cl, POPUP_FOLDER, "onDetachedFromWindow", folderDetach);
        n += Refl.hookAll(cl, FULL_FOLDER, "onDetachedFromWindow", folderDetach);

        // 2. App Open / Close RectFSpringAnim tuning
        n += Refl.hookConstructors(cl, RECT_SPRING_ANIM, SafeHook.after("app launch spring", p -> {
            INSTANCE.loadSettings();
            if (!INSTANCE.appLaunchEnabled || p.thisObject == null) {
                return;
            }
            float k = Math.max(100.0f, Math.min(480.0f, INSTANCE.appLaunchStiffness));
            float zeta = Math.max(0.55f, Math.min(0.95f, Settings.dampingRatio(INSTANCE.appLaunchBounce)));
            Refl.set(p.thisObject, "stiffnessX", k);
            Refl.set(p.thisObject, "stiffnessY", k);
            Refl.set(p.thisObject, "rectStiffness", k * 1.15f);
            Refl.set(p.thisObject, "dampingX", zeta);
            Refl.set(p.thisObject, "dampingY", zeta);
            Refl.set(p.thisObject, "rectDamping", Math.min(0.95f, zeta + 0.05f));
        }));

        // 3. Home / Drawer / Hotseat Icon tactile press squash & iOS spring release
        n += Refl.hookAll(cl, ICON_VIEW, "dispatchTouchEvent", SafeHook.after("icon touch press", p -> {
            INSTANCE.loadSettings();
            if (!INSTANCE.iconPressEnabled || !(p.thisObject instanceof View)
                    || p.args.length == 0 || !(p.args[0] instanceof MotionEvent)) {
                return;
            }
            View icon = (View) p.thisObject;
            MotionEvent ev = (MotionEvent) p.args[0];
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                icon.setPivotX(icon.getWidth() * 0.5f);
                icon.setPivotY(icon.getHeight() * 0.5f);
                SpringSolver.on(icon, "iconPress")
                        .scaleTo(0.89f)
                        .spring(620f, 0.86f)
                        .hardwareLayer(true)
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                icon.setPivotX(icon.getWidth() * 0.5f);
                icon.setPivotY(icon.getHeight() * 0.5f);
                SpringSolver.on(icon, "iconPress")
                        .scaleTo(1.0f)
                        .spring(480f, 0.62f)
                        .hardwareLayer(true)
                        .start();
            }
        }));

        // 4. App Drawer (ApplistContainer) entrance spring
        n += Refl.hookConstructors(cl, APPLIST_CONTAINER, SafeHook.after("applist attach", p -> {
            if (!(p.thisObject instanceof View)) return;
            View drawer = (View) p.thisObject;
            drawer.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    INSTANCE.loadSettings();
                    if (!INSTANCE.applistEnabled || !INSTANCE.canAnimateContainer(v)) return;
                    v.post(() -> {
                        if (!v.isAttachedToWindow()) return;
                        float dp = v.getResources().getDisplayMetrics().density;
                        v.setPivotX(v.getWidth() * 0.5f);
                        v.setPivotY(v.getHeight() * 0.6f);
                        SpringSolver.on(v, "applist")
                                .scale(0.94f, 1.0f)
                                .translationY(24f * dp, 0f)
                                .alpha(0.15f, 1.0f)
                                .spring(340f, 0.80f)
                                .hardwareLayer(true)
                                .start();
                    });
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    SpringSolver.cancel(v, "applist");
                }
            });
        }));

        // 5. Recents / Overview staggered card entrance
        n += Refl.hookConstructors(cl, TASKLIST_CONTAINER, SafeHook.after("recents attach", p -> {
            if (!(p.thisObject instanceof View)) return;
            View recents = (View) p.thisObject;
            recents.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    INSTANCE.loadSettings();
                    if (!INSTANCE.recentsEnabled || !INSTANCE.canAnimateContainer(v)) return;
                    v.post(() -> INSTANCE.animateRecentsEnter(v));
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    SpringSolver.cancel(v, "recents");
                }
            });
        }));

        // 6. Taskbar spring tuning
        n += Refl.hookAll(cl, TASKBAR_VIEW, "getCustomStiffness", SafeHook.after("taskbar stiffness", p -> {
            INSTANCE.loadSettings();
            if (!INSTANCE.taskbarEnabled || !(p.getResult() instanceof Float)) return;
            float cur = (Float) p.getResult();
            p.setResult(Math.max(cur, 380f));
        }));
        n += Refl.hookAll(cl, TASKBAR_VIEW, "getSpringForce", SafeHook.after("taskbar springForce", p -> {
            INSTANCE.loadSettings();
            if (!INSTANCE.taskbarEnabled || p.getResult() == null) return;
            try {
                Refl.call(p.getResult(), "setStiffness", 380f);
                Refl.call(p.getResult(), "setDampingRatio", 0.76f);
            } catch (Throwable ignored) {
            }
        }));

        // 7. Page snap speed crispness (Home / App Drawer pager)
        n += Refl.hookAll(cl, FAST_RECYCLER, "getPageSnapDuration", SafeHook.after("page snap duration", p -> {
            INSTANCE.loadSettings();
            if (!INSTANCE.applistEnabled || !(p.getResult() instanceof Integer)) return;
            int dur = (Integer) p.getResult();
            if (dur > 240) {
                p.setResult(Math.max(220, Math.round(dur * 0.82f)));
            }
        }));

        XLog.i("launcher iOS animations hooks: " + n);
    }

    private boolean canAnimateContainer(View v) {
        long now = SystemClock.uptimeMillis();
        Long prev = LAST_CONTAINER_ANIM.get(v);
        if (prev != null && now - prev < 350L) {
            return false;
        }
        LAST_CONTAINER_ANIM.put(v, now);
        return true;
    }

    private void animateRecentsEnter(View root) {
        if (!root.isAttachedToWindow()) return;
        List<View> cards = new ArrayList<>();
        collectTaskViews(root, cards);
        if (cards.isEmpty()) {
            float dp = root.getResources().getDisplayMetrics().density;
            SpringSolver.on(root, "recents")
                    .scale(0.95f, 1.0f)
                    .translationY(20f * dp, 0f)
                    .spring(340f, 0.80f)
                    .hardwareLayer(true)
                    .start();
            return;
        }
        float dp = root.getResources().getDisplayMetrics().density;
        for (int i = 0; i < cards.size(); i++) {
            View card = cards.get(i);
            card.setPivotX(card.getWidth() * 0.5f);
            card.setPivotY(card.getHeight() * 0.5f);
            SpringSolver.on(card, "recentsCard")
                    .scale(0.93f, 1.0f)
                    .translationY(22f * dp, 0f)
                    .delay(Math.min(140L, i * 26L))
                    .spring(350f, 0.78f)
                    .hardwareLayer(true)
                    .start();
        }
    }

    private static void collectTaskViews(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (TASK_VIEW.equals(v.getClass().getName())) {
            out.add(v);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectTaskViews(g.getChildAt(i), out);
            }
        }
    }

    private void loadSettings() {
        try {
            RemoteSettings.watch();
            Bundle s = RemoteSettings.get();
            this.folderEnabled = s.getBoolean(Settings.FOLDER_ENABLED, Settings.DEF_FOLDER_ENABLED);
            this.folderDuration = Math.max(120, s.getInt(Settings.FOLDER_DURATION, Settings.DEF_FOLDER_DURATION));
            int fBounce = s.getInt(Settings.FOLDER_BOUNCE, Settings.DEF_FOLDER_BOUNCE);
            this.folderDampingRatio = Math.max(0.48f, Settings.dampingRatio(fBounce));
            this.folderStiffness = Settings.stiffness(this.folderDuration, this.folderDampingRatio);
            this.folderDamping = 2.0f * this.folderDampingRatio * (float) Math.sqrt(this.folderStiffness);
            this.folderStartScale = s.getInt(Settings.FOLDER_SCALE, Settings.DEF_FOLDER_SCALE) / 100.0f;

            this.appLaunchEnabled = s.getBoolean(Settings.APP_LAUNCH_ENABLED, Settings.DEF_APP_LAUNCH_ENABLED);
            this.appLaunchStiffness = s.getInt(Settings.APP_LAUNCH_STIFFNESS, Settings.DEF_APP_LAUNCH_STIFFNESS);
            this.appLaunchBounce = s.getInt(Settings.APP_LAUNCH_BOUNCE, Settings.DEF_APP_LAUNCH_BOUNCE);

            this.iconPressEnabled = s.getBoolean(Settings.ICON_PRESS_ENABLED, Settings.DEF_ICON_PRESS_ENABLED);
            this.applistEnabled = s.getBoolean(Settings.APPLIST_ENABLED, Settings.DEF_APPLIST_ENABLED);
            this.recentsEnabled = s.getBoolean(Settings.RECENTS_ENABLED, Settings.DEF_RECENTS_ENABLED);
            this.taskbarEnabled = s.getBoolean(Settings.TASKBAR_ENABLED, Settings.DEF_TASKBAR_ENABLED);
        } catch (Throwable t) {
            XLog.e("launcher settings", t);
        }
    }

    private void startFolderOpen(View container) {
        if (!container.isAttachedToWindow()) {
            return;
        }
        finishFolder();
        this.folderContainer = container;
        this.containerX = 0.0f;
        this.containerV = 0.0f;
        if (container.getWidth() > 0 && container.getHeight() > 0
                && container.getWidth() <= 4096 && container.getHeight() <= 4096) {
            this.folderOrigLayer = container.getLayerType();
            if (this.folderOrigLayer != View.LAYER_TYPE_HARDWARE) {
                try {
                    container.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                    this.folderLayerSwapped = true;
                } catch (Throwable ignored) {
                }
            }
        }
        collectFolderIcons(container);

        applyContainerScale(container, 0.0f);
        for (FolderItem item : this.folderItems) {
            applyFolderIcon(item);
        }

        this.folderStartNs = System.nanoTime();
        this.folderLastNs = this.folderStartNs;
        this.folderRunning = true;
        Choreographer.getInstance().postFrameCallback(this);
        XLog.i("folder open iOS anim: " + this.folderItems.size() + " icons");
    }

    private void collectFolderIcons(View root) {
        this.folderItems.clear();
        List<View> icons = new ArrayList<>();
        findFolderIcons(root, icons);
        for (int i = 0; i < icons.size(); i++) {
            View child = icons.get(i);
            FolderItem fi = new FolderItem();
            fi.view = child;
            fi.x = 0.0f;
            fi.v = 0.0f;
            fi.delayNs = Math.min(180000000L, i * 14000000L);
            if (child.isAttachedToWindow() && child.getWidth() > 0 && child.getHeight() > 0
                    && child.getWidth() <= 4096 && child.getHeight() <= 4096) {
                fi.origLayerType = child.getLayerType();
                if (fi.origLayerType != View.LAYER_TYPE_HARDWARE) {
                    try {
                        child.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                        fi.layerSwapped = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
            this.folderItems.add(fi);
        }
    }

    private void findFolderIcons(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        if (OPEN_FOLDER_CELL.equals(v.getClass().getName()) && (v instanceof ViewGroup)) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE) {
                    out.add(child);
                }
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                findFolderIcons(g.getChildAt(i), out);
            }
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!this.folderRunning || this.folderContainer == null || !this.folderContainer.isAttachedToWindow()) {
            finishFolder();
            return;
        }
        try {
            long now = System.nanoTime();
            float dt = Math.min(0.033333335f, Math.max(0.001f, (now - this.folderLastNs) / 1.0E9f));
            float subDt = dt * 0.25f;
            this.folderLastNs = now;

            for (int step = 0; step < 4; step++) {
                float ca = (this.folderStiffness * (1.0f - this.containerX)) - (this.folderDamping * this.containerV);
                this.containerV += ca * subDt;
                this.containerX += this.containerV * subDt;
            }
            boolean moving = Math.abs(1.0f - this.containerX) > 0.001f || Math.abs(this.containerV) > 0.01f;
            applyContainerScale(this.folderContainer, this.containerX);

            for (FolderItem item : this.folderItems) {
                if (now - this.folderStartNs >= item.delayNs) {
                    for (int step = 0; step < 4; step++) {
                        float ia = (this.folderStiffness * 1.1f * (1.0f - item.x)) - (this.folderDamping * item.v);
                        item.v += ia * subDt;
                        item.x += item.v * subDt;
                    }
                }
                if (Math.abs(1.0f - item.x) > 0.001f || Math.abs(item.v) > 0.01f) {
                    moving = true;
                }
                applyFolderIcon(item);
            }

            if (moving && (now - this.folderStartNs) < 1500000000L) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                finishFolder();
            }
        } catch (Throwable t) {
            XLog.e("folder frame", t);
            finishFolder();
        }
    }

    private void applyContainerScale(View container, float x) {
        float s = this.folderStartScale + ((1.0f - this.folderStartScale) * x);
        container.setPivotX(container.getWidth() / 2.0f);
        container.setPivotY(container.getHeight() / 2.0f);
        container.setScaleX(s);
        container.setScaleY(s);
        container.setAlpha(Math.max(0.0f, Math.min(1.0f, x * 1.6f)));
    }

    private void applyFolderIcon(FolderItem item) {
        View v = item.view;
        float s = 0.85f + (0.15f * item.x);
        v.setScaleX(s);
        v.setScaleY(s);
        v.setAlpha(Math.max(0.0f, Math.min(1.0f, item.x * 1.5f)));
    }

    private void finishFolder() {
        this.folderRunning = false;
        if (this.folderContainer != null) {
            this.folderContainer.setScaleX(1.0f);
            this.folderContainer.setScaleY(1.0f);
            this.folderContainer.setAlpha(1.0f);
            if (this.folderLayerSwapped) {
                try {
                    this.folderContainer.setLayerType(this.folderOrigLayer, null);
                } catch (Throwable ignored) {
                }
                this.folderLayerSwapped = false;
            }
            this.folderContainer = null;
        }
        for (FolderItem item : this.folderItems) {
            item.view.setScaleX(1.0f);
            item.view.setScaleY(1.0f);
            item.view.setAlpha(1.0f);
            if (item.layerSwapped) {
                try {
                    item.view.setLayerType(item.origLayerType, null);
                } catch (Throwable ignored) {
                }
                item.layerSwapped = false;
            }
        }
        this.folderItems.clear();
    }
}
