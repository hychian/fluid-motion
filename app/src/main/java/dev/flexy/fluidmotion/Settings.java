package dev.flexy.fluidmotion;

import android.net.Uri;

final class Settings {
    static final String FILE = "settings";
    static final Uri URI = Uri.parse("content://dev.flexy.fluidmotion.settings");

    // Home screen unlock fly-in
    static final String UNLOCK_ENABLED = "unlock_enabled";
    static final String UNLOCK_DURATION = "unlock_duration";
    static final String UNLOCK_BOUNCE = "unlock_bounce";
    static final String UNLOCK_SCALE = "unlock_scale";
    static final String UNLOCK_STAGGER = "unlock_stagger";
    static final String UNLOCK_ANCHOR = "unlock_anchor";
    static final String UNLOCK_FADE = "unlock_fade";

    static final boolean DEF_ENABLED = true;
    static final int DEF_DURATION = 340;
    static final int DEF_BOUNCE = 50;
    static final int DEF_SCALE = 180;
    static final int DEF_STAGGER = 30;
    static final int DEF_ANCHOR = 10;
    static final int DEF_FADE = 150;

    // App unlock zoom
    static final String APP_ENABLED = "app_unlock_enabled";
    static final String APP_ZOOM_SCALE = "app_zoom_scale";
    static final String APP_ZOOM_DURATION = "app_zoom_duration";
    static final String APP_ZOOM_BOUNCE = "app_zoom_bounce";

    static final boolean DEF_APP_ENABLED = true;
    static final int DEF_APP_ZOOM_SCALE = 125;
    static final int DEF_APP_ZOOM_DURATION = 440;
    static final int DEF_APP_ZOOM_BOUNCE = 25;

    // Shade fly-in (One UI 8.5 + Tablet Pop-Over)
    static final String SHADE_QS = "shade_qs_enabled";
    static final String SHADE_NOTIF = "shade_notif_enabled";
    static final String SHADE_TABLET_SIDE = "shade_tablet_side_enabled";
    static final String SHADE_DROP = "shade_drop";
    static final String SHADE_SCALE = "shade_scale";

    static final boolean DEF_SHADE_QS = true;
    static final boolean DEF_SHADE_NOTIF = true;
    static final boolean DEF_SHADE_TABLET_SIDE = true;
    static final int DEF_SHADE_DROP = 36;
    static final int DEF_SHADE_SCALE = 92;

    // Screen Wake & Lock (iOS-style)
    static final String WAKE_ENABLED = "wake_enabled";
    static final String WAKE_DURATION = "wake_duration";
    static final String WAKE_BOUNCE = "wake_bounce";
    static final String WAKE_SCALE = "wake_scale";
    static final String WAKE_DROP = "wake_drop";
    static final String WAKE_STAGGER = "wake_stagger";

    static final boolean DEF_WAKE_ENABLED = true;
    static final int DEF_WAKE_DURATION = 420;
    static final int DEF_WAKE_BOUNCE = 45;
    static final int DEF_WAKE_SCALE = 90;
    static final int DEF_WAKE_DROP = 18;
    static final int DEF_WAKE_STAGGER = 35;

    static final String LOCK_ENABLED = "lock_enabled";
    static final String LOCK_DURATION = "lock_duration";
    static final String LOCK_SCALE = "lock_scale";
    static final String BOUNCER_ENABLED = "bouncer_enabled";

    static final boolean DEF_LOCK_ENABLED = true;
    static final int DEF_LOCK_DURATION = 340;
    static final int DEF_LOCK_SCALE = 94;
    static final boolean DEF_BOUNCER_ENABLED = true;

    // SystemUI Effects (Volume, Notifications, Back, QS Tiles)
    static final String VOLUME_ENABLED = "volume_enabled";
    static final String NOTIF_CARD_ENABLED = "notif_card_enabled";
    static final String BACK_GESTURE_ENABLED = "back_gesture_enabled";
    static final String QS_TILE_BOUNCE_ENABLED = "qs_tile_bounce_enabled";

    static final boolean DEF_VOLUME_ENABLED = true;
    static final boolean DEF_NOTIF_CARD_ENABLED = true;
    static final boolean DEF_BACK_GESTURE_ENABLED = true;
    static final boolean DEF_QS_TILE_BOUNCE_ENABLED = true;

    // Launcher iOS Animations
    static final String FOLDER_ENABLED = "folder_enabled";
    static final String FOLDER_DURATION = "folder_duration";
    static final String FOLDER_BOUNCE = "folder_bounce";
    static final String FOLDER_SCALE = "folder_scale";

    static final boolean DEF_FOLDER_ENABLED = true;
    static final int DEF_FOLDER_DURATION = 340;
    static final int DEF_FOLDER_BOUNCE = 55;
    static final int DEF_FOLDER_SCALE = 84;

    static final String APP_LAUNCH_ENABLED = "app_launch_enabled";
    static final String APP_LAUNCH_STIFFNESS = "app_launch_stiffness";
    static final String APP_LAUNCH_BOUNCE = "app_launch_bounce";

    static final boolean DEF_APP_LAUNCH_ENABLED = true;
    static final int DEF_APP_LAUNCH_STIFFNESS = 260;
    static final int DEF_APP_LAUNCH_BOUNCE = 40;

    static final String ICON_PRESS_ENABLED = "icon_press_enabled";
    static final String APPLIST_ENABLED = "applist_enabled";
    static final String RECENTS_ENABLED = "recents_enabled";
    static final String TASKBAR_ENABLED = "taskbar_enabled";

    static final boolean DEF_ICON_PRESS_ENABLED = true;
    static final boolean DEF_APPLIST_ENABLED = true;
    static final boolean DEF_RECENTS_ENABLED = true;
    static final boolean DEF_TASKBAR_ENABLED = true;

    private Settings() {
    }

    static float dampingRatio(int bounce) {
        return 1.0f - ((Math.max(0, Math.min(100, bounce)) * 0.7f) / 100.0f);
    }

    static float stiffness(int durationMs, float dampingRatio) {
        float omega = 4.0f / ((Math.max(80, durationMs) * dampingRatio) / 1000.0f);
        return omega * omega;
    }
}
