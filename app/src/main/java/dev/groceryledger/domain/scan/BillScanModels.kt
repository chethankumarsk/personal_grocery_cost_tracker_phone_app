package dev.groceryledger.domain.scan

import dev.groceryledger.domain.model.GeminiScanModel
import java.time.LocalDate

data class BillMediaPayload(
    val bytes: ByteArray,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BillMediaPayload) return false
        return bytes.contentEquals(other.bytes) && mimeType == other.mimeType
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

data class BillScanContext(
    val today: LocalDate,
    val categories: List<String>,
    val knownItemNames: List<String>,
    val model: GeminiScanModel,
    val aliases: Map<String, String> = emptyMap(),
    val catalogCategories: Map<String, String> = emptyMap(),
)

data class RawBillItem(
    val name: String,
    val amountInr: String,
    val quantity: String = "",
    val unit: String = "",
    val category: String = "",
)

data class RawBillExtraction(
    val dateRaw: String = "",
    val storeName: String = "",
    val printedTotalInr: String = "",
    val ignoredFeesNote: String = "",
    val items: List<RawBillItem> = emptyList(),
)

enum class BillDateStatus {
    EXTRACTED,
    DEFAULTED_TODAY,
    CLAMPED_FUTURE,
}

data class ExtractedBillItem(
    val name: String,
    val amountPaise: Long,
    val quantityMilli: Long?,
    val unit: String?,
    val category: String,
    val isPossibleDuplicate: Boolean = false,
    val rawName: String = name,
    val matchedAliasFrom: String? = null,
)

data class ExtractedBill(
    val date: LocalDate,
    val dateStatus: BillDateStatus,
    val storeName: String,
    val printedTotalPaise: Long?,
    val ignoredFeesNote: String,
    val items: List<ExtractedBillItem>,
)

enum class BillScanFailure {
    MISSING_API_KEY,
    INVALID_API_KEY,
    RATE_LIMITED,
    NETWORK,
    SERVER,
    UNREADABLE_RESPONSE,
    EMPTY_BILL,
}

sealed interface BillScanResult {
    data class Success(val bill: ExtractedBill) : BillScanResult
    data class Failure(val reason: BillScanFailure, val detail: String? = null) : BillScanResult
}

sealed interface ApiKeyCheckResult {
    data object Valid : ApiKeyCheckResult
    data class Invalid(val reason: BillScanFailure) : ApiKeyCheckResult
}
