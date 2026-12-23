package dev.groceryledger.domain.scan

interface BillScanner {
    suspend fun extractBill(media: BillMediaPayload, context: BillScanContext): BillScanResult
    suspend fun validateApiKey(apiKey: String): ApiKeyCheckResult
}
