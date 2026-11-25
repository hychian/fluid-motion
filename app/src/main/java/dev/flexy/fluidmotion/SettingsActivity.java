package dev.flexy.fluidmotion;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SettingsActivity extends Activity {
    private int card;
    private SharedPreferences prefs;
    private int secondary;
    private int text;
    private final SharedPreferences.OnSharedPreferenceChangeListener notifier =
            (p, key) -> getContentResolver().notifyChange(Settings.URI, null);
    private final List<Runnable> refreshers = new ArrayList<>();

    private interface Format {
        String of(int v);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        this.prefs = getSharedPreferences(Settings.FILE, 0);
        this.prefs.registerOnSharedPreferenceChangeListener(this.notifier);

        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int bg = night ? 0xFF000000 : 0xFFF2F2F6;
        this.text = night ? 0xFFFFFFFF : 0xFF111114;
        this.secondary = night ? 0x99FFFFFF : 0x99111114;
        this.card = night ? 0xFF1C1C1E : 0xFFFFFFFF;
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(24), dp(16), dp(24));

        TextView title = label("Fluid Motion", 30, this.text, true);
        title.setPadding(dp(8), dp(24), 0, dp(4));
        root.addView(title);

        TextView sub = label("One UI 8.5 (Tab S9) · iOS-style springs, wake/lock & shade animations.", 14, this.secondary, false);
        sub.setPadding(dp(8), 0, dp(8), dp(20));
        root.addView(sub);

        // 1. Screen Wake & Lock (NEW)
        LinearLayout wakeLock = group(root, "Screen Wake & Lock (iOS)");
        toggle(wakeLock, "Screen-on wake spring animation", Settings.WAKE_ENABLED, Settings.DEF_WAKE_ENABLED);
        slider(wakeLock, "Wake duration", "Time for lockscreen clock, icons & notifications to settle",
                Settings.WAKE_DURATION, 160, 900, 10, Settings.DEF_WAKE_DURATION, v -> v + " ms");
        slider(wakeLock, "Wake bounciness", "iOS spring overshoot when turning screen on",
                Settings.WAKE_BOUNCE, 0, 100, 1, Settings.DEF_WAKE_BOUNCE, v -> v + "%");
        slider(wakeLock, "Wake start scale", "Starting zoom of lockscreen elements",
                Settings.WAKE_SCALE, 75, 115, 1, Settings.DEF_WAKE_SCALE, v -> v + "%");
        slider(wakeLock, "Wake float distance", "Subtle upward float on wake",
                Settings.WAKE_DROP, 0, 60, 2, Settings.DEF_WAKE_DROP, v -> v + " dp");
        slider(wakeLock, "Wake element delay", "Stagger between lock icon, clock & notifications",
                Settings.WAKE_STAGGER, 0, 80, 5, Settings.DEF_WAKE_STAGGER, v -> v + " ms");
        toggle(wakeLock, "Lock & screen-off fade/scale", Settings.LOCK_ENABLED, Settings.DEF_LOCK_ENABLED);
        slider(wakeLock, "Lock duration", "Length of the lock / screen-off transition",
                Settings.LOCK_DURATION, 140, 700, 10, Settings.DEF_LOCK_DURATION, v -> v + " ms");
        slider(wakeLock, "Lock settle scale", "Inward scale when locking screen",
                Settings.LOCK_SCALE, 85, 100, 1, Settings.DEF_LOCK_SCALE, v -> v + "%");
        toggle(wakeLock, "Lockscreen PIN/Pattern bouncer spring", Settings.BOUNCER_ENABLED, Settings.DEF_BOUNCER_ENABLED);

        spacer(root);

        // 2. System UI Effects (NEW)
        LinearLayout sysEffects = group(root, "System UI (Volume, Heads-Up & Gestures)");
        toggle(sysEffects, "Volume panel iOS slide & seekbar spring", Settings.VOLUME_ENABLED, Settings.DEF_VOLUME_ENABLED);
        toggle(sysEffects, "Heads-up & notification card spring", Settings.NOTIF_CARD_ENABLED, Settings.DEF_NOTIF_CARD_ENABLED);
        toggle(sysEffects, "Predictive Back gesture iOS spring", Settings.BACK_GESTURE_ENABLED, Settings.DEF_BACK_GESTURE_ENABLED);
        toggle(sysEffects, "QS tile tactile press bounce", Settings.QS_TILE_BOUNCE_ENABLED, Settings.DEF_QS_TILE_BOUNCE_ENABLED);

        spacer(root);

        // 2. Unlock fly-in
        LinearLayout unlock = group(root, "Unlock (Home Screen)");
        toggle(unlock, "Home screen fly-in animation", Settings.UNLOCK_ENABLED, Settings.DEF_ENABLED);
        slider(unlock, "Duration", "How long the elements take to settle into place",
                Settings.UNLOCK_DURATION, 120, 1200, 10, Settings.DEF_DURATION, v -> v + " ms");
        slider(unlock, "Bounciness", "How far the elements overshoot their place and spring back",
                Settings.UNLOCK_BOUNCE, 0, 100, 1, Settings.DEF_BOUNCE, v -> v + "%");
        slider(unlock, "Start size", "How much bigger the elements start",
                Settings.UNLOCK_SCALE, 100, 300, 5, Settings.DEF_SCALE,
                v -> String.format(Locale.US, "%.2f×", v / 100.0f));
        slider(unlock, "Row delay", "Rows land from the top down",
                Settings.UNLOCK_STAGGER, 0, 100, 1, Settings.DEF_STAGGER, v -> v + " ms");
        slider(unlock, "Zoom point", "Height the elements gather toward (0% = top of the screen)",
                Settings.UNLOCK_ANCHOR, 0, 100, 1, Settings.DEF_ANCHOR, v -> v + "%");
        slider(unlock, "Fade-in speed", "How fast the elements become opaque",
                Settings.UNLOCK_FADE, 50, 400, 10, Settings.DEF_FADE, v -> v + "%");

        spacer(root);

        // 3. Unlock into an app
        LinearLayout app = group(root, "Unlock into an app");
        toggle(app, "Zoom of the open app, like iOS", Settings.APP_ENABLED, Settings.DEF_APP_ENABLED);
        slider(app, "Start size", "How much bigger the app starts (100% = no zoom, only the fade)",
                Settings.APP_ZOOM_SCALE, 100, 160, 1, Settings.DEF_APP_ZOOM_SCALE, v -> v + "%");
        slider(app, "Duration", "Length of the spring zoom",
                Settings.APP_ZOOM_DURATION, 150, 800, 10, Settings.DEF_APP_ZOOM_DURATION, v -> v + " ms");
        slider(app, "Spring bounciness", "Subtle iOS spring bounce on app settle",
                Settings.APP_ZOOM_BOUNCE, 0, 80, 1, Settings.DEF_APP_ZOOM_BOUNCE, v -> v + "%");

        spacer(root);

        // 4. Shade (One UI 8.5 & Tab S9)
        LinearLayout shade = group(root, "Shade (One UI 8.5 / Tab S9)");
        toggle(shade, "Quick settings fly-in", Settings.SHADE_QS, Settings.DEF_SHADE_QS);
        toggle(shade, "Notifications fly-in", Settings.SHADE_NOTIF, Settings.DEF_SHADE_NOTIF);
        toggle(shade, "Tablet horizontal slide animation", Settings.SHADE_TABLET_SIDE, Settings.DEF_SHADE_TABLET_SIDE);
        slider(shade, "Drop distance", "How far above its place each element starts",
                Settings.SHADE_DROP, 0, 150, 2, Settings.DEF_SHADE_DROP, v -> v + " dp");
        slider(shade, "Start size", "Size each element starts at (100% = no zoom)",
                Settings.SHADE_SCALE, 50, 150, 1, Settings.DEF_SHADE_SCALE, v -> v + "%");
        TextView shadeHint = label("Spring, row delay and fade-in speed are shared with the unlock animation", 13, this.secondary, false);
        shadeHint.setPadding(0, dp(12), 0, 0);
        shade.addView(shadeHint);

        spacer(root);

        // 6. Launcher iOS Animations (Expanded)
        LinearLayout launcher = group(root, "Launcher (Icons, Folders, Drawer & Recents)");
        toggle(launcher, "Icon tap squash & spring release", Settings.ICON_PRESS_ENABLED, Settings.DEF_ICON_PRESS_ENABLED);
        toggle(launcher, "App drawer entrance & faster page snap", Settings.APPLIST_ENABLED, Settings.DEF_APPLIST_ENABLED);
        toggle(launcher, "Recents / Multitasking staggered cards", Settings.RECENTS_ENABLED, Settings.DEF_RECENTS_ENABLED);
        toggle(launcher, "Taskbar spring physics tuning", Settings.TASKBAR_ENABLED, Settings.DEF_TASKBAR_ENABLED);
        toggle(launcher, "iOS folder open spring & icon stagger", Settings.FOLDER_ENABLED, Settings.DEF_FOLDER_ENABLED);
        slider(launcher, "Folder duration", "Time for folder popup to settle",
                Settings.FOLDER_DURATION, 150, 700, 10, Settings.DEF_FOLDER_DURATION, v -> v + " ms");
        slider(launcher, "Folder bounciness", "iOS spring overshoot when opening folders",
                Settings.FOLDER_BOUNCE, 0, 100, 1, Settings.DEF_FOLDER_BOUNCE, v -> v + "%");
        slider(launcher, "Folder start size", "Starting scale of opened folder",
                Settings.FOLDER_SCALE, 60, 100, 1, Settings.DEF_FOLDER_SCALE, v -> v + "%");
        toggle(launcher, "iOS app open/close spring tuning", Settings.APP_LAUNCH_ENABLED, Settings.DEF_APP_LAUNCH_ENABLED);
        slider(launcher, "App spring stiffness", "Higher = snappier iOS-like open/close (Stock ~140)",
                Settings.APP_LAUNCH_STIFFNESS, 120, 420, 10, Settings.DEF_APP_LAUNCH_STIFFNESS, String::valueOf);
        slider(launcher, "App spring bounciness", "Lower damping = livelier iOS bounce (Stock ~25%)",
                Settings.APP_LAUNCH_BOUNCE, 0, 80, 1, Settings.DEF_APP_LAUNCH_BOUNCE, v -> v + "%");

        Button reset = new Button(this);
        reset.setText("Reset to defaults");
        reset.setAllCaps(false);
        reset.setTextColor(0xFF0A84FF);
        reset.setBackground(round(this.card, dp(22)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(52));
        rlp.topMargin = dp(16);
        reset.setOnClickListener(v -> {
            this.prefs.edit().clear().apply();
            refresh();
        });
        root.addView(reset, rlp);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
        refresh();
    }

    @Override
    protected void onDestroy() {
        this.prefs.unregisterOnSharedPreferenceChangeListener(this.notifier);
        super.onDestroy();
    }

    private void spacer(LinearLayout root) {
        root.addView(new View(this), new LinearLayout.LayoutParams(1, dp(20)));
    }

    private void refresh() {
        for (Runnable r : this.refreshers) {
            r.run();
        }
    }

    private LinearLayout group(LinearLayout root, String name) {
        TextView header = label(name, 14, this.secondary, true);
        header.setPadding(dp(12), dp(4), 0, dp(8));
        root.addView(header);
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setPadding(dp(18), dp(10), dp(18), dp(14));
        g.setBackground(round(this.card, dp(24)));
        root.addView(g);
        return g;
    }

    private void slider(LinearLayout group, String name, String hint, final String key,
                        final int min, final int max, final int step, final int def, final Format format) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(16);
        row.setPadding(0, dp(14), 0, 0);
        TextView label = label(name, 16, this.text, false);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1.0f));
        final TextView value = label("", 16, 0xFF0A84FF, true);
        row.addView(value);
        group.addView(row);

        TextView h = label(hint, 13, this.secondary, false);
        h.setPadding(0, dp(2), 0, 0);
        group.addView(h);

        final SeekBar bar = new SeekBar(this);
        bar.setMax((max - min) / step);
        bar.setPadding(dp(4), dp(10), dp(4), dp(4));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                int v = min + (step * progress);
                value.setText(format.of(v));
                if (fromUser) {
                    SettingsActivity.this.prefs.edit().putInt(key, v).apply();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        value.setOnLongClickListener(v -> {
            this.prefs.edit().remove(key).apply();
            refresh();
            return true;
        });
        this.refreshers.add(() -> {
            int v = this.prefs.getInt(key, def);
            bar.setProgress((Math.max(min, Math.min(max, v)) - min) / step);
            value.setText(format.of(v));
        });
        group.addView(bar);
    }

    private void toggle(LinearLayout group, String name, final String key, final boolean def) {
        final Switch s = new Switch(this);
        s.setText(name);
        s.setTextColor(this.text);
        s.setTextSize(2, 16.0f);
        s.setPadding(0, dp(6), 0, dp(6));
        s.setOnCheckedChangeListener((b, on) -> this.prefs.edit().putBoolean(key, on).apply());
        this.refreshers.add(() -> s.setChecked(this.prefs.getBoolean(key, def)));
        group.addView(s);
    }

    private TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(2, sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        }
        return t;
    }

    private static GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private int dp(float v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
