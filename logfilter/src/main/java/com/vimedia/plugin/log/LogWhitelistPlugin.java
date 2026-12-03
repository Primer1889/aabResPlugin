package com.vimedia.plugin.log;

import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.initialization.Settings;
import org.gradle.api.invocation.Gradle;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * 按 gradle/log-whitelist.txt 的前缀丢掉日志行。
 * 不调用 AGP API。Gradle 6.5（AGP 4.1）、7.5+（AGP 7.4+）和 Gradle 8（AGP 8）共用同一套日志挂钩。
 */
public class LogWhitelistPlugin implements Plugin<Settings> {
    static final String MARKER = "log-whitelist-plugin";
    static final int VERSION = 3;
    private static final Logger LOGGER = Logging.getLogger(LogWhitelistPlugin.class);

    @Override
    public void apply(Settings settings) {
        String enabled = readGradleProperty(settings, "enableLogWhitelist");
        File configFile = new File(settings.getRootDir(), "app/pluginConfig/common/log-whitelist.txt");
        // quiet 在 --quiet 下仍然可见。lifecycle 会被 Gradle 自己丢掉。
        LOGGER.quiet("[log-whitelist] enableLogWhitelist={}", enabled == null ? "<未设置>" : enabled);
        LOGGER.quiet("[log-whitelist] config={}", configFile.getAbsolutePath());
        if (!"true".equals(enabled)) {
            LOGGER.quiet("[log-whitelist] 未启用，不安装过滤");
            return;
        }
        List<String> prefixes = readPrefixes(configFile);
        LOGGER.quiet("[log-whitelist] prefixes ({}):", prefixes.size());
        for (String prefix : prefixes) {
            LOGGER.quiet("[log-whitelist]   {}", prefix);
        }
        Gradle gradle = settings.getGradle();
        final Object handler = install(gradle, prefixes);
        LOGGER.quiet("[log-whitelist] 已安装过滤");
        // buildFinished 里直接打印，控制台经常已经不再接收。
        // 只打标记，等下一条真正送出去的日志（BUILD SUCCESSFUL 前后）再写总结。
        gradle.buildFinished(result -> {
            if (handler instanceof LogWhitelistHandler) {
                ((LogWhitelistHandler) handler).reportFromBuildFinished();
            } else {
                Reflect.call(handler, "armReport");
            }
        });
    }

    /**
     * Gradle 6.8 起 Settings 才有 getProviders()。这里不能直接调用，否则 6.5 会在进方法时抛 NoSuchMethodError。
     * 命令行 -P 优先于工程和用户目录的 gradle.properties。
     */
    private static String readGradleProperty(Settings settings, String name) {
        String fromProvider = readProviderProperty(settings, name);
        if (fromProvider != null) {
            return fromProvider;
        }
        Gradle gradle = settings.getGradle();
        String fromStart = gradle.getStartParameter().getProjectProperties().get(name);
        if (fromStart != null && !fromStart.trim().isEmpty()) {
            return fromStart.trim();
        }
        String fromRoot = readPropertyFile(new File(settings.getRootDir(), "gradle.properties"), name);
        if (fromRoot != null) {
            return fromRoot;
        }
        return readPropertyFile(new File(gradle.getGradleUserHomeDir(), "gradle.properties"), name);
    }

    private static String readProviderProperty(Settings settings, String name) {
        try {
            Method getProviders = settings.getClass().getMethod("getProviders");
            Object providers = getProviders.invoke(settings);
            Object provider = providers.getClass().getMethod("gradleProperty", String.class).invoke(providers, name);
            Object present = provider.getClass().getMethod("isPresent").invoke(provider);
            if (!Boolean.TRUE.equals(present)) {
                return null;
            }
            Object value = provider.getClass().getMethod("get").invoke(provider);
            return value == null ? null : value.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readPropertyFile(File file, String name) {
        if (!file.isFile()) {
            return null;
        }
        Properties properties = new Properties();
        try (FileInputStream input = new FileInputStream(file)) {
            properties.load(input);
        } catch (Exception ignored) {
            return null;
        }
        String value = properties.getProperty(name);
        if (value == null) {
            return null;
        }
        value = value.trim();
        return value.isEmpty() ? null : value;
    }

    private static List<String> readPrefixes(File file) {
        if (!file.isFile()) {
            throw new GradleException("未找到日志过滤配置: " + file);
        }
        List<String> prefixes = new ArrayList<String>();
        try {
            for (String raw : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                prefixes.add(line);
            }
        } catch (GradleException e) {
            throw e;
        } catch (Exception e) {
            throw new GradleException("读取日志过滤配置失败: " + file, e);
        }
        return prefixes;
    }

    private static Object install(Gradle gradle, List<String> prefixes) {
        ClassLoader gradleClassLoader = gradle.getClass().getClassLoader();
        try {
            Class<?> managerClass = gradleClassLoader.loadClass(
                    "org.gradle.internal.logging.sink.OutputEventListenerManager");
            Object services = gradle.getClass().getMethod("getServices").invoke(gradle);
            Class<?> registryClass = gradleClassLoader.loadClass("org.gradle.internal.service.ServiceRegistry");
            Object manager = registryClass.getMethod("get", Class.class).invoke(services, managerClass);
            Field rendererField = managerClass.getDeclaredField("renderer");
            rendererField.setAccessible(true);
            Object current = rendererField.get(manager);

            Object original = current;
            if (current != null && Proxy.isProxyClass(current.getClass())) {
                Object existing = Proxy.getInvocationHandler(current);
                Object marker = Reflect.readField(existing, "marker");
                if (MARKER.equals(marker) && Integer.valueOf(VERSION).equals(Reflect.readField(existing, "version"))) {
                    Reflect.call(existing, "updatePrefixes", prefixes);
                    Reflect.call(existing, "resetCount");
                    Reflect.call(existing, "discardAll");
                    Reflect.call(existing, "attach", gradle);
                    installSide(gradleClassLoader, managerClass, manager, prefixes);
                    return existing;
                }
                if (MARKER.equals(marker) || "console-log-whitelist".equals(marker)) {
                    original = Reflect.readField(existing, "delegate");
                }
            }

            Object broadcaster = managerClass.getMethod("getBroadcaster").invoke(manager);
            LogWhitelistHandler created = new LogWhitelistHandler(gradleClassLoader, original, broadcaster);
            created.attach(gradle);
            created.updatePrefixes(prefixes);
            Class<?> listenerClass = gradleClassLoader.loadClass(
                    "org.gradle.internal.logging.events.OutputEventListener");
            Object proxy = Proxy.newProxyInstance(
                    listenerClass.getClassLoader(),
                    new Class<?>[]{listenerClass},
                    created);
            setFinalField(manager, rendererField, proxy);
            if (rendererField.get(manager) != proxy) {
                throw new GradleException("替换 OutputEventListenerManager.renderer 失败");
            }
            installSide(gradleClassLoader, managerClass, manager, prefixes);
            return created;
        } catch (GradleException e) {
            throw e;
        } catch (Exception e) {
            throw new GradleException("安装日志过滤失败", e);
        }
    }

    /**
     * Android Studio / Tooling API 走的是 other，不经过 renderer。
     * 不包这一层时，IDE 里的构建日志看起来像没有过滤。
     */
    private static void installSide(ClassLoader gradleClassLoader, Class<?> managerClass, Object manager, List<String> prefixes) {
        try {
            Field otherField = managerClass.getDeclaredField("other");
            otherField.setAccessible(true);
            Object other = otherField.get(manager);
            if (other == null) {
                return;
            }
            if (Proxy.isProxyClass(other.getClass())) {
                Object existing = Proxy.getInvocationHandler(other);
                if (MARKER.equals(Reflect.readField(existing, "marker"))) {
                    Reflect.call(existing, "updatePrefixes", prefixes);
                    return;
                }
            }
            Class<?> listenerClass = gradleClassLoader.loadClass(
                    "org.gradle.internal.logging.events.OutputEventListener");
            LogWhitelistHandler side = new LogWhitelistHandler(gradleClassLoader, other, null, false);
            side.updatePrefixes(prefixes);
            Object proxy = Proxy.newProxyInstance(
                    listenerClass.getClassLoader(),
                    new Class<?>[]{listenerClass},
                    side);
            managerClass.getMethod("setListener", listenerClass).invoke(manager, proxy);
        } catch (Exception ignored) {
        }
    }

    private static void setFinalField(Object target, Field field, Object value) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field unsafeField = unsafeClass.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        long offset = (Long) unsafeClass.getMethod("objectFieldOffset", Field.class).invoke(unsafe, field);
        unsafeClass.getMethod("putObject", Object.class, long.class, Object.class)
                .invoke(unsafe, target, offset, value);
    }
}
