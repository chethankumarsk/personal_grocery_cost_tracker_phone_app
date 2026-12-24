package dev.groceryledger

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import dev.groceryledger.data.backup.CsvBackupManager
import dev.groceryledger.data.local.GroceryDatabase
import dev.groceryledger.data.local.OfflineExpenseRepository
import dev.groceryledger.data.local.OfflineItemAliasRepository
import dev.groceryledger.data.local.OfflineShoppingListRepository
import dev.groceryledger.data.scan.AndroidVoiceAudioCapture
import dev.groceryledger.data.scan.BillMediaPreprocessor
import dev.groceryledger.data.scan.GeminiBillScanner
import dev.groceryledger.data.scan.GeminiKeyStore
import dev.groceryledger.data.scan.GeminiLiveTranscriber
import dev.groceryledger.data.settings.DataStoreSettingsRepository
import dev.groceryledger.data.update.GitHubUpdateChecker
import dev.groceryledger.data.update.UpdateChecker
import dev.groceryledger.data.update.ApkDownloader
import dev.groceryledger.data.update.ApkInstaller
import dev.groceryledger.data.update.ApkVerifier
import dev.groceryledger.domain.repository.ExpenseRepository
import dev.groceryledger.domain.repository.ItemAliasRepository
import dev.groceryledger.domain.repository.SettingsRepository
import dev.groceryledger.domain.repository.ShoppingListRepository
import dev.groceryledger.domain.scan.BillScanner
import dev.groceryledger.domain.scan.LiveTranscriber
import dev.groceryledger.domain.scan.VoiceAudioCapture
import dev.groceryledger.domain.shopping.ShoppingListConverter
import dev.groceryledger.domain.time.DateProvider
import dev.groceryledger.domain.time.SystemDateProvider
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val database: GroceryDatabase = Room.databaseBuilder(
        appContext,
        GroceryDatabase::class.java,
        GroceryDatabase.NAME,
    )
        .addMigrations(
            GroceryDatabase.MIGRATION_1_2,
            GroceryDatabase.MIGRATION_2_3,
            GroceryDatabase.MIGRATION_3_4,
            GroceryDatabase.MIGRATION_4_5,
            GroceryDatabase.MIGRATION_5_6,
        )
        .addCallback(GroceryDatabase.CALLBACK_SEED_CATEGORIES)
        .build()

    val expenseRepository: ExpenseRepository = OfflineExpenseRepository(
        database = database,
        expenseDao = database.expenseDao(),
        catalogDao = database.itemCatalogDao(),
        categoryDao = database.categoryDao(),
    )

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(appContext)

    val shoppingListRepository: ShoppingListRepository = OfflineShoppingListRepository(
        database.shoppingListDao(),
    )

    val itemAliasRepository: ItemAliasRepository = OfflineItemAliasRepository(
        database.itemAliasDao(),
    )

    val shoppingListConverter: ShoppingListConverter = ShoppingListConverter(
        shoppingListRepository = shoppingListRepository,
        expenseRepository = expenseRepository,
        runInTransaction = { block -> database.withTransaction { block() } },
    )

    val dateProvider: DateProvider = SystemDateProvider

    val backupManager: CsvBackupManager = CsvBackupManager(
        context = appContext,
        repository = expenseRepository,
        dateProvider = dateProvider,
    )

    val updateChecker: UpdateChecker = GitHubUpdateChecker(
        currentVersion = BuildConfig.VERSION_NAME,
    )

    val apkDownloader: ApkDownloader = ApkDownloader(
        downloadDir = File(appContext.cacheDir, "updates"),
        userAgent = "GroceryLedger/${BuildConfig.VERSION_NAME}",
    )

    val apkVerifier: ApkVerifier = ApkVerifier(
        context = appContext,
        expectedPackageName = appContext.packageName,
        currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
    )

    val apkInstaller: ApkInstaller = ApkInstaller(appContext)

    val geminiKeyStore: GeminiKeyStore = GeminiKeyStore(appContext)

    val billMediaPreprocessor: BillMediaPreprocessor = BillMediaPreprocessor(appContext)

    val billScanner: BillScanner = GeminiBillScanner(keyProvider = { geminiKeyStore.readKey() })

    val liveTranscriber: LiveTranscriber = GeminiLiveTranscriber(
        keyProvider = { geminiKeyStore.readKey() },
    )

    val voiceAudioCapture: VoiceAudioCapture = AndroidVoiceAudioCapture()

    internal fun close() {
        database.close()
    }
}
