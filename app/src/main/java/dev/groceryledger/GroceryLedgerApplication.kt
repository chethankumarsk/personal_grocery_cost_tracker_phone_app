package dev.groceryledger

import android.app.Application
import dev.groceryledger.data.scan.BillMediaPreprocessor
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
                runCatching {
                    BillMediaPreprocessor.cleanupTempFiles(
                        File(cacheDir, BillMediaPreprocessor.TEMP_DIR_NAME),
                    )
                }
            },
            "update-cache-cleanup",
        ).apply { isDaemon = true }.start()
    }

    override fun onTerminate() {
        if (::container.isInitialized) {
            container.close()
        }
        super.onTerminate()
    }
}
