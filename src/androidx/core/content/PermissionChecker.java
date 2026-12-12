package androidx.core.content;

import android.content.Context;

public final class PermissionChecker {

    private PermissionChecker() {
    }

    public static int checkSelfPermission(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == 0 ? 0 : -1;
    }
}
