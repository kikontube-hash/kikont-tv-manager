package com.kikont.tvmanager.tv;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import com.kikont.tvmanager.security.KeyVault;

public class RemoteAccessibilityService extends AccessibilityService {

    public interface KeyCaptureListener {
        void onKeyCaptured(int keyCode);
    }

    private static volatile RemoteAccessibilityService instance;
    private static volatile KeyCaptureListener captureListener;
    private long lastPressTime = 0;

    public static boolean isServiceEnabled() {
        return instance != null;
    }

    public static void setKeyCaptureListener(KeyCaptureListener listener) {
        captureListener = listener;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) {
            return super.onKeyEvent(event);
        }
        int code = event.getKeyCode();

        if (captureListener != null) {
            KeyCaptureListener l = captureListener;
            captureListener = null;
            l.onKeyCaptured(code);
            return true;
        }

        KeyVault vault = new KeyVault(this);
        if (code == vault.getRemoteKeyCode()) {
            if (vault.isDoublePressMode()) {
                long now = System.currentTimeMillis();
                if (now - lastPressTime <= 500) {
                    lastPressTime = 0;
                    TvOverlayService.togglePopup(this);
                    return true;
                }
                lastPressTime = now;
                return false;
            } else {
                TvOverlayService.togglePopup(this);
                return true;
            }
        }
        return super.onKeyEvent(event);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }
}
