package dev.groceryledger

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import dev.groceryledger.ui.GroceryLedgerApp
import dev.groceryledger.widget.GroceryWidgetProvider
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var quickAddRequest by mutableStateOf(false)
    private var openBillScanRequest by mutableStateOf(false)
    private var openShoppingListRequest by mutableStateOf(false)
    private var sharedBillUris by mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as GroceryLedgerApplication).container
        quickAddRequest = consumeQuickAdd(intent)
        openBillScanRequest = consumeOpenBillScan(intent)
        openShoppingListRequest = consumeOpenShoppingList(intent)
        sharedBillUris = consumeSharedBills(intent)

        setContent {
            GroceryLedgerApp(
                container = container,
                quickAddRequest = quickAddRequest,
                onQuickAddHandled = { quickAddRequest = false },
                openBillScanRequest = openBillScanRequest,
                onOpenBillScanHandled = { openBillScanRequest = false },
                openShoppingListRequest = openShoppingListRequest,
                onOpenShoppingListHandled = { openShoppingListRequest = false },
                sharedBillUris = sharedBillUris,
                onSharedBillsHandled = { sharedBillUris = emptyList() },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (consumeQuickAdd(intent)) {
            quickAddRequest = true
        }
        if (consumeOpenBillScan(intent)) {
            openBillScanRequest = true
        }
        if (consumeOpenShoppingList(intent)) {
            openShoppingListRequest = true
        }
        val incoming = consumeSharedBills(intent)
        if (incoming.isNotEmpty()) {
            sharedBillUris = incoming
        }
    }

    override fun onPause() {
        super.onPause()
        // Leaving the app is the natural point to refresh the widget's today total.
        GroceryWidgetProvider.refresh(this)
    }

    /** Reads the widget/shortcut signal once and clears it so rotation does not reopen the form. */
    private fun consumeQuickAdd(intent: Intent?): Boolean =
        consumeActionOrExtra(intent, ACTION_QUICK_ADD, EXTRA_QUICK_ADD)

    /** Reads the widget/shortcut scan signal once and clears it so rotation does not reopen it. */
    private fun consumeOpenBillScan(intent: Intent?): Boolean =
        consumeActionOrExtra(intent, ACTION_OPEN_BILL_SCAN, EXTRA_OPEN_BILL_SCAN)

    /** Reads the launcher shortcut shopping-list signal once and clears it. */
    private fun consumeOpenShoppingList(intent: Intent?): Boolean =
        consumeActionOrExtra(intent, ACTION_OPEN_SHOPPING_LIST, EXTRA_OPEN_SHOPPING_LIST)

    private fun consumeActionOrExtra(intent: Intent?, action: String, extra: String): Boolean {
        if (intent == null) return false
        val actionMatches = intent.action == action
        val extraMatches = intent.getBooleanExtra(extra, false)
        if (actionMatches) intent.action = null
        if (intent.hasExtra(extra)) intent.removeExtra(extra)
        return actionMatches || extraMatches
    }

    /** Reads ACTION_SEND / ACTION_SEND_MULTIPLE bill URIs once and clears the intent. */
    private fun consumeSharedBills(intent: Intent?): List<Uri> {
        val action = intent?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            return emptyList()
        }

        val mime = intent.type?.trim()?.lowercase(Locale.ROOT)
        val mimeAccepted = mime?.startsWith("image/") == true || mime == "application/pdf"
        val extracted = when (action) {
            Intent.ACTION_SEND ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.let(::listOf)
                    .orEmpty()
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(
                    intent,
                    Intent.EXTRA_STREAM,
                    Uri::class.java,
                ).orEmpty()
            else -> emptyList()
        }

        intent.action = null
        intent.removeExtra(Intent.EXTRA_STREAM)
        intent.clipData = null

        return extracted.filter { uri ->
            mimeAccepted || uri.scheme.equals("content", ignoreCase = true)
        }
    }

    companion object {
        const val ACTION_QUICK_ADD = "dev.groceryledger.action.QUICK_ADD"
        const val EXTRA_QUICK_ADD = "dev.groceryledger.extra.QUICK_ADD"
        const val ACTION_OPEN_BILL_SCAN = "dev.groceryledger.action.OPEN_BILL_SCAN"
        const val EXTRA_OPEN_BILL_SCAN = "dev.groceryledger.extra.OPEN_BILL_SCAN"
        const val ACTION_OPEN_SHOPPING_LIST = "dev.groceryledger.action.OPEN_SHOPPING_LIST"
        const val EXTRA_OPEN_SHOPPING_LIST = "dev.groceryledger.extra.OPEN_SHOPPING_LIST"
    }
}
