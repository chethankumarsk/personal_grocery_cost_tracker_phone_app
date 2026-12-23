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
    private var sharedBillUris by mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as GroceryLedgerApplication).container
        quickAddRequest = consumeQuickAdd(intent)
        sharedBillUris = consumeSharedBills(intent)

        setContent {
            GroceryLedgerApp(
                container = container,
                quickAddRequest = quickAddRequest,
                onQuickAddHandled = { quickAddRequest = false },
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

    /** Reads the widget signal once and clears it so rotation does not reopen the form. */
    private fun consumeQuickAdd(intent: Intent?): Boolean {
        val requested = intent?.getBooleanExtra(EXTRA_QUICK_ADD, false) == true
        intent?.removeExtra(EXTRA_QUICK_ADD)
        return requested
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
    }
}
