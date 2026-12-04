package com.vimedia.plugin.log;

import org.gradle.api.logging.StandardOutputListener;
import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class LogWhitelistHandlerTest {
    @Test
    public void coloredPrintlnMatchesVisiblePrefix() {
        String printed = "\u001B[32;2m开始删除目录：\n\tbuild\u001B[0m";
        Assert.assertEquals("开始删除目录：\tbuild", LogWhitelistHandler.normalize(printed));
        Assert.assertTrue(LogWhitelistHandler.suppressed(printed, Collections.singletonList("开始删除目录")));
    }

    @Test
    public void plainPrintlnStillMatches() {
        String printed = "dn-plugin :info---> hello";
        Assert.assertTrue(LogWhitelistHandler.suppressed(printed, Collections.singletonList("dn-plugin")));
        Assert.assertFalse(LogWhitelistHandler.suppressed(printed, Collections.singletonList("其他前缀")));
    }

    @Test
    public void coloredPrintlnWithEmbeddedNewlineDropsTailUntilReset() {
        List<String> prefixes = Collections.singletonList("开始删除目录");
        boolean[] tail = new boolean[]{false};
        Assert.assertFalse(LogWhitelistHandler.keepLine("\u001B[33;2m开始删除目录：\n", prefixes, tail));
        Assert.assertTrue(tail[0]);
        Assert.assertFalse(LogWhitelistHandler.keepLine("\tD:\\path\u001B[0m\n", prefixes, tail));
        Assert.assertFalse(tail[0]);
        Assert.assertTrue(LogWhitelistHandler.keepLine("dn-plugin :info---> keep\n", prefixes, tail));
    }

    @Test
    public void closedColorDoesNotSwallowNextLine() {
        List<String> prefixes = Collections.singletonList("开始删除目录");
        boolean[] tail = new boolean[]{false};
        Assert.assertFalse(LogWhitelistHandler.keepLine("\u001B[32;2m开始删除目录\u001B[0m\n", prefixes, tail));
        Assert.assertFalse(tail[0]);
        Assert.assertTrue(LogWhitelistHandler.keepLine("keep me\n", prefixes, tail));
    }

    @Test
    public void stdoutTapDropsColoredLayoutMapLines() {
        LogWhitelistHandler handler = new LogWhitelistHandler(null, null, null, true);
        handler.updatePrefixes(Arrays.asList("mLayoutMap 映射", "mLayoutMap 已存在映射"));
        final StringBuilder kept = new StringBuilder();
        StdoutTap tap = new StdoutTap(new StandardOutputListener() {
            @Override
            public void onOutput(CharSequence output) {
                kept.append(output);
            }
        }, handler);
        tap.onOutput("\u001B[33;2mmLayoutMap 映射：com.example.View  ->  a.b\u001B[0m\n");
        tap.onOutput("\u001B[33;2mmLayoutMap 已存在映射 key=com.example.View newValue=a.b oldValue=a.b\u001B[0m\n");
        tap.onOutput("KEEP_ME visible\n");
        Assert.assertEquals("KEEP_ME visible\n", kept.toString());
        Assert.assertEquals(2, handler.filtered.get());
    }

    @Test
    public void summaryLineIsKept() {
        String printed = "\u001B[32;2m[log-whitelist] 已过滤 1 条日志\u001B[0m";
        Assert.assertFalse(LogWhitelistHandler.suppressed(printed, Arrays.asList("[log-whitelist]", "已过滤")));
    }
}
