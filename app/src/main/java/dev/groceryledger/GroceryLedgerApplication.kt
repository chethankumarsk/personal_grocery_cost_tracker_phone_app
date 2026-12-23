package dev.groceryledger

import android.app.Application
import dev.groceryledger.data.update.ApkDownloader
import dev.groceryledger.data.update.ApkVerification
import java.io.File

class GroceryLedgerApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Thread(
            {
                runCatching {
                    ApkDownloader.cleanupStaleUpdates(File(cacheDir, "updates")) { file ->
                        container.apkVerifier.verify(file) is ApkVerification.Valid
                    }
                }
            },
            "update-cache-cleanup",
        ).apply { isDaemon = true }.start()
    }
}
