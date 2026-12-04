package com.vimedia.plugin.log;

import org.gradle.api.logging.StandardOutputListener;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 挂在 Gradle 替换后的 System.out / System.err 上。
 * 一行还没送进 OutputEventListener 之前就丢掉，命令行和 Android Studio 都看不到。
 */
final class StdoutTap implements StandardOutputListener {
    final String marker = "log-whitelist-stdout";
    final int version = LogWhitelistPlugin.VERSION;
    final StandardOutputListener delegate;
    volatile LogWhitelistHandler handler;
    private final AtomicInteger epoch = new AtomicInteger(1);
    private final ThreadLocal<Integer> seenEpoch = new ThreadLocal<Integer>();
    private final ThreadLocal<StringBuilder> pending = new ThreadLocal<StringBuilder>();
    private final ThreadLocal<boolean[]> dropTail = new ThreadLocal<boolean[]>();

    StdoutTap(StandardOutputListener delegate, LogWhitelistHandler handler) {
        this.delegate = delegate;
        this.handler = handler;
    }

    void bind(LogWhitelistHandler handler) {
        this.handler = handler;
        epoch.incrementAndGet();
    }

    @Override
    public void onOutput(CharSequence output) {
        if (output == null || output.length() == 0 || handler == null || delegate == null) {
            return;
        }
        resetIfNewBuild();
        StringBuilder buf = pending.get();
        buf.append(output);
        String all = buf.toString();
        boolean[] tail = dropTail.get();
        int start = 0;
        StringBuilder keep = null;
        int newline;
        while ((newline = all.indexOf('\n', start)) >= 0) {
            String line = all.substring(start, newline + 1);
            if (handler.keepStdoutLine(line, tail)) {
                if (keep == null) {
                    keep = new StringBuilder();
                }
                keep.append(line);
            }
            start = newline + 1;
        }
        buf.setLength(0);
        if (start < all.length()) {
            buf.append(all, start, all.length());
        }
        if (keep != null && keep.length() > 0) {
            delegate.onOutput(keep);
        }
    }

    private void resetIfNewBuild() {
        int current = epoch.get();
        Integer seen = seenEpoch.get();
        if (seen != null && seen.intValue() == current) {
            return;
        }
        seenEpoch.set(Integer.valueOf(current));
        pending.set(new StringBuilder());
        dropTail.set(new boolean[]{false});
    }
}
