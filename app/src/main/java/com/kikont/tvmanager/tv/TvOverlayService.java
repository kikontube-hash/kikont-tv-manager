package com.kikont.tvmanager.tv;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;

import com.kikont.tvmanager.security.QrCompanionServer;

public class TvOverlayService extends Service {

    private static volatile boolean isShowing = false;
    private WindowManager windowManager;
    private View overlayView;
    private ChatViewHelper chatHelper;

    private final BroadcastReceiver cmdReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String cmd = intent.getStringExtra(QrCompanionServer.EXTRA_COMMAND_TEXT);
            if (chatHelper != null && cmd != null) {
                chatHelper.executeExternalCommand(cmd);
            }
        }
    };

    public static void togglePopup(Context ctx) {
        if (!Settings.canDrawOverlays(ctx)) {
            Intent act = new Intent(ctx, PopupChatActivity.class);
            act.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(act);
            return;
        }
        Intent serviceIntent = new Intent(ctx, TvOverlayService.class);
        if (isShowing) {
            ctx.stopService(serviceIntent);
        } else {
            ctx.startService(serviceIntent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            chatHelper = new ChatViewHelper(this, this::stopSelf);
            overlayView = chatHelper.buildView();

            int type = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );

            windowManager.addView(overlayView, params);
            isShowing = true;

            IntentFilter filter = new IntentFilter(QrCompanionServer.ACTION_REMOTE_COMMAND);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(cmdReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(cmdReceiver, filter);
            }
        } catch (Exception e) {
            stopSelf();
            Intent act = new Intent(this, PopupChatActivity.class);
            act.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(act);
        }
    }

    @Override
    public void onDestroy() {
        isShowing = false;
        try { unregisterReceiver(cmdReceiver); } catch (Exception ignored) {}
        if (windowManager != null && overlayView != null) {
            try { windowManager.removeView(overlayView); } catch (Exception ignored) {}
        }
        if (chatHelper != null) chatHelper.destroy();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
