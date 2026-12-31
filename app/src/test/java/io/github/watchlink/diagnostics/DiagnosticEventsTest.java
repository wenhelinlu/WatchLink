package io.github.watchlink.diagnostics;

import java.util.ArrayDeque;
import org.junit.Test;
import static org.junit.Assert.*;

public final class DiagnosticEventsTest {
    /**
     * Every event the HyperOS clock adapter can emit must survive the export allowlist. If one is
     * missing the host section exports empty and the failure is invisible — which is exactly the
     * symptom that made the first HyperOS bug report undiagnosable.
     */
    @Test public void hyperOsClockAdapterEventsAreAlwaysExportable() {
        for (String event : new String[]{
                "REMINDER_INSTALL_BEGIN", "HYPEROS_CLOCK_ADAPTER_READY",
                "HYPEROS_CLOCK_ADAPTER_UNAVAILABLE", "HYPEROS_CLOCK_SYMBOLS_UNAVAILABLE",
                "HYPEROS_CLOCK_DELIVERY_READY", "HYPEROS_CLOCK_PENDING_REPLAY",
                "HYPEROS_CLOCK_PENDING_EXPIRED", "HYPEROS_CLOCK_OCCURRENCE_UNAVAILABLE",
                "HYPEROS_CLOCK_OCCURRENCE_READ_FAILED", "HYPEROS_CLOCK_OCCURRENCE_INVALID",
                "HYPEROS_CLOCK_ACTION_BINDING_UNAVAILABLE", "HYPEROS_CLOCK_ACTION_UNSUPPORTED",
                "HYPEROS_CLOCK_ACTION_APPLIED", "HYPEROS_CLOCK_ACTION_FAILED",
                "HYPEROS_CLOCK_INVENTORY_UNAVAILABLE", "HYPEROS_CLOCK_RESCHEDULE_UNAVAILABLE",
                "HYPEROS_CLOCK_QUEUE_FULL", "DAEMON_FOCUS_LIVE"}) {
            assertEquals(event, DiagnosticEvents.event(event));
        }
    }

    @Test public void hyperOsTimerEventsAreExportable() {
        for (String event : new String[]{"HYPEROS_TIMER_READY", "HYPEROS_TIMER_UNAVAILABLE", "HYPEROS_TIMER_CARD",
                "HYPEROS_TIMER_RING", "HYPEROS_TIMER_RING_END", "HYPEROS_TIMER_ACTION",
                "HYPEROS_TIMER_RESTART", "HYPEROS_TIMER_ALERT_UNAVAILABLE"}) {
            assertEquals(event, DiagnosticEvents.event(event));
        }
    }

    @Test public void wechatCallBridgeEventsAndFieldsAreExportableWithoutNotificationContent() {
        for (String event : new String[]{
                "WECHAT_CALL_BRIDGE_READY", "WECHAT_CALL_BRIDGE_UNAVAILABLE",
                "WECHAT_CALL_BRIDGE_REJECTED", "WECHAT_CALL_COMMAND",
                "WECHAT_CALL_COMMAND_FAILED", "WECHAT_CALL_DETECTED",
                "WECHAT_CALL_SEND_FAILED", "WECHAT_CALL_APP_STATE",
                "WECHAT_CALL_APP_REJECTED", "WECHAT_CALL_TELECOM",
                "WECHAT_CALL_TELECOM_FAILED"}) {
            assertEquals(event, DiagnosticEvents.event(event));
        }
        assertEquals("WECHAT_CALL_BRIDGE_READY",
                DiagnosticEvents.event("WECHAT_CALL_BRIDGE_READY version=private"));
        assertEquals("WECHAT_CALL_COMMAND cmd=ACCEPT result=PUBLISHED",
                DiagnosticEvents.event("WECHAT_CALL_COMMAND cmd=ACCEPT result=PUBLISHED text=private"));
        assertEquals("WECHAT_CALL_APP_STATE state=RINGING",
                DiagnosticEvents.event("WECHAT_CALL_APP_STATE state=RINGING key=private"));
        assertEquals("WECHAT_CALL_DETECTED state=RINGING source=DAEMON caller=true",
                DiagnosticEvents.event("WECHAT_CALL_DETECTED state=RINGING source=DAEMON caller=true callerName=private"));
        assertEquals("WECHAT_CALL_TELECOM cmd=INCOMING result=SUBMITTED",
                DiagnosticEvents.event("WECHAT_CALL_TELECOM cmd=INCOMING result=SUBMITTED number=private"));
        assertEquals("WECHAT_CALL_TELECOM cmd=ENDED result=PHONE_ANSWERED",
                DiagnosticEvents.event("WECHAT_CALL_TELECOM cmd=ENDED result=PHONE_ANSWERED source=recording"));
        assertEquals("WECHAT_CALL_TELECOM cmd=INCOMING result=PHONE_ANSWERED",
                DiagnosticEvents.event("WECHAT_CALL_TELECOM cmd=INCOMING result=PHONE_ANSWERED caller=private"));
        assertEquals("WECHAT_CALL_APP_REJECTED reason=PERMISSION_DENIED",
                DiagnosticEvents.event("WECHAT_CALL_APP_REJECTED reason=PERMISSION_DENIED uid=private"));
        for (String event : new String[]{
                "WECHAT_CALL_META_READY", "WECHAT_CALL_META_UNAVAILABLE",
                "WECHAT_CALL_META", "WECHAT_CALL_META_FAILED"}) {
            assertEquals(event, DiagnosticEvents.event(event));
        }
        assertEquals("WECHAT_CALL_META state=RINGING result=SENT",
                DiagnosticEvents.event("WECHAT_CALL_META state=RINGING result=SENT caller=张三 number=13912345678"));
        assertEquals("WECHAT_CALL_META state=ANSWERED result=SENT",
                DiagnosticEvents.event("WECHAT_CALL_META state=ANSWERED result=SENT caller=private"));
        assertEquals("WECHAT_CALL_META state=ENDED result=FAILED",
                DiagnosticEvents.event("WECHAT_CALL_META state=ENDED result=FAILED number=private"));
        assertEquals("WECHAT_CALL_META_FAILED type=InvocationTargetException",
                DiagnosticEvents.event("WECHAT_CALL_META_FAILED type=InvocationTargetException message=private"));
        assertEquals("WECHAT_CALL_LOCK_GUARD result=APPLIED",
                DiagnosticEvents.event("WECHAT_CALL_LOCK_GUARD result=APPLIED activity=private"));
        assertEquals("WECHAT_CALL_LOCK_GUARD result=FAILED",
                DiagnosticEvents.event("WECHAT_CALL_LOCK_GUARD result=FAILED"));
        assertEquals("WECHAT_CALL_LOCK_GUARD_FAILED type=RuntimeException",
                DiagnosticEvents.event("WECHAT_CALL_LOCK_GUARD_FAILED type=RuntimeException message=private"));
    }

    @Test public void hyperOsTimerFieldsSurviveAllowlistWithoutPrivateData() {
        assertEquals("HYPEROS_TIMER_CARD op=CREATE",
                DiagnosticEvents.event("HYPEROS_TIMER_CARD op=CREATE"));
        assertEquals("HYPEROS_TIMER_CARD op=CLOSE",
                DiagnosticEvents.event("HYPEROS_TIMER_CARD op=CLOSE"));
        assertEquals("HYPEROS_TIMER_ACTION kind=SNOOZE",
                DiagnosticEvents.event("HYPEROS_TIMER_ACTION kind=SNOOZE duration_ms=300000"));
        assertEquals("HYPEROS_TIMER_ACTION kind=DISMISS",
                DiagnosticEvents.event("HYPEROS_TIMER_ACTION kind=DISMISS"));
        for (String reason : new String[]{"PHONE_DISMISSED", "WATCH_DISMISS", "WATCH_SNOOZE",
                "TIMEOUT", "DISABLED", "CLOSED"}) {
            String expected = "HYPEROS_TIMER_RING_END reason=" + reason;
            assertEquals(expected, DiagnosticEvents.event(expected));
        }
    }

    @Test public void widgetEventsAreExportable() {
        for (String event : new String[]{"WIDGET_BATTERY_REFRESHED", "WIDGET_BATTERY_UNREACHABLE"}) {
            assertEquals(event, DiagnosticEvents.event(event));
        }
    }

    @Test public void settingsBackupEventsAreExportable() {
        // These were silently dropped because they were never added to the allowlist, so a failed
        // export or import left no trace in the shared report.
        for (String event : new String[]{
                "SETTINGS_BACKUP_EXPORTED", "SETTINGS_BACKUP_IMPORTED", "REMOTE_PREFS_IMPORTED"}) {
            assertEquals(event, DiagnosticEvents.event(event));
        }
    }

    @Test public void hyperOsClockFieldsAreExportableAndCarryNoAlarmContent() {
        assertEquals("REMINDER_INSTALL_BEGIN source=CLOCK rom=HYPEROS ready_context=false",
                DiagnosticEvents.event("REMINDER_INSTALL_BEGIN source=CLOCK rom=HYPEROS ready_context=false"));
        assertEquals("HYPEROS_CLOCK_DELIVERY_READY local_clock_control=true",
                DiagnosticEvents.event("HYPEROS_CLOCK_DELIVERY_READY local_clock_control=true"));
        assertEquals("HYPEROS_CLOCK_ACTION_APPLIED operation=DISMISS",
                DiagnosticEvents.event("HYPEROS_CLOCK_ACTION_APPLIED operation=DISMISS"));
        // Alarm labels, times and ids must never reach the export.
        assertEquals("HYPEROS_CLOCK_ACTION_APPLIED operation=DISMISS",
                DiagnosticEvents.event("HYPEROS_CLOCK_ACTION_APPLIED operation=DISMISS label=起床 time=123"));
    }

    @Test public void notificationRemovalStagesIdentifyDingTalkWithoutExportingNotificationIdentity() {
        for (String event : new String[]{"HEALTH_NOTIFY_REMOVAL_CAPTURED", "HEALTH_NOTIFY_REMOVAL_SOURCE_REMOVED",
                "HEALTH_NOTIFY_REMOVAL_SUBMITTED"}) {
            String safe = event + " source=PHONE source_app=DINGTALK";
            assertEquals(safe, DiagnosticEvents.event(safe + " key=private text=private"));
        }
    }

    @Test public void hostContractFailuresAndPanelRoutingSurviveExportWithoutPrivateData() {
        for (String event : new String[]{"MYDEVICES_CONTROL_CENTER_HOOK_READY",
                "MYDEVICES_CONTROL_CENTER_ROUTE_APPLIED", "MYDEVICES_NATIVE_PANEL_HOOK_READY",
                "MYDEVICES_NATIVE_PANEL_SHOWN"}) {
            assertEquals(event, DiagnosticEvents.event(event + " device=private"));
        }
        for (String event : new String[]{"MYDEVICES_CONTROL_CENTER_HOOK_FAILED",
                "MYDEVICES_NATIVE_PANEL_HOOK_FAILED", "HEALTH_PURIFY_FAILED"}) {
            String safe = event + " type=NoSuchMethodException";
            assertEquals(safe, DiagnosticEvents.event(safe + " message=private"));
            assertEquals("1700000000000 " + safe,
                    DiagnosticEvents.read("1700000000000 " + safe + " device=private").getFirst());
        }
        assertEquals("HEALTH_NOTIFY_REMOVAL_UNAVAILABLE source=PHONE reason=CONTRACT",
                DiagnosticEvents.event("HEALTH_NOTIFY_REMOVAL_UNAVAILABLE source=PHONE reason=CONTRACT"));
        String purification = "HEALTH_PURIFY_FAILED operation=TELEMETRY_ENQUEUE type=NoSuchMethodException process=main";
        assertEquals(purification, DiagnosticEvents.event(purification + " operation=private"));
    }

    @Test public void liveDeliveryDiagnosticsKeepOnlyBoundedStatusFields() {
        assertEquals("HEALTH_LIVE_DELIVERY_SOURCE source=UMS result=FALLBACK_RETIRED",
                DiagnosticEvents.event("HEALTH_LIVE_DELIVERY_SOURCE source=UMS result=FALLBACK_RETIRED text=secret"));
        assertEquals("HEALTH_LIVE_SUBMISSION source=UMS result=SUBMITTED",
                DiagnosticEvents.event("HEALTH_LIVE_SUBMISSION source=UMS result=SUBMITTED key=order123"));
        assertEquals("HEALTH_LIVE_SNAPSHOT source=UMS complete=true",
                DiagnosticEvents.event("HEALTH_LIVE_SNAPSHOT source=UMS complete=true count=2 title=private"));
    }
    @Test public void allowlistsOnlyStructuredMetadataAndStripsUnknownFields() {
        assertEquals("CLOCK_LIVE_ACTION operation=SNOOZE result=VERIFIED", DiagnosticEvents.event(
                "CLOCK_LIVE_ACTION run=private-session operation=SNOOZE label=private result=VERIFIED device=mac"));
        assertEquals("HEALTH_DISPATCH_START_SERVICE mode=START_SERVICE", DiagnosticEvents.event(
                "HEALTH_DISPATCH_START_SERVICE mode=START_SERVICE title=my-alarm"));
        assertEquals("HEALTH_DISPATCH_FALLBACK_DIRECT mode=DIRECT_SDK", DiagnosticEvents.event(
                "HEALTH_DISPATCH_FALLBACK_DIRECT mode=DIRECT_SDK mac=AA:BB:CC"));
        assertEquals("HEALTH_DEVICE_ACTION_INTENT operation=DISMISS", DiagnosticEvents.event(
                "HEALTH_DEVICE_ACTION_INTENT operation=DISMISS id=12345"));
        assertEquals("HEALTH_TEST_STATUS result=SNOOZE action_source=SDK_AND_INTENT", DiagnosticEvents.event(
                "HEALTH_TEST_STATUS result=SNOOZE action_source=SDK_AND_INTENT secret=abc"));
        assertEquals("CLOCK_SYMBOLS_RESOLVED source=CLOCK resolver=DEX_SCAN", DiagnosticEvents.event(
                "CLOCK_SYMBOLS_RESOLVED source=CLOCK resolver=DEX_SCAN class=secret"));
        assertEquals("CALENDAR_SYMBOLS_RESOLVED source=CALENDAR resolver=CACHE", DiagnosticEvents.event(
                "CALENDAR_SYMBOLS_RESOLVED source=CALENDAR resolver=CACHE title=meeting"));
        assertEquals("CALENDAR_LIVE_ACTION operation=SNOOZE ui_mode=LOCK_SCREEN result=APPLIED", DiagnosticEvents.event(
                "CALENDAR_LIVE_ACTION operation=SNOOZE ui_mode=LOCK_SCREEN result=APPLIED title=private"));
        assertEquals("MODULE_HOT_RELOADED source=HEALTH api=102", DiagnosticEvents.event(
                "MODULE_HOT_RELOADED source=HEALTH api=102 path=/data/app/x"));
        assertEquals("HOT_RELOAD_RESULT result=SUCCEEDED", DiagnosticEvents.event(
                "HOT_RELOAD_RESULT result=SUCCEEDED detail=private"));
        assertEquals("HEALTH_DISPATCH_BG_RESTRICTED type=BackgroundServiceStartNotAllowedException",
                DiagnosticEvents.event("HEALTH_DISPATCH_BG_RESTRICTED type=BackgroundServiceStartNotAllowedException"));
        assertEquals("HEALTH_LIVE_DISPATCH source=UMS live_op=CREATE live_event=PICK_UP mode=START_SERVICE",
                DiagnosticEvents.event("HEALTH_LIVE_DISPATCH source=UMS live_op=CREATE live_event=PICK_UP mode=START_SERVICE code=A739"));
        assertEquals("UMS_SYMBOLS_RESOLVED source=UMS resolver=DEX_SCAN",
                DiagnosticEvents.event("UMS_SYMBOLS_RESOLVED source=UMS resolver=DEX_SCAN title=Cotti"));
        assertEquals("HEALTH_NOTIFY_DISCONNECT_STAGED source=HEALTH",
                DiagnosticEvents.event("HEALTH_NOTIFY_DISCONNECT_STAGED source=HEALTH text=secret"));
        assertEquals("HEALTH_NOTIFY_DISCONNECT_FLUSHED source=HEALTH",
                DiagnosticEvents.event("HEALTH_NOTIFY_DISCONNECT_FLUSHED source=HEALTH pkg=com.tencent.mm"));
        assertEquals("HEALTH_NOTIFY_SILENT_PUSH source=HEALTH silent_reason=DISCONNECT_STAGED",
                DiagnosticEvents.event("HEALTH_NOTIFY_SILENT_PUSH source=HEALTH silent_reason=DISCONNECT_STAGED title=x"));
        assertEquals("HEALTH_NOTIFY_SILENT_PUSH source=HEALTH silent_reason=BURST_THROTTLE",
                DiagnosticEvents.event("HEALTH_NOTIFY_SILENT_PUSH source=HEALTH silent_reason=BURST_THROTTLE pkg=secret"));
        assertEquals("HEALTH_BATTERY_PHONE_ALERT source=HEALTH battery_event=PHONE_FULL_LIMIT",
                DiagnosticEvents.event("HEALTH_BATTERY_PHONE_ALERT source=HEALTH battery_event=PHONE_FULL_LIMIT level=90"));
        assertEquals("HEALTH_BATTERY_WATCH_ALERT source=HEALTH battery_event=WATCH_LOW",
                DiagnosticEvents.event("HEALTH_BATTERY_WATCH_ALERT source=HEALTH battery_event=WATCH_LOW name=secret"));
        assertEquals("WECHAT_NATIVE_BLOCKED source=PHONE route=RECEIVER",
                DiagnosticEvents.event("WECHAT_NATIVE_BLOCKED source=PHONE route=RECEIVER text=private key=secret"));
        assertEquals("WECHAT_NATIVE_SWITCH_UNSUPPORTED source=PHONE",
                DiagnosticEvents.event("WECHAT_NATIVE_SWITCH_UNSUPPORTED source=PHONE device=private"));
        assertEquals("WECHAT_PROXY_ENCODED type=127 silent=true link=false",
                DiagnosticEvents.event("WECHAT_PROXY_ENCODED type=127 silent=true link=false text=private key=secret"));
        assertEquals("WECHAT_ICON_REQUESTED modern=true legacy=false link_capability=true",
                DiagnosticEvents.event("WECHAT_ICON_REQUESTED modern=true legacy=false link_capability=true package=private"));
        assertEquals("WECHAT_TAKEOVER_UNSUPPORTED source=HEALTH reason=TRANSPORT",
                DiagnosticEvents.event("WECHAT_TAKEOVER_UNSUPPORTED source=HEALTH reason=TRANSPORT"));
        assertNull(DiagnosticEvents.event("UNKNOWN_EVENT private=anything"));
        assertNull(DiagnosticEvents.event("DAILY_HEALTH_OUTBOUND\nDAILY_HEALTH_DISMISS"));
    }

    @Test public void incomingFramesAreSanitizedAgainAndBoundedByNewestEvent() {
        StringBuilder packet = new StringBuilder("badtime DAILY_HEALTH_OUTBOUND\n1234567890123 secret\n");
        for (int i = 0; i <= DiagnosticEvents.LIMIT; i++)
            packet.append(1700000000000L + i).append(" DAILY_HEALTH_OUTBOUND run=private\n");
        ArrayDeque<String> rows = DiagnosticEvents.read(packet.toString());
        assertEquals(DiagnosticEvents.LIMIT, rows.size());
        assertEquals("1700000000001 DAILY_HEALTH_OUTBOUND", rows.getFirst());
        assertEquals((1700000000000L + DiagnosticEvents.LIMIT) + " DAILY_HEALTH_OUTBOUND", rows.getLast());
        assertTrue(DiagnosticEvents.read("x".repeat(DiagnosticEvents.MAX_TEXT + 1)).isEmpty());
    }

    @Test public void customChargeEventExportsWithoutWatchNameOrRawLevel() {
        assertEquals("HEALTH_BATTERY_WATCH_ALERT source=HEALTH battery_event=WATCH_CHARGE",
                DiagnosticEvents.event("HEALTH_BATTERY_WATCH_ALERT source=HEALTH battery_event=WATCH_CHARGE name=private level=80"));
    }
}
