package androidx.core.content;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Process;

import java.io.File;

public final class ContextCompat {

    private ContextCompat() {
    }

    public static File getDataDir(Context context) {
        return context.getDataDir();
    }

    public static File[] getExternalFilesDirs(Context context, String type) {
        return context.getExternalFilesDirs(type);
    }

    public static File[] getExternalCacheDirs(Context context) {
        return context.getExternalCacheDirs();
    }

    public static Context createDeviceProtectedStorageContext(Context context) {
        return context.createDeviceProtectedStorageContext();
    }

    public static int checkSelfPermission(Context context, String permission) {
        return context.checkPermission(permission, Process.myPid(), Process.myUid());
    }

    public static Intent registerReceiver(Context context, BroadcastReceiver receiver, IntentFilter filter, String permission, Handler scheduler, int flags) {
        if (Build.VERSION.SDK_INT >= 26) return context.registerReceiver(receiver, filter, permission, scheduler, flags & 0x6);
        return context.registerReceiver(receiver, filter, permission, scheduler);
    }
}
