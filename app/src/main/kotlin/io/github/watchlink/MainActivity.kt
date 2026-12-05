package io.github.watchlink

import android.os.Build
import android.os.Bundle
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import io.github.watchlink.ui.WatchLinkPage
import io.github.watchlink.ui.WatchLinkScreen
import io.github.watchlink.validation.HealthHostControl

class MainActivity : ComponentActivity() {
    /**
     * Picked backup file. Registered here rather than in SubPageActivity so the result survives the
     * document picker taking the foreground; the import itself runs in the controller.
     */
    private val pickSettingsFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) WatchLinkController.importSettingsFrom(this, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WatchLinkController.attach(applicationContext)
        setContent {
            WatchLinkHostScreen(
                activity = this,
                page = WatchLinkPage.HOME,
                onPickSettingsFile = { pickSettingsFile.launch(PICK_TYPES) },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        WatchLinkController.onActivityResumed()
    }

    override fun onPause() {
        WatchLinkController.onActivityPaused()
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) {
            WatchLinkController.clearBulkWifiMemory()
        }
        super.onDestroy()
    }
}

/** MIME filters for the backup picker. Some file providers report JSON as text/plain or octet-stream. */
internal val PICK_TYPES = arrayOf("application/json", "text/plain", "application/octet-stream")

@Composable
internal fun WatchLinkHostScreen(
    activity: ComponentActivity,
    page: WatchLinkPage,
    onPickSettingsFile: () -> Unit = { },
) {
    val state = WatchLinkController.ui
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        DisposableEffect(activity, state.predictiveBackEnabled) {
            if (state.predictiveBackEnabled) {
                onDispose {}
            } else {
                val callback = OnBackInvokedCallback { activity.finish() }
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback,
                )
                onDispose {
                    activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
                }
            }
        }
    }

    WatchLinkScreen(
        page = page,
        state = state,
        onOpenPage = { next ->
            if (next != WatchLinkPage.HOME) {
                activity.startActivity(SubPageActivity.intent(activity, next))
            }
        },
        onBack = { activity.finish() },
        onEnable = WatchLinkController::setEnabled,
        onCalendarEnable = WatchLinkController::setCalendarEnabled,
        onTimerOption = WatchLinkController::setTimerOption,
        onLiveWindowEnable = WatchLinkController::setLiveWindowEnabled,
        onGameFlashbackEnable = WatchLinkController::setGameFlashbackEnabled,
        onGameFlashbackLeadSec = WatchLinkController::setGameFlashbackLeadSec,
        onPurificationSwitches = WatchLinkController::setPurificationSwitches,
        onPurificationHours = WatchLinkController::setPurificationHours,
        onNotifyMuteDndEnable = WatchLinkController::setNotifyMuteDndEnabled,
        onNotifySilentPushEnable = WatchLinkController::setNotifySilentPushEnabled,
        onNotifySilentFocusEnable = WatchLinkController::setNotifySilentFocusEnabled,
        onNotifySilentGameEnable = WatchLinkController::setNotifySilentGameEnabled,
        onWechatSilentTakeoverEnable = WatchLinkController::setWechatSilentTakeoverEnabled,
        onNotifyRemovalSyncEnable = WatchLinkController::setNotifyRemovalSyncEnabled,
        onNotifyDisconnectStageEnable = WatchLinkController::setNotifyDisconnectStageEnabled,
        onNotifyBurstThrottleEnable = WatchLinkController::setNotifyBurstThrottleEnabled,
        onNotifyBurstThrottleSec = WatchLinkController::setNotifyBurstThrottleSec,
        onBatteryPhoneFullWatchEnable = WatchLinkController::setBatteryPhoneFullWatchEnabled,
        onBatteryPhoneLowWatchEnable = WatchLinkController::setBatteryPhoneLowWatchEnabled,
        onBatteryPhoneLowThreshold = WatchLinkController::setBatteryPhoneLowThreshold,
        onBatteryWatchFullPhoneEnable = WatchLinkController::setBatteryWatchFullPhoneEnabled,
        onBatteryWatchLowPhoneEnable = WatchLinkController::setBatteryWatchLowPhoneEnabled,
        onBatteryWatchLowThreshold = WatchLinkController::setBatteryWatchLowThreshold,
        onBatteryWatchChargeThreshold = WatchLinkController::setBatteryWatchChargeThreshold,
        onSleepAutoDndEnable = WatchLinkController::setSleepAutoDndEnabled,
        onWakeExitDndEnable = WatchLinkController::setWakeExitDndEnabled,
        onSleepPauseMediaEnable = WatchLinkController::setSleepPauseMediaEnabled,
        onSleepStopVideoEnable = WatchLinkController::setSleepStopVideoEnabled,
        onSleepStopVideoCustomPkgs = WatchLinkController::setSleepStopVideoCustomPkgs,
        onMyDevicesCardEnable = WatchLinkController::setMyDevicesCardEnabled,
        onMyDevicesTapTarget = WatchLinkController::setMyDevicesTapTarget,
        onOpenDndAccessSettings = { WatchLinkController.openDndAccessSettings(activity) },
        onOpenWriteSettingsAccess = { WatchLinkController.openWriteSettingsAccess(activity) },
        onWifiAutoEnable = WatchLinkController::setWifiAutoEnabled,
        onRawCommandDebugEnable = WatchLinkController::setRawCommandDebugEnabled,
        onDismissMessage = WatchLinkController::dismissMessage,
        onClock = { WatchLinkController.openClock(activity) },
        onCalendar = { WatchLinkController.openCalendar(activity) },
        onHealth = { WatchLinkController.openHealth(activity) },
        onRequestScope = WatchLinkController::requestScope,
        onRequestHostScope = WatchLinkController::requestHostScope,
        onRequestAllScopes = WatchLinkController::requestAllScopes,
        onRequestCalendarScope = WatchLinkController::requestCalendarScope,
        onRequestUmsScope = WatchLinkController::requestUmsScope,
        onRequestWirelessScope = WatchLinkController::requestWirelessScope,
        onRequestMyDevicesScope = WatchLinkController::requestMyDevicesScope,
        onSyncCurrentWifi = WatchLinkController::syncCurrentWifi,
        onLoadSavedWifi = WatchLinkController::loadSavedWifiViaRoot,
        onToggleWifiSelection = WatchLinkController::toggleWifiSelection,
        onSelectWifiPreset = WatchLinkController::selectWifiPreset,
        onToggleWifiForceResend = WatchLinkController::toggleWifiForceResend,
        onStartBulkWifiSync = WatchLinkController::startBulkWifiSync,
        onCancelBulkWifiSync = WatchLinkController::cancelBulkWifiSync,
        onHotReload = WatchLinkController::triggerHotReload,
        onRefresh = WatchLinkController::refreshNow,
        onHealthDownload = { WatchLinkController.openHealthDownload(activity) },
        onCoolapk = { WatchLinkController.openCoolapk(activity) },
        onGitHub = { WatchLinkController.openGitHubRepo(activity) },
        onCheckUpdate = WatchLinkController::checkForUpdates,
        onDownloadInstallUpdate = { WatchLinkController.downloadAndInstallUpdate(activity) },
        onCancelUpdateDownload = WatchLinkController::cancelUpdateDownload,
        onOpenReleasePage = { WatchLinkController.openReleasePage(activity) },
        onExportSettings = { WatchLinkController.exportSettings(activity) },
        onImportSettings = onPickSettingsFile,
        onStartTest = { WatchLinkController.runHealthTest(HealthHostControl.TEST) },
        onCancelTest = { WatchLinkController.runHealthTest(HealthHostControl.CANCEL_TEST) },
        onStartLiveTest = { WatchLinkController.runLiveTest(HealthHostControl.TEST_LIVE_WINDOW) },
        onCancelLiveTest = { WatchLinkController.runLiveTest(HealthHostControl.CANCEL_LIVE_WINDOW) },
        onShare = { WatchLinkController.shareDiagnostics(activity) },
        onPredictiveBackEnable = WatchLinkController::setPredictiveBackEnabled,
        onInterfaceStyleChange = WatchLinkController::setInterfaceStyle,
    )
}
