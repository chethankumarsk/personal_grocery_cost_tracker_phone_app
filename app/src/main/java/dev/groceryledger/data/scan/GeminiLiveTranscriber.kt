package dev.groceryledger.data.scan

import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.domain.scan.LiveTranscriber
import dev.groceryledger.domain.scan.LiveTranscriptionConfig
import dev.groceryledger.domain.scan.LiveTranscriptionEvent
import dev.groceryledger.domain.scan.LiveTranscriptionSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class GeminiLiveTranscriber(
    private val endpointUrl: String = DEFAULT_ENDPOINT_URL,
    private val keyProvider: () -> String?,
    private val setupTimeoutMs: Long = DEFAULT_SETUP_TIMEOUT_MS,
    private val finalizeTimeoutMs: Long = DEFAULT_FINALIZE_TIMEOUT_MS,
) : LiveTranscriber {

    override suspend fun startSession(
        config: LiveTranscriptionConfig,
        onEvent: (LiveTranscriptionEvent) -> Unit,
    ): LiveTranscriptionSession? {
        val apiKey = withContext(Dispatchers.IO) { keyProvider()?.trim().orEmpty() }
        if (apiKey.isEmpty()) {
            onEvent(LiveTranscriptionEvent.Failed(BillScanFailure.MISSING_API_KEY))
            return null
        }

        val socket = try {
            withContext(Dispatchers.IO) {
                LiveWebSocketClient.connect(
                    url = endpointUrl,
                    headers = mapOf(API_KEY_HEADER to apiKey),
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (http: WebSocketHttpException) {
            onEvent(
                LiveTranscriptionEvent.Failed(
                    reason = mapHttpFailure(http.statusCode),
                    detail = "HTTP ${http.statusCode}",
                ),
            )
            return null
        } catch (_: IOException) {
            onEvent(LiveTranscriptionEvent.Failed(BillScanFailure.NETWORK))
            return null
        }

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val setupReady = CompletableDeferred<Boolean>()
        val finalizeDone = CompletableDeferred<Unit>()
        val closingIntentionally = AtomicBoolean(false)
        val endStreamRequested = AtomicBoolean(false)
        val setupCompleted = AtomicBoolean(false)
        val terminalDelivered = AtomicBoolean(false)

        fun emitTerminal(event: LiveTranscriptionEvent) {
            if (terminalDelivered.compareAndSet(false, true)) {
                onEvent(event)
            }
        }

        try {
            withContext(Dispatchers.IO) {
                socket.sendText(GeminiLiveTranscribeJson.buildSetupMessage(config))
            }
        } catch (cancellation: CancellationException) {
            socket.close()
            sessionScope.cancel()
            throw cancellation
        } catch (_: IOException) {
            socket.close()
            sessionScope.cancel()
            emitTerminal(LiveTranscriptionEvent.Failed(BillScanFailure.NETWORK))
            return null
        }

        sessionScope.launch {
            try {
                while (true) {
                    val frame = socket.readMessage() ?: break
                    when (frame) {
                        is WebSocketFrame.Text -> {
                            val messages = try {
                                GeminiLiveTranscribeJson.parseServerMessage(frame.text)
                            } catch (_: JSONException) {
                                continue
                            }
                            for (message in messages) {
                                when (message) {
                                    LiveServerMessage.SetupComplete -> {
                                        if (setupCompleted.compareAndSet(false, true)) {
                                            setupReady.complete(true)
                                            onEvent(LiveTranscriptionEvent.Ready)
                                        }
                                    }
                                    is LiveServerMessage.InterimTranscript -> {
                                        onEvent(LiveTranscriptionEvent.Interim(message.text))
                                    }
                                    is LiveServerMessage.FinalTranscript -> {
                                        onEvent(LiveTranscriptionEvent.Final(message.text))
                                        if (endStreamRequested.get()) {
                                            finalizeDone.complete(Unit)
                                        }
                                    }
                                    LiveServerMessage.TurnComplete -> {
                                        if (endStreamRequested.get()) {
                                            finalizeDone.complete(Unit)
                                        }
                                    }
                                    LiveServerMessage.GoAway -> {
                                        finalizeDone.complete(Unit)
                                        emitTerminal(LiveTranscriptionEvent.Closed)
                                        return@launch
                                    }
                                    is LiveServerMessage.ServerError -> {
                                        setupReady.complete(false)
                                        finalizeDone.complete(Unit)
                                        emitTerminal(
                                            LiveTranscriptionEvent.Failed(
                                                BillScanFailure.SERVER,
                                                message.message.ifBlank { null },
                                            ),
                                        )
                                        return@launch
                                    }
                                }
                            }
                        }
                        is WebSocketFrame.Close -> {
                            setupReady.complete(false)
                            finalizeDone.complete(Unit)
                            if (closingIntentionally.get() || frame.code == LiveWebSocketClient.CLOSE_NORMAL) {
                                emitTerminal(LiveTranscriptionEvent.Closed)
                            } else {
                                val failure = mapCloseFailure(
                                    code = frame.code,
                                    reason = frame.reason,
                                    setupCompleted = setupCompleted.get(),
                                )
                                emitTerminal(
                                    LiveTranscriptionEvent.Failed(
                                        reason = failure,
                                        detail = frame.reason.ifBlank { "WS ${frame.code}" },
                                    ),
                                )
                            }
                            return@launch
                        }
                    }
                }

                setupReady.complete(false)
                finalizeDone.complete(Unit)
                if (closingIntentionally.get() || endStreamRequested.get()) {
                    emitTerminal(LiveTranscriptionEvent.Closed)
                } else {
                    emitTerminal(LiveTranscriptionEvent.Failed(BillScanFailure.NETWORK))
                }
            } catch (_: IOException) {
                setupReady.complete(false)
                finalizeDone.complete(Unit)
                if (closingIntentionally.get()) {
                    emitTerminal(LiveTranscriptionEvent.Closed)
                } else {
                    emitTerminal(LiveTranscriptionEvent.Failed(BillScanFailure.NETWORK))
                }
            } finally {
                socket.close()
                sessionScope.cancel()
            }
        }

        val ready = withTimeoutOrNull(setupTimeoutMs) { setupReady.await() }
        if (ready != true) {
            closingIntentionally.set(true)
            socket.close()
            sessionScope.cancel()
            if (ready == null) {
                emitTerminal(LiveTranscriptionEvent.Failed(BillScanFailure.NETWORK))
            }
            return null
        }

        return object : LiveTranscriptionSession {
            override suspend fun sendAudioChunk(pcm16kMonoLe: ByteArray) {
                if (pcm16kMonoLe.isEmpty() || closingIntentionally.get()) return
                withContext(Dispatchers.IO) {
                    socket.sendText(GeminiLiveTranscribeJson.buildAudioChunkMessage(pcm16kMonoLe))
                }
            }

            override suspend fun endAudioStream() {
                if (closingIntentionally.get()) return
                endStreamRequested.set(true)
                try {
                    withContext(Dispatchers.IO) {
                        socket.sendText(GeminiLiveTranscribeJson.buildAudioStreamEndMessage())
                    }
                    withTimeoutOrNull(finalizeTimeoutMs) { finalizeDone.await() }
                    withContext(Dispatchers.IO) {
                        socket.sendClose()
                    }
                } finally {
                    close()
                }
            }

            override fun close() {
                closingIntentionally.set(true)
                finalizeDone.complete(Unit)
                socket.close()
                sessionScope.cancel()
            }
        }
    }

    private fun mapHttpFailure(status: Int): BillScanFailure = when (status) {
        401, 403 -> BillScanFailure.INVALID_API_KEY
        429 -> BillScanFailure.RATE_LIMITED
        in 500..599 -> BillScanFailure.SERVER
        else -> BillScanFailure.SERVER
    }

    private fun mapCloseFailure(
        code: Int,
        reason: String,
        setupCompleted: Boolean,
    ): BillScanFailure {
        val lower = reason.lowercase(Locale.ROOT)
        return when {
            lower.contains("api key") ||
                lower.contains("permission") ||
                lower.contains("unauthorized") ||
                lower.contains("unauthenticated") ||
                (code == 1008 && !setupCompleted) -> BillScanFailure.INVALID_API_KEY
            lower.contains("quota") || lower.contains("rate limit") || lower.contains("resource exhausted") ->
                BillScanFailure.RATE_LIMITED
            code == 1007 || code == 1011 -> BillScanFailure.SERVER
            else -> BillScanFailure.NETWORK
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

        private const val API_KEY_HEADER = "x-goog-api-key"
        private const val DEFAULT_SETUP_TIMEOUT_MS = 10_000L
        private const val DEFAULT_FINALIZE_TIMEOUT_MS = 4_000L
    }
}
