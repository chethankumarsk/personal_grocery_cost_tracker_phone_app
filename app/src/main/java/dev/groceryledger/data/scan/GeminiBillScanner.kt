package dev.groceryledger.data.scan

import dev.groceryledger.domain.scan.ApiKeyCheckResult
import dev.groceryledger.domain.scan.BillMediaPayload
import dev.groceryledger.domain.scan.BillScanContext
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.domain.scan.BillScanNormalizer
import dev.groceryledger.domain.scan.BillScanResult
import dev.groceryledger.domain.scan.BillScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class GeminiBillScanner(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val keyProvider: () -> String?,
) : BillScanner {

    override suspend fun extractBill(
        media: BillMediaPayload,
        context: BillScanContext,
    ): BillScanResult = executeExtract(context) {
        GeminiBillJson.buildExtractRequestBody(media, context)
    }

    override suspend fun extractFromText(
        text: String,
        context: BillScanContext,
    ): BillScanResult {
        if (text.isBlank()) {
            return BillScanResult.Failure(BillScanFailure.EMPTY_BILL)
        }
        return executeExtract(context) {
            GeminiBillJson.buildTextExtractRequestBody(text, context)
        }
    }

    private suspend fun executeExtract(
        context: BillScanContext,
        buildRequestBody: () -> String,
    ): BillScanResult = withContext(Dispatchers.IO) {
        val apiKey = keyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext BillScanResult.Failure(BillScanFailure.MISSING_API_KEY)
        }

        val requestBody = try {
            buildRequestBody()
        } catch (error: IllegalArgumentException) {
            return@withContext BillScanResult.Failure(
                BillScanFailure.UNREADABLE_RESPONSE,
                error.message,
            )
        }

        val endpoint = URL("${baseUrl.trimEnd('/')}$INTERACTIONS_PATH")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = EXTRACT_CONNECT_TIMEOUT_MS
            readTimeout = EXTRACT_READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty(API_KEY_HEADER, apiKey)
        }

        try {
            val payloadBytes = requestBody.toByteArray(StandardCharsets.UTF_8)
            connection.outputStream.use { it.write(payloadBytes) }

            val status = connection.responseCode
            when {
                status in 200..299 -> {
                    val body = connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use {
                        it.readText()
                    }
                    val raw = GeminiBillJson.parseExtractResponse(body)
                    val normalized = BillScanNormalizer.normalize(raw, context)
                    if (normalized.items.isEmpty()) {
                        BillScanResult.Failure(BillScanFailure.EMPTY_BILL)
                    } else {
                        BillScanResult.Success(normalized)
                    }
                }
                else -> {
                    drainErrorStream(connection)
                    BillScanResult.Failure(mapHttpFailure(status), "HTTP $status")
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: JSONException) {
            BillScanResult.Failure(BillScanFailure.UNREADABLE_RESPONSE)
        } catch (_: IOException) {
            BillScanResult.Failure(BillScanFailure.NETWORK)
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun validateApiKey(apiKey: String): ApiKeyCheckResult =
        withContext(Dispatchers.IO) {
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isEmpty()) {
                return@withContext ApiKeyCheckResult.Invalid(BillScanFailure.MISSING_API_KEY)
            }

            val endpoint = URL("${baseUrl.trimEnd('/')}$VALIDATE_MODEL_PATH")
            val connection = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = VALIDATE_TIMEOUT_MS
                readTimeout = VALIDATE_TIMEOUT_MS
                setRequestProperty(API_KEY_HEADER, trimmedKey)
            }

            try {
                val status = connection.responseCode
                when (status) {
                    HttpURLConnection.HTTP_OK -> {
                        runCatching { connection.inputStream.use { it.readBytes() } }
                        ApiKeyCheckResult.Valid
                    }
                    else -> {
                        drainErrorStream(connection)
                        ApiKeyCheckResult.Invalid(mapValidationFailure(status))
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: IOException) {
                ApiKeyCheckResult.Invalid(BillScanFailure.NETWORK)
            } finally {
                connection.disconnect()
            }
        }

    private fun mapHttpFailure(status: Int): BillScanFailure = when (status) {
        HttpURLConnection.HTTP_UNAUTHORIZED,
        HttpURLConnection.HTTP_FORBIDDEN,
        -> BillScanFailure.INVALID_API_KEY
        HTTP_TOO_MANY_REQUESTS -> BillScanFailure.RATE_LIMITED
        in 500..599 -> BillScanFailure.SERVER
        else -> BillScanFailure.UNREADABLE_RESPONSE
    }

    private fun mapValidationFailure(status: Int): BillScanFailure = when (status) {
        HttpURLConnection.HTTP_UNAUTHORIZED,
        HttpURLConnection.HTTP_FORBIDDEN,
        -> BillScanFailure.INVALID_API_KEY
        HTTP_TOO_MANY_REQUESTS -> BillScanFailure.RATE_LIMITED
        in 500..599 -> BillScanFailure.SERVER
        else -> BillScanFailure.SERVER
    }

    private fun drainErrorStream(connection: HttpURLConnection) {
        runCatching { connection.errorStream?.use { it.readBytes() } }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"

        private const val INTERACTIONS_PATH = "/v1/interactions"
        private const val VALIDATE_MODEL_PATH = "/v1/models/gemini-helium"
        private const val API_KEY_HEADER = "x-goog-api-key"
        private const val EXTRACT_CONNECT_TIMEOUT_MS = 15_000
        private const val EXTRACT_READ_TIMEOUT_MS = 60_000
        private const val VALIDATE_TIMEOUT_MS = 10_000
        private const val HTTP_TOO_MANY_REQUESTS = 429
    }
}
