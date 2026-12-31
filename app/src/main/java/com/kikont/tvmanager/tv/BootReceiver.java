package com.kikont.tvmanager.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        // خدمة Accessibility تعيد الاتصال تلقائياً عند الإقلاع؛
        // هنا نضمن تهيئة السياق دون استهلاك الذاكرة أو حدوث حظر في أندرويد 14+.
    }
}
