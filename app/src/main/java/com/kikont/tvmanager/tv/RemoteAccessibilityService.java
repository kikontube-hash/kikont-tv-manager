package com.kikont.tvmanager.tv;

import android.accessibilityservice.AccessibilityService;
import android.os.Build;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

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

    public static boolean performRemoteAction(String action) {
        RemoteAccessibilityService svc = instance;
        if (svc == null || action == null) return false;
        switch (action) {
            case "BACK":
                return svc.performGlobalAction(GLOBAL_ACTION_BACK);
            case "HOME":
                return svc.performGlobalAction(GLOBAL_ACTION_HOME);
            case "RECENTS":
                return svc.performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "DPAD_CENTER":
                return svc.clickFocusedNode();
            case "DPAD_DOWN":
            case "DPAD_RIGHT":
                return svc.moveFocusOrScroll(true);
            case "DPAD_UP":
            case "DPAD_LEFT":
                return svc.moveFocusOrScroll(false);
            default:
                return false;
        }
    }

    private boolean clickFocusedNode() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused == null) focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (focused != null) {
                return focused.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
        } catch (Exception ignored) {}
        return false;
    }

    private boolean moveFocusOrScroll(boolean forward) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    int dir = forward ? ViewDirection.FORWARD : ViewDirection.BACKWARD;
                    if (dir == ViewDirection.FORWARD) {
                        if (focused.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true;
                    } else {
                        if (focused.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true;
                    }
                }
            }
            return root.performAction(forward
                    ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        } catch (Exception ignored) {}
        return false;
    }

    private static class ViewDirection {
        static final int FORWARD = 1;
        static final int BACKWARD = 2;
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
