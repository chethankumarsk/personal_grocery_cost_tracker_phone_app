package dev.groceryledger.domain.scan

data class LiveTranscriptionConfig(
    val customVocabulary: List<String> = emptyList(),
    val sourceText: String? = null,
)

sealed interface LiveTranscriptionEvent {
    data object Ready : LiveTranscriptionEvent
    data class Interim(val text: String) : LiveTranscriptionEvent
    data class Final(val text: String) : LiveTranscriptionEvent
    data class Failed(val reason: BillScanFailure, val detail: String? = null) : LiveTranscriptionEvent
    data object Closed : LiveTranscriptionEvent
}

interface LiveTranscriptionSession {
    suspend fun sendAudioChunk(pcm16kMonoLe: ByteArray)
    suspend fun endAudioStream()
    fun close()
}

interface LiveTranscriber {
    suspend fun startSession(
        config: LiveTranscriptionConfig,
        onEvent: (LiveTranscriptionEvent) -> Unit,
    ): LiveTranscriptionSession?
}

/** Streams 16 kHz, 16-bit little-endian mono PCM audio chunks until cancelled. */
interface VoiceAudioCapture {
    suspend fun streamPcm16k(onChunk: suspend (ByteArray) -> Unit)
}
