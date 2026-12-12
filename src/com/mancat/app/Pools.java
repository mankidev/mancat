package com.mancat.app;

import java.util.concurrent.ThreadFactory;

public final class Pools {

    private Pools() {
    }

    public static ThreadFactory low(String name) {
        return r -> {
            Thread t = new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                r.run();
            }, name);
            t.setDaemon(true);
            return t;
        };
    }
}
