package dev.flexy.fluidmotion;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;

final class RemoteSettings {
    private static Handler handler;
    private static volatile Bundle values = new Bundle();

    private RemoteSettings() {
    }

    static Bundle get() {
        return values;
    }

    static synchronized void watch() {
        if (handler != null) {
            return;
        }
        try {
            Context ctx = (Context) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null);
            if (ctx == null) {
                return;
            }
            HandlerThread thread = new HandlerThread("FluidMotionSettings");
            thread.start();
            handler = new Handler(thread.getLooper());
            final ContentResolver resolver = ctx.getContentResolver();
            final Runnable fetch = () -> {
                try {
                    Bundle b = resolver.call(Settings.URI, SettingsProvider.METHOD_GET, null, null);
                    values = b != null ? b : new Bundle();
                } catch (Throwable t) {
                    XLog.e("settings unavailable", t);
                }
            };
            resolver.registerContentObserver(Settings.URI, false, new ContentObserver(handler) {
                @Override
                public void onChange(boolean selfChange) {
                    fetch.run();
                }
            });
            handler.post(fetch);
        } catch (Throwable t) {
            XLog.e("settings watch", t);
        }
    }
}
