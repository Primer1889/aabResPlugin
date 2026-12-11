package com.vimedia.plugin.log;

import org.gradle.api.invocation.Gradle;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

final class LogWhitelistHandler implements InvocationHandler {
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[\\d;]*[A-Za-z]");

    final String marker = LogWhitelistPlugin.MARKER;
    final int version = LogWhitelistPlugin.VERSION;
    final ClassLoader gradleClassLoader;
    final Object delegate;
    final Object broadcaster;
    volatile Gradle gradle;
    final AtomicReference<List<String>> prefixesRef =
            new AtomicReference<List<String>>(Collections.<String>emptyList());
    final ThreadLocal<LineBuf> buffers = new ThreadLocal<LineBuf>();
    final Set<LineBuf> allBufs = ConcurrentHashMap.newKeySet();
    final Set<Object> allowedProgress = ConcurrentHashMap.newKeySet();
    final AtomicInteger filtered = new AtomicInteger();
    final boolean countDrops;
    final ThreadLocal<Boolean> emitting = new ThreadLocal<Boolean>();
    final AtomicBoolean arm = new AtomicBoolean();
    final AtomicBoolean reported = new AtomicBoolean();

    LogWhitelistHandler(ClassLoader gradleClassLoader, Object delegate, Object broadcaster) {
        this(gradleClassLoader, delegate, broadcaster, true);
    }

    LogWhitelistHandler(ClassLoader gradleClassLoader, Object delegate, Object broadcaster, boolean countDrops) {
        this.gradleClassLoader = gradleClassLoader;
        this.delegate = delegate;
        this.broadcaster = broadcaster;
        this.countDrops = countDrops;
    }

    private void count(int n) {
        if (countDrops && n > 0) {
            filtered.addAndGet(n);
        }
    }

    public void attach(Gradle gradle) {
        this.gradle = gradle;
    }

    public void armReport() {
        arm.set(true);
    }

    /**
     * Gradle 6.5 的 BUILD SUCCESSFUL 是最后一条日志，嵌在监听器里再发总结不会显示。
     * 在 buildFinished 里用 StyledTextOutputFactory 打，和 Gradle 自己的结果行同一条输出通路。
     */
    public void reportFromBuildFinished() {
        arm.set(true);
        if (!reported.compareAndSet(false, true)) {
            return;
        }
        if (!writeSummaryDirect()) {
            reported.set(false);
        }
    }

    public void updatePrefixes(List<String> prefixes) {
        prefixesRef.set(Collections.unmodifiableList(new ArrayList<String>(prefixes)));
    }

    public void resetCount() {
        filtered.set(0);
        arm.set(false);
        reported.set(false);
    }

    public void discardAll() {
        for (LineBuf buf : allBufs) {
            synchronized (buf) {
                buf.events.clear();
                buf.text.setLength(0);
                buf.dropColorTail = false;
            }
        }
        allowedProgress.clear();
    }

    public void report(Gradle ignored) {
        for (String line : summaryLines()) {
            emit(line);
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) {
        String name = method.getName();
        if ("onOutput".equals(name)) {
            onOutput(args[0]);
            return null;
        }
        if ("equals".equals(name)) {
            return proxy == args[0];
        }
        if ("hashCode".equals(name)) {
            return System.identityHashCode(proxy);
        }
        if ("toString".equals(name)) {
            return "LogWhitelistListener";
        }
        return null;
    }

    private void onOutput(Object event) {
        if (Boolean.TRUE.equals(emitting.get())) {
            forward(event);
            return;
        }
        if (shouldReport(event)) {
            report(gradle);
        }
        try {
            String type = event.getClass().getName();
            if (type.equals("org.gradle.internal.logging.events.LogEvent")) {
                onLog(event);
                return;
            }
            if (type.equals("org.gradle.internal.logging.events.ProgressStartEvent")) {
                onProgressStart(event);
                return;
            }
            if (type.equals("org.gradle.internal.logging.events.ProgressEvent")
                    || type.equals("org.gradle.internal.logging.events.ProgressCompleteEvent")) {
                onProgressFollowup(event);
                return;
            }
            if (type.equals("org.gradle.internal.logging.events.StyledTextOutputEvent")) {
                LineBuf buf = buffer();
                synchronized (buf) {
                    buf.events.add(event);
                    buf.text.append(styledText(event));
                }
                flush(buf, false);
                return;
            }
            if (type.equals("org.gradle.internal.logging.events.EndOutputEvent")) {
                flushAll(true);
            }
            forward(event);
        } catch (Throwable ignored) {
            forward(event);
        }
    }

    private void onLog(Object event) {
        StringBuilder blob = new StringBuilder();
        Object message = Reflect.call(event, "getMessage");
        if (message != null) {
            blob.append(message);
        }
        Object throwable = Reflect.call(event, "getThrowable");
        if (throwable instanceof Throwable) {
            blob.append('\n');
            java.io.StringWriter writer = new java.io.StringWriter();
            ((Throwable) throwable).printStackTrace(new java.io.PrintWriter(writer));
            blob.append(writer);
        }
        String first = null;
        int lines = 0;
        for (String line : blob.toString().split("\\r?\\n", -1)) {
            if (line.trim().isEmpty()) {
                continue;
            }
            lines++;
            if (first == null) {
                first = line;
            }
        }
        if (suppressed(first)) {
            count(Math.max(lines, 1));
            return;
        }
        forward(event);
    }

    private void onProgressStart(Object event) {
        Object header = Reflect.call(event, "getLoggingHeader");
        if (header == null) {
            header = Reflect.call(event, "getDescription");
        }
        Object status = Reflect.call(event, "getStatus");
        String statusText = status == null ? "" : status.toString();
        String line = header == null ? statusText : "> " + header + (statusText.isEmpty() ? "" : " " + statusText);
        if (suppressed(line) || suppressed(header == null ? null : header.toString()) || suppressed(statusText)) {
            count(1);
            return;
        }
        Object id = Reflect.call(event, "getProgressOperationId");
        if (id != null) {
            allowedProgress.add(id);
        }
        forward(event);
    }

    private void onProgressFollowup(Object event) {
        Object id = Reflect.call(event, "getProgressOperationId");
        if (id != null && !allowedProgress.contains(id)) {
            return;
        }
        Object status = Reflect.call(event, "getStatus");
        if (suppressed(status == null ? null : status.toString())) {
            count(1);
            return;
        }
        forward(event);
        if (id != null && event.getClass().getName().endsWith("ProgressCompleteEvent")) {
            allowedProgress.remove(id);
        }
    }

    private void flushAll(boolean flushTail) {
        for (LineBuf buf : allBufs) {
            flush(buf, flushTail);
        }
    }

    private LineBuf buffer() {
        LineBuf buf = buffers.get();
        if (buf == null) {
            buf = new LineBuf();
            buffers.set(buf);
            allBufs.add(buf);
        }
        return buf;
    }

    private void flush(LineBuf buf, boolean flushTail) {
        synchronized (buf) {
            String concat = buf.text.toString();
            if (concat.isEmpty()) {
                return;
            }
            int limit = concat.length();
            if (!flushTail) {
                int lastNl = concat.lastIndexOf('\n');
                if (lastNl < 0) {
                    return;
                }
                limit = lastNl + 1;
            }
            List<int[]> ranges = new ArrayList<int[]>();
            List<String> lines = new ArrayList<String>();
            int start = 0;
            while (start < limit) {
                int nl = concat.indexOf('\n', start);
                int end = (nl < 0 || nl >= limit) ? limit : nl + 1;
                ranges.add(new int[]{start, end});
                lines.add(concat.substring(start, end));
                start = end;
            }
            boolean[] dropTail = new boolean[]{buf.dropColorTail};
            boolean[] keep = new boolean[lines.size()];
            List<String> prefixes = prefixesRef.get();
            for (int r = 0; r < lines.size(); r++) {
                keep[r] = keepLine(lines.get(r), prefixes, dropTail);
                if (!keep[r]) {
                    count(1);
                }
            }
            buf.dropColorTail = dropTail[0];
            List<Object> events = buf.events;
            String[] texts = new String[events.size()];
            for (int i = 0; i < events.size(); i++) {
                texts[i] = styledText(events.get(i));
            }
            int cursor = 0;
            List<Object> keepEvents = new ArrayList<Object>();
            StringBuilder keepText = new StringBuilder();
            for (int i = 0; i < events.size(); i++) {
                int from = cursor;
                int to = cursor + texts[i].length();
                cursor = to;
                if (from >= limit) {
                    keepEvents.add(events.get(i));
                    keepText.append(texts[i]);
                    continue;
                }
                boolean hit = false;
                for (int r = 0; r < ranges.size(); r++) {
                    int lineFrom = ranges.get(r)[0];
                    int lineTo = ranges.get(r)[1];
                    if (to <= lineFrom || from >= lineTo) {
                        continue;
                    }
                    if (keep[r]) {
                        hit = true;
                        break;
                    }
                }
                if (hit) {
                    forward(events.get(i));
                }
            }
            buf.events.clear();
            buf.events.addAll(keepEvents);
            buf.text.setLength(0);
            buf.text.append(keepText);
        }
    }

    private static String styledText(Object event) {
        Object spans = Reflect.call(event, "getSpans");
        if (!(spans instanceof List) || ((List<?>) spans).isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (Object span : (List<?>) spans) {
            Object part = Reflect.call(span, "getText");
            if (part != null) {
                text.append(part);
            }
        }
        return text.toString();
    }

    private boolean suppressed(String raw) {
        return suppressed(raw, prefixesRef.get());
    }

    /**
     * System.out.println 的原文会原样进日志事件。带颜色的输出在正文前有 CSI 码，
     * 例如 {@code \033[32;2m}，控制台显示时看不出来。先剥掉再按前缀判断。
     * 正文里如果还有换行，Gradle 会拆成多行；颜色码还没结束时，后面的行一起丢掉。
     */
    boolean keepStdoutLine(String raw, boolean[] dropTail) {
        boolean keep = keepLine(raw, prefixesRef.get(), dropTail);
        if (!keep) {
            count(1);
        }
        return keep;
    }

    static boolean keepLine(String raw, List<String> prefixes, boolean[] dropTail) {
        if (dropTail[0] && !startsNewColor(raw)) {
            if (hasColorReset(raw)) {
                dropTail[0] = false;
            }
            return false;
        }
        dropTail[0] = false;
        if (!suppressed(raw, prefixes)) {
            return true;
        }
        if (opensUnclosedColor(raw)) {
            dropTail[0] = true;
        }
        return false;
    }

    static boolean suppressed(String raw, List<String> prefixes) {
        String line = normalize(raw);
        if (line.isEmpty() || line.startsWith("[log-whitelist]")) {
            return false;
        }
        for (String prefix : prefixes) {
            if (prefix != null && !prefix.isEmpty() && line.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        return ANSI.matcher(raw).replaceAll("").replace("\r", "").replace("\n", "").trim();
    }

    private static boolean startsNewColor(String raw) {
        if (raw == null) {
            return false;
        }
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r') {
                i++;
                continue;
            }
            break;
        }
        return raw.startsWith("\u001B[", i);
    }

    private static boolean hasColorReset(String raw) {
        return raw != null && (raw.contains("\u001B[0m") || raw.contains("\u001B[m"));
    }

    private static boolean opensUnclosedColor(String raw) {
        return raw != null && raw.contains("\u001B[") && !hasColorReset(raw);
    }

    private void forward(Object event) {
        Reflect.call(delegate, "onOutput", event);
    }

    private boolean shouldReport(Object event) {
        if (reported.get()) {
            return false;
        }
        if (!arm.get() && !isBuildResult(eventText(event))) {
            return false;
        }
        return reported.compareAndSet(false, true);
    }

    private static boolean isBuildResult(String raw) {
        if (raw == null) {
            return false;
        }
        String line = raw.replace("\r", "").replace("\n", "").trim();
        if (!(line.startsWith("BUILD ") || line.startsWith("CONFIGURE "))) {
            return false;
        }
        return line.contains("SUCCESSFUL") || line.contains("FAILED");
    }

    private String eventText(Object event) {
        String type = event.getClass().getName();
        if (type.endsWith("StyledTextOutputEvent")) {
            return styledText(event);
        }
        if (type.endsWith("LogEvent")) {
            Object message = Reflect.call(event, "getMessage");
            return message == null ? null : message.toString();
        }
        return null;
    }

    private void emit(String message) {
        Object event = quietLogEvent(message);
        if (event == null) {
            return;
        }
        emitting.set(Boolean.TRUE);
        try {
            if (broadcaster != null) {
                Reflect.call(broadcaster, "onOutput", event);
            } else {
                forward(event);
            }
        } finally {
            emitting.remove();
        }
    }

    private boolean writeSummaryDirect() {
        if (gradle == null) {
            return false;
        }
        try {
            Object services = gradle.getClass().getMethod("getServices").invoke(gradle);
            Class<?> factoryClass = gradleClassLoader.loadClass(
                    "org.gradle.internal.logging.text.StyledTextOutputFactory");
            Class<?> registryClass = gradleClassLoader.loadClass("org.gradle.internal.service.ServiceRegistry");
            Object factory = registryClass.getMethod("get", Class.class).invoke(services, factoryClass);
            Class<?> logLevelClass = gradleClassLoader.loadClass("org.gradle.api.logging.LogLevel");
            Object quiet = logLevelClass.getField("QUIET").get(null);
            Object output = factory.getClass().getMethod("create", String.class, logLevelClass)
                    .invoke(factory, "log-whitelist", quiet);
            java.lang.reflect.Method println = output.getClass().getMethod("println", Object.class);
            for (String line : summaryLines()) {
                println.invoke(output, line);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private List<String> summaryLines() {
        flushAll(true);
        List<String> lines = new ArrayList<String>();
        List<String> prefixes = prefixesRef.get();
        lines.add("[log-whitelist] prefixes (" + prefixes.size() + "):");
        for (String prefix : prefixes) {
            lines.add("[log-whitelist]   " + prefix);
        }
        String agp = detectAgp(gradle);
        String message = "[log-whitelist] 已过滤 " + filtered.get() + " 条日志";
        if (agp != null) {
            message += "（AGP " + agp + "）";
            if (!agp.startsWith("4.") && !agp.startsWith("7.") && !agp.startsWith("8.")) {
                message += "，当前只验证过 AGP 4.x、7.x 和 8.x";
            }
        }
        lines.add(message);
        return lines;
    }

    private Object quietLogEvent(String message) {
        try {
            Class<?> logLevelClass = gradleClassLoader.loadClass("org.gradle.api.logging.LogLevel");
            Object quiet = logLevelClass.getField("QUIET").get(null);
            Class<?> logEventClass = gradleClassLoader.loadClass("org.gradle.internal.logging.events.LogEvent");
            return logEventClass.getConstructor(
                    long.class, String.class, logLevelClass, String.class, Throwable.class)
                    .newInstance(System.currentTimeMillis(), "log-whitelist", quiet, message, null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String detectAgp(Gradle gradle) {
        try {
            ClassLoader classLoader = gradle.getRootProject().getBuildscript().getClassLoader();
            if (classLoader == null) {
                return null;
            }
            Class<?> version = classLoader.loadClass("com.android.Version");
            Object value = version.getField("ANDROID_GRADLE_PLUGIN_VERSION").get(null);
            return value == null ? null : value.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
