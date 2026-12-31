package com.kikont.tvmanager.tv;

import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.FocusFinder;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.ComponentActivity;

public class TvRemoteNavigator {

    private static volatile boolean appInForeground = false;
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static void setAppInForeground(boolean foreground) {
        appInForeground = foreground;
    }

    public static boolean isAppInForeground() {
        return appInForeground;
    }

    public static void adjustTvVolume(Context ctx, String mode) {
        Context appCtx = ctx.getApplicationContext();
        mainHandler.post(() -> {
            try {
                AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                int dir = AudioManager.ADJUST_SAME;
                if ("VOL_UP".equals(mode)) dir = AudioManager.ADJUST_RAISE;
                else if ("VOL_DOWN".equals(mode)) dir = AudioManager.ADJUST_LOWER;
                else if ("MUTE".equals(mode)) dir = AudioManager.ADJUST_TOGGLE_MUTE;

                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
                am.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
            } catch (Exception e) {
                Toast.makeText(appCtx, "تعذر تغيير الصوت: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    public static void handleDpadOnActivity(Activity act, String key) {
        if (act == null || key == null) return;
        mainHandler.post(() -> {
            try {
                View decor = act.getWindow().getDecorView();
                if (!(decor instanceof ViewGroup)) return;
                ViewGroup root = (ViewGroup) decor;
                View current = act.getCurrentFocus();

                if ("BACK".equals(key)) {
                    if (act instanceof ComponentActivity) {
                        ((ComponentActivity) act).getOnBackPressedDispatcher().onBackPressed();
                    } else {
                        act.finish();
                    }
                    return;
                }

                if ("DPAD_CENTER".equals(key)) {
                    if (current != null) {
                        current.performClick();
                    }
                    return;
                }

                int direction = 0;
                if ("DPAD_UP".equals(key)) direction = View.FOCUS_UP;
                else if ("DPAD_DOWN".equals(key)) direction = View.FOCUS_DOWN;
                else if ("DPAD_LEFT".equals(key)) direction = View.FOCUS_LEFT;
                else if ("DPAD_RIGHT".equals(key)) direction = View.FOCUS_RIGHT;

                if (direction != 0) {
                    View next = FocusFinder.getInstance().findNextFocus(root, current, direction);
                    if (next == null && current == null) {
                        root.requestFocus(direction);
                    } else if (next != null) {
                        next.requestFocus();
                    }
                }
            } catch (Exception ignored) {}
        });
    }
}
