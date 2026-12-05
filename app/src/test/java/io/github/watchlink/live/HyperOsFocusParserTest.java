package io.github.watchlink.live;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * The HyperOS focus payload is untrusted input from any app on the device, so the parser must be
 * total and must never invent a card from a value it does not understand.
 */
public class HyperOsFocusParserTest {
    private static final String BASE = "com.example.takeout";

    private static String payload(String body) {
        return "{\"param_v2\":" + body + "}";
    }

    @Test public void documentedBaseInfoBecomesAWatchCard() {
        LiveWindowPayload card = HyperOsFocusParser.parse("focus:1", BASE, "外卖",
                payload("{\"protocol\":1,\"business\":\"takeout\",\"baseInfo\":"
                        + "{\"title\":\"待取餐\",\"content\":\"3号柜台\"}}"), 2);
        assertNotNull(card);
        assertEquals("待取餐", card.title());
        assertEquals("3号柜台", card.text());
        assertEquals(base(), card.packageName());
        assertEquals(LiveWindowPayload.EVENT_PICK_UP, card.eventType());
        assertEquals(LiveWindowPayload.OP_CREATE, card.operation());
        assertEquals(LiveWindowPayload.SOURCE_DAEMON, card.source());
    }

    @Test public void legacyTopLevelTitleAndContentStillParse() {
        LiveWindowPayload card = HyperOsFocusParser.parse("focus:2", BASE, "打车",
                "{\"title\":\"司机已接单\",\"content\":\"3 分钟到达\"}", 2);
        assertNotNull(card);
        assertEquals("司机已接单", card.title());
        assertEquals("3 分钟到达", card.text());
    }

    @Test public void frontTitleIsUsedWhenNeitherContentNorTopLevelTitleExists() {
        LiveWindowPayload card = HyperOsFocusParser.parse("focus:3", BASE, "充电",
                payload("{\"baseInfo\":{\"frontTitle\":\"充电中\",\"title\":\"24%\"}}"), 2);
        assertNotNull(card);
        assertEquals("24%", card.title());
        assertEquals("充电中", card.text());
    }

    @Test public void cancelledIslandClosesInsteadOfUpdating() {
        LiveWindowPayload card = HyperOsFocusParser.parse("focus:4", BASE, "外卖",
                "{\"cancel\":true,\"title\":\"x\",\"content\":\"y\"}", 2);
        assertNotNull(card);
        assertEquals(LiveWindowPayload.OP_CLOSE, card.operation());
        assertEquals("", card.title());
    }

    @Test public void payloadWithoutUsableTextProducesNoCard() {
        assertNull(HyperOsFocusParser.parse("focus:5", BASE, "外卖", payload("{\"protocol\":1}"), 2));
        assertNull(HyperOsFocusParser.parse("focus:6", BASE, "外卖", payload("{\"baseInfo\":{}}"), 2));
        assertNull(HyperOsFocusParser.parse("focus:7", BASE, "外卖", payload("{}"), 2));
    }

    @Test public void excludedPackagesNeverProduceAWatchCard() {
        String body = payload("{\"baseInfo\":{\"title\":\"a\",\"content\":\"b\"}}");
        assertNull(HyperOsFocusParser.parse("focus:8", "com.xiaomi.market", "商店", body, 2));
        assertNull(HyperOsFocusParser.parse("focus:9", "com.android.deskclock", "时钟", body, 2));
        assertNull(HyperOsFocusParser.parse("focus:a", "com.huawei.health", "运动健康", body, 2));
        assertNull(HyperOsFocusParser.parse("focus:b", io.github.watchlink.BuildConfig.APPLICATION_ID,
                "本模块", body, 2));
        assertTrue(HyperOsFocusParser.isExcludedPackage(null));
        // The module must exclude itself regardless of the build's own applicationId.
        assertTrue(HyperOsFocusParser.isExcludedPackage(io.github.watchlink.BuildConfig.APPLICATION_ID));
    }

    @Test public void malformedAndHostilePayloadsAreRejectedWithoutThrowing() {
        assertNull(HyperOsFocusParser.parse("focus:c", BASE, "x", null, 2));
        assertNull(HyperOsFocusParser.parse("focus:d", BASE, "x", "", 2));
        assertNull(HyperOsFocusParser.parse("focus:e", BASE, "x", "not json", 2));
        assertNull(HyperOsFocusParser.parse("focus:f", BASE, "x", "[1,2,3]", 2));
        assertNull(HyperOsFocusParser.parse("focus:g", BASE, "x", "{", 2));
        assertNull(HyperOsFocusParser.parse("focus:h", BASE, "x", "{\"title\":}", 2));
        assertNull(HyperOsFocusParser.parse("focus:i", BASE, "x", "{\"title\":123}", 2));
        // Deeply nested payloads must be refused by SimpleJson's depth guard, not crash the caller.
        assertNull(HyperOsFocusParser.parse("focus:j", BASE, "x", "[".repeat(64) + "]".repeat(64), 2));
    }

    @Test public void oversizePayloadIsRefusedBeforeAnyParsingWork() {
        String huge = "{\"param_v2\":{\"baseInfo\":{\"title\":\"" + "a".repeat(
                HyperOsFocusParser.MAX_PAYLOAD_BYTES * 4) + "\"}}}";
        assertFalse(HyperOsFocusParser.isFocusPayload(huge));
        assertNull(HyperOsFocusParser.parse("focus:k", BASE, "x", huge, 2));
    }

    @Test public void focusPayloadDetectorAcceptsOnlyObjectsWithTolerableWhitespace() {
        assertTrue(HyperOsFocusParser.isFocusPayload("{}"));
        assertTrue(HyperOsFocusParser.isFocusPayload("  \n\t{\"a\":1}"));
        assertFalse(HyperOsFocusParser.isFocusPayload(""));
        assertFalse(HyperOsFocusParser.isFocusPayload("   "));
        assertFalse(HyperOsFocusParser.isFocusPayload("null"));
        assertFalse(HyperOsFocusParser.isFocusPayload("42"));
    }

    @Test public void unknownBusinessFallsBackToNeutralQueuePresentation() {
        LiveWindowPayload card = HyperOsFocusParser.parse("focus:l", BASE, "某应用",
                payload("{\"business\":\"something_new\",\"baseInfo\":{\"title\":\"t\",\"content\":\"c\"}}"), 2);
        assertNotNull(card);
        assertEquals(LiveWindowPayload.EVENT_QUEUE, card.eventType());
    }

    @Test public void progressIsPropagatedWhenPresent() {
        LiveWindowPayload card = HyperOsFocusParser.parse("focus:m", BASE, "下载",
                payload("{\"business\":\"download\",\"progress\":42,"
                        + "\"baseInfo\":{\"title\":\"下载中\",\"content\":\"42%\"}}"), 2);
        assertNotNull(card);
        assertEquals(42, card.progress());
    }

    @Test public void documentedExtraKeysAreTheOnesRead() {
        assertEquals("miui.focus.param", HyperOsFocusParser.EXTRA_FOCUS_PARAM);
        assertEquals(3072, HyperOsFocusParser.MAX_PAYLOAD_BYTES);
    }

    private static String base() { return "com.example.takeout"; }
}
