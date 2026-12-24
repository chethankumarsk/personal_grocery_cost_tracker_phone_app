package dev.groceryledger.domain.scan

interface BillScanner {
    suspend fun extractBill(media: BillMediaPayload, context: BillScanContext): BillScanResult
    suspend fun extractFromText(text: String, context: BillScanContext): BillScanResult =
        BillScanResult.Failure(BillScanFailure.UNREADABLE_RESPONSE)
    suspend fun validateApiKey(apiKey: String): ApiKeyCheckResult
}
