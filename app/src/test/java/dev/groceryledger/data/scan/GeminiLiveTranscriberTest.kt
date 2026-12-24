package dev.groceryledger.data.scan

import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.domain.scan.LiveTranscriptionConfig
import dev.groceryledger.domain.scan.LiveTranscriptionEvent
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GeminiLiveTranscriberTest {

    @Test
    fun buildSetupMessage_includesSmartModeModelVocabAndSourceText() {
        val vocab = (1..120).map { "Item $it" } + listOf("Item 1", "  ", "Amul Milk")
        val json = JSONObject(
            GeminiLiveTranscribeJson.buildSetupMessage(
                LiveTranscriptionConfig(
                    customVocabulary = vocab,
                    sourceText = "  Milk 60  ",
                ),
            ),
        )

        val setup = json.getJSONObject("setup")
        assertEquals("models/gemini-transcribe-live-1", setup.getString("model"))
        val modalities = setup.getJSONObject("generationConfig").getJSONArray("responseModalities")
        assertEquals(1, modalities.length())
        assertEquals("TEXT", modalities.getString(0))

        val transcription = setup.getJSONObject("inputAudioTranscription")
        assertEquals("SMART", transcription.getString("mode"))
        assertEquals("Milk 60", transcription.getString("sourceText"))
        assertFalse(transcription.has("wordTimestamp"))
        assertFalse(transcription.has("diarization"))

        val vocabJson = transcription.getJSONArray("customVocabulary")
        assertEquals(100, vocabJson.length())
        assertEquals("Item 1", vocabJson.getString(0))
        assertEquals("Item 100", vocabJson.getString(99))
    }

    @Test
    fun buildSetupMessage_omitsOptionalFieldsWhenEmptyAndTruncatesUtf8Safely() {
        val emptyJson = JSONObject(
            GeminiLiveTranscribeJson.buildSetupMessage(
                LiveTranscriptionConfig(customVocabulary = listOf(" ", ""), sourceText = "   "),
            ),
        )
        val emptyTranscription = emptyJson.getJSONObject("setup").getJSONObject("inputAudioTranscription")
        assertEquals("SMART", emptyTranscription.getString("mode"))
        assertFalse(emptyTranscription.has("customVocabulary"))
        assertFalse(emptyTranscription.has("sourceText"))

        // Each '₹' is 3 bytes in UTF-8; 25_000 copies = 75_000 bytes > 60_000 byte cap.
        val longSource = "₹".repeat(25_000)
        val truncatedJson = JSONObject(
            GeminiLiveTranscribeJson.buildSetupMessage(
                LiveTranscriptionConfig(sourceText = longSource),
            ),
        )
        val truncated = truncatedJson
            .getJSONObject("setup")
            .getJSONObject("inputAudioTranscription")
            .getString("sourceText")
        val truncatedBytes = truncated.toByteArray(StandardCharsets.UTF_8)
        assertTrue(truncatedBytes.size <= GeminiLiveTranscribeJson.MAX_SOURCE_TEXT_BYTES)
        assertEquals(0, truncatedBytes.size % 3)
        assertTrue(truncated.all { it == '₹' })
    }

    @Test
    fun buildAudioChunkAndStreamEndMessages_matchWireFormat() {
        val pcm = byteArrayOf(1, 2, 3, 4, -5, -6)
        val chunkRoot = JSONObject(GeminiLiveTranscribeJson.buildAudioChunkMessage(pcm))
        val audio = chunkRoot.getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        assertArrayEquals(pcm, Base64.getDecoder().decode(audio.getString("data")))

        val endRoot = JSONObject(GeminiLiveTranscribeJson.buildAudioStreamEndMessage())
        assertTrue(endRoot.getJSONObject("realtimeInput").getBoolean("audioStreamEnd"))
    }

    @Test
    fun parseServerMessage_handlesSetupInterimFinalNullClearTurnGoAwayAndError() {
        assertEquals(
            listOf(LiveServerMessage.SetupComplete),
            GeminiLiveTranscribeJson.parseServerMessage("""{"setupComplete":{}}"""),
        )
        assertEquals(
            listOf(LiveServerMessage.InterimTranscript("milk six")),
            GeminiLiveTranscribeJson.parseServerMessage(
                """{"serverContent":{"interimInputTranscription":{"text":"milk six"}}}""",
            ),
        )
        assertEquals(
            listOf(
                LiveServerMessage.FinalTranscript("Milk 60"),
                LiveServerMessage.TurnComplete,
            ),
            GeminiLiveTranscribeJson.parseServerMessage(
                """{"serverContent":{"inputTranscription":{"text":"Milk 60"},"turnComplete":true}}""",
            ),
        )
        assertEquals(
            listOf(LiveServerMessage.FinalTranscript("")),
            GeminiLiveTranscribeJson.parseServerMessage(
                """{"serverContent":{"inputTranscription":{"text":null}}}""",
            ),
        )
        assertEquals(
            listOf(LiveServerMessage.FinalTranscript("")),
            GeminiLiveTranscribeJson.parseServerMessage(
                """{"serverContent":{"inputTranscription":{}}}""",
            ),
        )
        assertEquals(
            listOf(LiveServerMessage.GoAway),
            GeminiLiveTranscribeJson.parseServerMessage("""{"goAway":{"timeLeft":"10s"}}"""),
        )
        assertEquals(
            listOf(LiveServerMessage.ServerError("quota exceeded")),
            GeminiLiveTranscribeJson.parseServerMessage(
                """{"error":{"code":429,"message":"quota exceeded"}}""",
            ),
        )
    }

    @Test
    fun startSession_streamsAudioAndHandlesBinaryFragmentedAndTextFrames() = runBlocking {
        val receivedFrames = CopyOnWriteArrayList<String>()
        val receivedHeaders = Collections.synchronizedMap(mutableMapOf<String, String>())
        val pongReceived = CountDownLatch(1)
        val serverDone = CountDownLatch(1)
        val serverError = CopyOnWriteArrayList<Throwable>()

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            try {
                server.accept().use { client ->
                    val input = BufferedInputStream(client.getInputStream())
                    val output = client.getOutputStream()

                    val headers = readHttpHeaders(input)
                    receivedHeaders.putAll(headers)
                    val accept = LiveWebSocketClient.computeAcceptKey(
                        requireNotNull(headers["sec-websocket-key"]),
                    )
                    val response = buildString {
                        append("HTTP/1.1 101 Switching Protocols\r\n")
                        append("Upgrade: websocket\r\n")
                        append("Connection: Upgrade\r\n")
                        append("Sec-WebSocket-Accept: ").append(accept).append("\r\n\r\n")
                    }
                    output.write(response.toByteArray(StandardCharsets.US_ASCII))
                    output.flush()

                    // 1. Setup frame
                    val setupFrame = readClientFrame(input)
                    assertEquals(0x1, setupFrame.opcode)
                    receivedFrames += String(setupFrame.payload, StandardCharsets.UTF_8)

                    // Respond with setupComplete as a binary frame (0x2), matching BidiGenerateContent.
                    writeServerFrame(
                        output,
                        opcode = 0x2,
                        fin = true,
                        payload = """{"setupComplete":{}}""".toByteArray(StandardCharsets.UTF_8),
                    )

                    // 2. Audio chunk frame
                    val audioFrame = readClientFrame(input)
                    assertEquals(0x1, audioFrame.opcode)
                    receivedFrames += String(audioFrame.payload, StandardCharsets.UTF_8)

                    // Send PING and verify client sends PONG
                    writeServerFrame(
                        output,
                        opcode = 0x9,
                        fin = true,
                        payload = "hi".toByteArray(StandardCharsets.UTF_8),
                    )
                    val pongFrame = readClientFrame(input)
                    if (pongFrame.opcode == 0xA && String(pongFrame.payload, StandardCharsets.UTF_8) == "hi") {
                        pongReceived.countDown()
                    }

                    // Send interim transcription as a text frame (0x1)
                    writeServerFrame(
                        output,
                        opcode = 0x1,
                        fin = true,
                        payload = """{"serverContent":{"interimInputTranscription":{"text":"milk sixty"}}}"""
                            .toByteArray(StandardCharsets.UTF_8),
                    )

                    // 3. audioStreamEnd frame
                    val endFrame = readClientFrame(input)
                    assertEquals(0x1, endFrame.opcode)
                    receivedFrames += String(endFrame.payload, StandardCharsets.UTF_8)

                    // Send final transcription as a fragmented binary message (0x2 then 0x0)
                    val finalJson =
                        """{"serverContent":{"inputTranscription":{"text":"Milk 60"},"turnComplete":true}}"""
                            .toByteArray(StandardCharsets.UTF_8)
                    val split = finalJson.size / 2
                    writeServerFrame(output, opcode = 0x2, fin = false, payload = finalJson.copyOfRange(0, split))
                    writeServerFrame(
                        output,
                        opcode = 0x0,
                        fin = true,
                        payload = finalJson.copyOfRange(split, finalJson.size),
                    )
                }
            } catch (t: Throwable) {
                serverError += t
            } finally {
                serverDone.countDown()
            }
        }

        try {
            val transcriber = GeminiLiveTranscriber(
                endpointUrl = "ws://127.0.0.1:${server.localPort}/ws/test",
                keyProvider = { "test-key-123" },
                setupTimeoutMs = 5_000L,
                finalizeTimeoutMs = 5_000L,
            )
            val events = CopyOnWriteArrayList<LiveTranscriptionEvent>()
            val interimLatch = CountDownLatch(1)

            val session = transcriber.startSession(
                LiveTranscriptionConfig(
                    customVocabulary = listOf("Amul Milk", "Coriander"),
                    sourceText = "Bread 40",
                ),
            ) { event ->
                events += event
                if (event is LiveTranscriptionEvent.Interim) {
                    interimLatch.countDown()
                }
            }

            assertNotNull(session)
            val samplePcm = byteArrayOf(10, 20, 30, 40)
            session!!.sendAudioChunk(samplePcm)
            assertTrue("Expected interim event", interimLatch.await(5, TimeUnit.SECONDS))
            assertTrue("Expected PONG response to PING", pongReceived.await(5, TimeUnit.SECONDS))

            session.endAudioStream()
            assertTrue("Expected server thread completion", serverDone.await(5, TimeUnit.SECONDS))
            assertTrue("Unexpected server error: $serverError", serverError.isEmpty())

            assertEquals("test-key-123", receivedHeaders["x-goog-api-key"])
            assertEquals(3, receivedFrames.size)

            val setupJson = JSONObject(receivedFrames[0]).getJSONObject("setup")
            assertEquals("models/gemini-transcribe-live-1", setupJson.getString("model"))
            assertEquals(
                "Bread 40",
                setupJson.getJSONObject("inputAudioTranscription").getString("sourceText"),
            )

            val audioJson = JSONObject(receivedFrames[1])
                .getJSONObject("realtimeInput")
                .getJSONObject("audio")
            assertEquals("audio/pcm;rate=16000", audioJson.getString("mimeType"))
            assertArrayEquals(samplePcm, Base64.getDecoder().decode(audioJson.getString("data")))

            assertTrue(
                JSONObject(receivedFrames[2])
                    .getJSONObject("realtimeInput")
                    .getBoolean("audioStreamEnd"),
            )

            assertTrue(events.contains(LiveTranscriptionEvent.Ready))
            assertTrue(events.contains(LiveTranscriptionEvent.Interim("milk sixty")))
            assertTrue(events.contains(LiveTranscriptionEvent.Final("Milk 60")))
        } finally {
            server.close()
            serverThread.join(2_000L)
        }
    }

    @Test
    fun startSession_mapsHttp401And429Failures() = runBlocking {
        assertEquals(BillScanFailure.INVALID_API_KEY, runHttpErrorHandshake(401, "Unauthorized"))
        assertEquals(BillScanFailure.RATE_LIMITED, runHttpErrorHandshake(429, "Too Many Requests"))
    }

    @Test
    fun startSession_withoutApiKeyEmitsMissingKeyFailure() = runBlocking {
        val events = mutableListOf<LiveTranscriptionEvent>()
        val transcriber = GeminiLiveTranscriber(
            endpointUrl = "ws://127.0.0.1:1/unused",
            keyProvider = { null },
        )

        val session = transcriber.startSession(LiveTranscriptionConfig()) { events += it }
        assertNull(session)
        assertEquals(listOf(LiveTranscriptionEvent.Failed(BillScanFailure.MISSING_API_KEY)), events)
    }

    @Test
    fun startSession_mapsClose1008BeforeSetupToInvalidApiKey() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { client ->
                    val input = BufferedInputStream(client.getInputStream())
                    val output = client.getOutputStream()
                    val headers = readHttpHeaders(input)
                    val accept = LiveWebSocketClient.computeAcceptKey(
                        requireNotNull(headers["sec-websocket-key"]),
                    )
                    output.write(
                        ("HTTP/1.1 101 Switching Protocols\r\n" +
                            "Upgrade: websocket\r\n" +
                            "Connection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $accept\r\n\r\n")
                            .toByteArray(StandardCharsets.US_ASCII),
                    )
                    output.flush()
                    readClientFrame(input)

                    val reasonBytes = "API key not valid".toByteArray(StandardCharsets.UTF_8)
                    val closePayload = ByteArray(2 + reasonBytes.size)
                    closePayload[0] = ((1008 shr 8) and 0xFF).toByte()
                    closePayload[1] = (1008 and 0xFF).toByte()
                    System.arraycopy(reasonBytes, 0, closePayload, 2, reasonBytes.size)
                    writeServerFrame(output, opcode = 0x8, fin = true, payload = closePayload)
                }
            }
        }

        try {
            val events = CopyOnWriteArrayList<LiveTranscriptionEvent>()
            val transcriber = GeminiLiveTranscriber(
                endpointUrl = "ws://127.0.0.1:${server.localPort}/ws/test",
                keyProvider = { "bad-key" },
                setupTimeoutMs = 5_000L,
            )

            val session = transcriber.startSession(LiveTranscriptionConfig()) { events += it }
            assertNull(session)
            val failed = events.filterIsInstance<LiveTranscriptionEvent.Failed>().single()
            assertEquals(BillScanFailure.INVALID_API_KEY, failed.reason)
            assertEquals("API key not valid", failed.detail)
        } finally {
            server.close()
            serverThread.join(2_000L)
        }
    }

    private suspend fun runHttpErrorHandshake(statusCode: Int, statusText: String): BillScanFailure {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { client ->
                    val input = BufferedInputStream(client.getInputStream())
                    readHttpHeaders(input)
                    client.getOutputStream().write(
                        "HTTP/1.1 $statusCode $statusText\r\nContent-Length: 0\r\n\r\n"
                            .toByteArray(StandardCharsets.US_ASCII),
                    )
                    client.getOutputStream().flush()
                }
            }
        }
        return try {
            val events = CopyOnWriteArrayList<LiveTranscriptionEvent>()
            val transcriber = GeminiLiveTranscriber(
                endpointUrl = "ws://127.0.0.1:${server.localPort}/ws/test",
                keyProvider = { "some-key" },
            )
            val session = transcriber.startSession(LiveTranscriptionConfig()) { events += it }
            assertNull(session)
            events.filterIsInstance<LiveTranscriptionEvent.Failed>().single().reason
        } finally {
            server.close()
            serverThread.join(2_000L)
        }
    }

    private data class ClientFrame(val opcode: Int, val payload: ByteArray)

    private fun readHttpHeaders(input: InputStream): Map<String, String> {
        val headers = mutableMapOf<String, String>()
        // Request line
        readLine(input)
        while (true) {
            val line = readLine(input)
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] =
                    line.substring(colon + 1).trim()
            }
        }
        return headers
    }

    private fun readLine(input: InputStream): String {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) break
            if (prev == '\r'.code && b == '\n'.code) {
                val bytes = out.toByteArray()
                return String(bytes, 0, (bytes.size - 1).coerceAtLeast(0), StandardCharsets.US_ASCII)
            }
            out.write(b)
            prev = b
        }
        return out.toString(StandardCharsets.US_ASCII.name())
    }

    private fun readClientFrame(input: InputStream): ClientFrame {
        val b0 = input.read()
        val b1 = input.read()
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        val initialLen = b1 and 0x7F
        val len = when (initialLen) {
            in 0..125 -> initialLen
            126 -> ((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)
            else -> error("Unexpected 64-bit length in test")
        }
        val mask = if (masked) readExact(input, 4) else null
        val payload = readExact(input, len)
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
        }
        return ClientFrame(opcode, payload)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(buf, offset, count - offset)
            check(n >= 0) { "Unexpected EOF" }
            offset += n
        }
        return buf
    }

    private fun writeServerFrame(
        output: OutputStream,
        opcode: Int,
        fin: Boolean,
        payload: ByteArray,
    ) {
        output.write((if (fin) 0x80 else 0x00) or (opcode and 0x0F))
        when {
            payload.size <= 125 -> output.write(payload.size)
            payload.size <= 65_535 -> {
                output.write(126)
                output.write((payload.size shr 8) and 0xFF)
                output.write(payload.size and 0xFF)
            }
            else -> error("Payload too large for test helper")
        }
        output.write(payload)
        output.flush()
    }
}
