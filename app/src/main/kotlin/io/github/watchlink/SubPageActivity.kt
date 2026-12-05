package io.github.watchlink

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import io.github.watchlink.ui.WatchLinkPage

/**
 * Hosts WatchLink sub-pages in a dedicated Activity so Android / ColorOS natively drives
 * TYPE_CROSS_ACTIVITY predictive back previews back to the previous page.
 */
class SubPageActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_PAGE = "watchlink_page"

        internal fun intent(context: Context, page: WatchLinkPage): Intent =
            Intent(context, SubPageActivity::class.java).putExtra(EXTRA_PAGE, page.name)
    }

    private lateinit var page: WatchLinkPage

    /**
     * The About page is hosted here, so the backup picker must be registered in this Activity;
     * the result is delivered here even after the document picker takes the foreground.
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
        val parsed = intent.getStringExtra(EXTRA_PAGE)?.let { name ->
            runCatching { WatchLinkPage.valueOf(name) }.getOrNull()
        }
        if (parsed == null || parsed == WatchLinkPage.HOME) {
            finish()
            return
        }
        page = parsed
        setContent {
            WatchLinkHostScreen(
                activity = this,
                page = page,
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
        if (isFinishing && ::page.isInitialized && page == WatchLinkPage.WIFI_SYNC) {
            WatchLinkController.clearBulkWifiMemory()
        }
        super.onDestroy()
    }
}
