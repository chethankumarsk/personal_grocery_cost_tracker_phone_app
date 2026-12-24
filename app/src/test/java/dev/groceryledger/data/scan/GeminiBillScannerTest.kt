package dev.groceryledger.data.scan

import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.GeminiScanModel
import dev.groceryledger.domain.scan.ApiKeyCheckResult
import dev.groceryledger.domain.scan.BillDateStatus
import dev.groceryledger.domain.scan.BillMediaPayload
import dev.groceryledger.domain.scan.BillScanContext
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.domain.scan.BillScanResult
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GeminiBillScannerTest {
    private lateinit var server: TestHttpServer
    private lateinit var baseUrl: String

    private val lastMethod = AtomicReference<String?>()
    private val lastPath = AtomicReference<String?>()
    private val lastQuery = AtomicReference<String?>()
    private val lastApiKey = AtomicReference<String?>()
    private val lastContentType = AtomicReference<String?>()
    private val lastRequestBody = AtomicReference<String?>()
    private val requestCount = AtomicInteger(0)

    @Volatile
    private var nextStatus: Int = 200

    @Volatile
    private var nextBody: String = "{}"

    private val today = LocalDate.of(2026, 10, 29)
    private val context = BillScanContext(
        today = today,
        categories = listOf("Dairy & Eggs", "Grains & Pulses"),
        knownItemNames = (1..120).map { "Item $it" },
        model = GeminiScanModel.HELIUM,
    )

    @Before
    fun setUp() {
        server = TestHttpServer(::handleRequest)
        baseUrl = server.baseUrl
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun extractsBillFromImageAndUsesLastModelOutputStep() = runBlocking {
        val imageBytes = byteArrayOf(1, 2, 3, 4, 5)
        val innerJson = JSONObject()
            .put("date", "2026-10-28")
            .put("store_name", "Blinkit")
            .put("printed_total_inr", "150.50")
            .put("ignored_fees_note", "Delivery fee ignored")
            .put(
                "items",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("name", "Amul Milk")
                            .put("amount_inr", "64")
                            .put("quantity", "1")
                            .put("unit", "L")
                            .put("category", "dairy & eggs"),
                    )
                    .put(
                        JSONObject()
                            .put("name", "Handling Charge")
                            .put("amount_inr", "4"),
                    ),
            )
            .toString()

        val splitIndex = innerJson.length / 2
        nextStatus = 200
        nextBody = JSONObject()
            .put(
                "steps",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("type", "model_output")
                            .put(
                                "content",
                                JSONArray().put(
                                    JSONObject()
                                        .put("type", "text")
                                        .put("text", """{"items":[]}"""),
                                ),
                            ),
                    )
                    .put(
                        JSONObject()
                            .put("type", "thought")
                            .put(
                                "content",
                                JSONArray().put(
                                    JSONObject().put("type", "text").put("text", "thinking"),
                                ),
                            ),
                    )
                    .put(
                        JSONObject()
                            .put("type", "model_output")
                            .put(
                                "content",
                                JSONArray()
                                    .put(
                                        JSONObject()
                                            .put("type", "text")
                                            .put("text", innerJson.substring(0, splitIndex)),
                                    )
                                    .put(
                                        JSONObject()
                                            .put("type", "non_text")
                                            .put("text", "ignore-me"),
                                    )
                                    .put(
                                        JSONObject()
                                            .put("type", "text")
                                            .put("text", innerJson.substring(splitIndex)),
                                    ),
                            ),
                    ),
            )
            .toString()

        val scanner = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { "test-api-key" })
        val result = scanner.extractBill(BillMediaPayload(imageBytes, "image/jpeg"), context)

        assertEquals("POST", lastMethod.get())
        assertEquals("/v1/interactions", lastPath.get())
        assertNull(lastQuery.get())
        assertEquals("test-api-key", lastApiKey.get())
        assertEquals("application/json", lastContentType.get())

        val reqJson = JSONObject(lastRequestBody.get()!!)
        assertEquals("gemini-helium", reqJson.getString("model"))
        assertEquals(false, reqJson.getBoolean("store"))

        val input = reqJson.getJSONArray("input")
        assertEquals(2, input.length())
        val imageBlock = input.getJSONObject(0)
        assertEquals("image", imageBlock.getString("type"))
        assertEquals("image/jpeg", imageBlock.getString("mime_type"))
        assertEquals("high", imageBlock.getString("resolution"))
        assertEquals(Base64.getEncoder().encodeToString(imageBytes), imageBlock.getString("data"))

        val contextText = input.getJSONObject(1).getString("text")
        assertTrue(contextText.contains("Item 100"))
        assertTrue(!contextText.contains("Item 101"))

        val format = reqJson.getJSONObject("response_format")
        assertEquals("text", format.getString("type"))
        assertEquals("application/json", format.getString("mime_type"))
        val schema = format.getJSONObject("schema")
        assertEquals("items", schema.getJSONArray("required").getString(0))
        val itemSchema = schema.getJSONObject("properties").getJSONObject("items").getJSONObject("items")
        val itemRequired = itemSchema.getJSONArray("required")
        assertEquals("name", itemRequired.getString(0))
        assertEquals("amount_inr", itemRequired.getString(1))

        assertTrue(result is BillScanResult.Success)
        val bill = (result as BillScanResult.Success).bill
        assertEquals(LocalDate.of(2026, 10, 28), bill.date)
        assertEquals(BillDateStatus.EXTRACTED, bill.dateStatus)
        assertEquals("Blinkit", bill.storeName)
        assertEquals(15_050L, bill.printedTotalPaise)
        assertEquals(1, bill.items.size)
        assertEquals("Amul Milk", bill.items.single().name)
        assertEquals(6_400L, bill.items.single().amountPaise)
        assertEquals(1_000L, bill.items.single().quantityMilli)
        assertEquals("L", bill.items.single().unit)
        assertEquals("Dairy & Eggs", bill.items.single().category)
        assertTrue(bill.ignoredFeesNote.contains("Handling Charge"))
    }

    @Test
    fun sendsDocumentBlockForPdfAndRespectsFlashLiteModel() = runBlocking {
        val pdfBytes = "%PDF-1.4\nfake".toByteArray(StandardCharsets.UTF_8)
        nextStatus = 200
        nextBody = wrapModelJson("""{"items":[{"name":"Rice","amount_inr":"120"}]}""")

        val scanner = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { "pdf-key" })
        val result = scanner.extractBill(
            BillMediaPayload(pdfBytes, "application/pdf"),
            context.copy(model = GeminiScanModel.FLASH_LITE),
        )

        val reqJson = JSONObject(lastRequestBody.get()!!)
        assertEquals("gemini-3.5-flash-lite", reqJson.getString("model"))
        assertEquals(false, reqJson.getBoolean("store"))

        val docBlock = reqJson.getJSONArray("input").getJSONObject(0)
        assertEquals("document", docBlock.getString("type"))
        assertEquals("application/pdf", docBlock.getString("mime_type"))
        assertEquals(false, docBlock.has("resolution"))
        assertEquals(Base64.getEncoder().encodeToString(pdfBytes), docBlock.getString("data"))

        assertTrue(result is BillScanResult.Success)
        val item = (result as BillScanResult.Success).bill.items.single()
        assertEquals("Rice", item.name)
        assertEquals(12_000L, item.amountPaise)
        assertEquals(Categories.UNCATEGORIZED, item.category)
    }

    @Test
    fun mapsHttpErrorsAndEmptyOrMalformedResponses() = runBlocking {
        val scanner = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { "k" })
        val media = BillMediaPayload(byteArrayOf(1), "image/jpeg")

        val statusCases = listOf(
            401 to BillScanFailure.INVALID_API_KEY,
            403 to BillScanFailure.INVALID_API_KEY,
            429 to BillScanFailure.RATE_LIMITED,
            500 to BillScanFailure.SERVER,
            503 to BillScanFailure.SERVER,
        )
        for ((status, expectedFailure) in statusCases) {
            nextStatus = status
            nextBody = """{"error":"boom"}"""
            val result = scanner.extractBill(media, context)
            assertEquals("status=$status", expectedFailure, (result as BillScanResult.Failure).reason)
        }

        nextStatus = 200
        nextBody = wrapModelJson("""{"items":[]}""")
        assertEquals(
            BillScanFailure.EMPTY_BILL,
            (scanner.extractBill(media, context) as BillScanResult.Failure).reason,
        )

        nextBody = wrapModelJson("""{"store_name":"No items key"}""")
        assertEquals(
            BillScanFailure.UNREADABLE_RESPONSE,
            (scanner.extractBill(media, context) as BillScanResult.Failure).reason,
        )

        nextBody = """{"steps":[]}"""
        assertEquals(
            BillScanFailure.UNREADABLE_RESPONSE,
            (scanner.extractBill(media, context) as BillScanResult.Failure).reason,
        )

        nextBody = "not-json"
        assertEquals(
            BillScanFailure.UNREADABLE_RESPONSE,
            (scanner.extractBill(media, context) as BillScanResult.Failure).reason,
        )
    }

    @Test
    fun missingApiKeyDoesNotHitNetwork() = runBlocking {
        val scanner = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { "   " })
        val result = scanner.extractBill(BillMediaPayload(byteArrayOf(1), "image/jpeg"), context)

        assertEquals(BillScanFailure.MISSING_API_KEY, (result as BillScanResult.Failure).reason)
        assertEquals(0, requestCount.get())
    }

    @Test
    fun validatesApiKeyViaModelsEndpointWithoutQueryParam() = runBlocking {
        val scanner = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { null })

        assertEquals(
            ApiKeyCheckResult.Invalid(BillScanFailure.MISSING_API_KEY),
            scanner.validateApiKey("  "),
        )
        assertEquals(0, requestCount.get())

        nextStatus = 200
        nextBody = """{"name":"models/gemini-helium"}"""
        assertEquals(ApiKeyCheckResult.Valid, scanner.validateApiKey("  valid-key  "))
        assertEquals("GET", lastMethod.get())
        assertEquals("/v1/models/gemini-helium", lastPath.get())
        assertNull(lastQuery.get())
        assertEquals("valid-key", lastApiKey.get())

        val errorCases = listOf(
            401 to BillScanFailure.INVALID_API_KEY,
            403 to BillScanFailure.INVALID_API_KEY,
            429 to BillScanFailure.RATE_LIMITED,
            500 to BillScanFailure.SERVER,
        )
        for ((status, expectedFailure) in errorCases) {
            nextStatus = status
            nextBody = """{"error":"nope"}"""
            assertEquals(
                "status=$status",
                ApiKeyCheckResult.Invalid(expectedFailure),
                scanner.validateApiKey("bad-key"),
            )
        }
    }

    @Test
    fun extractsFromTextWithoutMediaBlockAndNormalizesResponse() = runBlocking {
        nextStatus = 200
        nextBody = wrapModelJson(
            """
            {
              "date": "2026-10-28",
              "store_name": "Local Mart",
              "printed_total_inr": "94",
              "ignored_fees_note": "",
              "items": [
                {
                  "name": "Milk",
                  "amount_inr": "60",
                  "quantity": "1",
                  "unit": "L",
                  "category": "Dairy & Eggs"
                },
                {
                  "name": "Coriander",
                  "amount_inr": "10"
                }
              ]
            }
            """.trimIndent(),
        )

        val scanner = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { "text-key" })
        val result = scanner.extractFromText(
            "Yesterday at Local Mart bought milk 1L for 60 and coriander 10",
            context,
        )

        assertEquals("POST", lastMethod.get())
        assertEquals("/v1/interactions", lastPath.get())
        assertNull(lastQuery.get())
        assertEquals("text-key", lastApiKey.get())
        assertEquals("application/json", lastContentType.get())

        val reqJson = JSONObject(lastRequestBody.get()!!)
        assertEquals("gemini-helium", reqJson.getString("model"))
        assertEquals(false, reqJson.getBoolean("store"))
        assertTrue(reqJson.getString("system_instruction").contains("yesterday"))

        val input = reqJson.getJSONArray("input")
        assertEquals(1, input.length())
        val textBlock = input.getJSONObject(0)
        assertEquals("text", textBlock.getString("type"))
        val prompt = textBlock.getString("text")
        assertTrue(prompt.contains("2026-10-29"))
        assertTrue(prompt.contains("Dairy & Eggs"))
        assertTrue(prompt.contains("Item 100"))
        assertTrue(!prompt.contains("Item 101"))
        assertTrue(prompt.contains("Yesterday at Local Mart bought milk 1L for 60 and coriander 10"))

        val format = reqJson.getJSONObject("response_format")
        assertEquals("text", format.getString("type"))
        assertEquals("application/json", format.getString("mime_type"))
        val schema = format.getJSONObject("schema")
        assertEquals("items", schema.getJSONArray("required").getString(0))
        val itemSchema = schema.getJSONObject("properties").getJSONObject("items").getJSONObject("items")
        val itemRequired = itemSchema.getJSONArray("required")
        assertEquals("name", itemRequired.getString(0))
        assertEquals("amount_inr", itemRequired.getString(1))

        assertTrue(result is BillScanResult.Success)
        val bill = (result as BillScanResult.Success).bill
        assertEquals(LocalDate.of(2026, 10, 28), bill.date)
        assertEquals(BillDateStatus.EXTRACTED, bill.dateStatus)
        assertEquals("Local Mart", bill.storeName)
        assertEquals(9_400L, bill.printedTotalPaise)
        assertEquals(2, bill.items.size)
        assertEquals("Milk", bill.items[0].name)
        assertEquals(6_000L, bill.items[0].amountPaise)
        assertEquals(1_000L, bill.items[0].quantityMilli)
        assertEquals("L", bill.items[0].unit)
        assertEquals("Dairy & Eggs", bill.items[0].category)
        assertEquals("Coriander", bill.items[1].name)
        assertEquals(1_000L, bill.items[1].amountPaise)
        assertEquals(Categories.UNCATEGORIZED, bill.items[1].category)
    }

    @Test
    fun extractFromTextRejectsBlankTextAndMissingKeyWithoutNetwork() = runBlocking {
        val scannerNoKey = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { "  " })
        val blankResult = scannerNoKey.extractFromText("   \n\t ", context)
        assertEquals(BillScanFailure.EMPTY_BILL, (blankResult as BillScanResult.Failure).reason)

        val missingKeyResult = scannerNoKey.extractFromText("Milk 60", context)
        assertEquals(BillScanFailure.MISSING_API_KEY, (missingKeyResult as BillScanResult.Failure).reason)
        assertEquals(0, requestCount.get())
    }

    @Test
    fun extractFromTextMapsHttpErrorsAndMalformedResponses() = runBlocking {
        val scanner = GeminiBillScanner(baseUrl = baseUrl, keyProvider = { "k" })

        val statusCases = listOf(
            401 to BillScanFailure.INVALID_API_KEY,
            403 to BillScanFailure.INVALID_API_KEY,
            429 to BillScanFailure.RATE_LIMITED,
            500 to BillScanFailure.SERVER,
            503 to BillScanFailure.SERVER,
        )
        for ((status, expectedFailure) in statusCases) {
            nextStatus = status
            nextBody = """{"error":"boom"}"""
            val result = scanner.extractFromText("Milk 60", context)
            assertEquals("status=$status", expectedFailure, (result as BillScanResult.Failure).reason)
        }

        nextStatus = 200
        nextBody = wrapModelJson("""{"items":[]}""")
        assertEquals(
            BillScanFailure.EMPTY_BILL,
            (scanner.extractFromText("random note", context) as BillScanResult.Failure).reason,
        )

        nextBody = "not-json"
        assertEquals(
            BillScanFailure.UNREADABLE_RESPONSE,
            (scanner.extractFromText("Milk 60", context) as BillScanResult.Failure).reason,
        )
    }

    @Test
    fun mapsUnreachableServerToNetworkFailure() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val scanner = GeminiBillScanner(
            baseUrl = "http://127.0.0.1:$closedPort",
            keyProvider = { "k" },
        )

        val extractResult = scanner.extractBill(BillMediaPayload(byteArrayOf(1), "image/jpeg"), context)
        assertEquals(BillScanFailure.NETWORK, (extractResult as BillScanResult.Failure).reason)

        val extractTextResult = scanner.extractFromText("Milk 60", context)
        assertEquals(BillScanFailure.NETWORK, (extractTextResult as BillScanResult.Failure).reason)

        val checkResult = scanner.validateApiKey("k")
        assertEquals(ApiKeyCheckResult.Invalid(BillScanFailure.NETWORK), checkResult)
    }

    private fun handleRequest(
        method: String,
        path: String,
        query: String?,
        headers: Map<String, String>,
        body: String,
    ): Pair<Int, String> {
        requestCount.incrementAndGet()
        lastMethod.set(method)
        lastPath.set(path)
        lastQuery.set(query)
        lastApiKey.set(headers["x-goog-api-key"])
        lastContentType.set(headers["content-type"])
        lastRequestBody.set(body)
        return nextStatus to nextBody
    }

    private fun wrapModelJson(innerJson: String): String = JSONObject()
        .put(
            "steps",
            JSONArray().put(
                JSONObject()
                    .put("type", "model_output")
                    .put(
                        "content",
                        JSONArray().put(
                            JSONObject().put("type", "text").put("text", innerJson),
                        ),
                    ),
            ),
        )
        .toString()

    /** Minimal loopback HTTP server matching the repo pattern without com.sun.net.httpserver. */
    private class TestHttpServer(
        private val handler: (
            method: String,
            path: String,
            query: String?,
            headers: Map<String, String>,
            body: String,
        ) -> Pair<Int, String>,
    ) : Closeable {
        private val socket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))

        @Volatile
        private var running = true

        val baseUrl: String get() = "http://127.0.0.1:${socket.localPort}"

        init {
            thread(isDaemon = true, name = "gemini-scanner-test-server") {
                while (running) {
                    val client = try {
                        socket.accept()
                    } catch (_: IOException) {
                        break
                    }
                    runCatching { client.use { respond(it) } }
                }
            }
        }

        private fun respond(client: java.net.Socket) {
            val input = BufferedInputStream(client.getInputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0).orEmpty()
            val target = parts.getOrNull(1).orEmpty()
            val querySeparator = target.indexOf('?')
            val path = if (querySeparator >= 0) target.substring(0, querySeparator) else target
            val query = if (querySeparator >= 0) target.substring(querySeparator + 1) else null

            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                        line.substring(colon + 1).trim()
                }
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val bodyBytes = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val read = input.read(bodyBytes, offset, contentLength - offset)
                if (read < 0) break
                offset += read
            }
            val body = bodyBytes.toString(StandardCharsets.UTF_8).let {
                if (offset == contentLength) it else String(bodyBytes, 0, offset, StandardCharsets.UTF_8)
            }

            val (status, responseBody) = handler(method, path, query, headers, body)
            val responseBytes = responseBody.toByteArray(StandardCharsets.UTF_8)
            val reason = when (status) {
                200 -> "OK"
                401 -> "Unauthorized"
                403 -> "Forbidden"
                429 -> "Too Many Requests"
                500 -> "Internal Server Error"
                503 -> "Service Unavailable"
                else -> "Error"
            }

            val output = client.getOutputStream()
            output.write(
                (
                    "HTTP/1.1 $status $reason\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${responseBytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII),
            )
            output.write(responseBytes)
            output.flush()
        }

        private fun readLine(input: BufferedInputStream): String? {
            val buffer = ByteArrayOutputStream()
            var seenAny = false
            while (true) {
                val value = input.read()
                if (value == -1) {
                    return if (seenAny) buffer.toString(StandardCharsets.US_ASCII.name()) else null
                }
                seenAny = true
                if (value == '\n'.code) {
                    val bytes = buffer.toByteArray()
                    val end = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                        bytes.size - 1
                    } else {
                        bytes.size
                    }
                    return String(bytes, 0, end, StandardCharsets.US_ASCII)
                }
                buffer.write(value)
            }
        }

        override fun close() {
            running = false
            runCatching { socket.close() }
        }
    }
}
