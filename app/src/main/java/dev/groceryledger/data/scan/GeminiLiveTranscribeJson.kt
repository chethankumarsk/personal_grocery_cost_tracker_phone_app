package dev.groceryledger.data.scan

import dev.groceryledger.domain.scan.LiveTranscriptionConfig
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64

internal sealed interface LiveServerMessage {
    data object SetupComplete : LiveServerMessage
    data class InterimTranscript(val text: String) : LiveServerMessage
    data class FinalTranscript(val text: String) : LiveServerMessage
    data object TurnComplete : LiveServerMessage
    data object GoAway : LiveServerMessage
    data class ServerError(val message: String) : LiveServerMessage
}

internal object GeminiLiveTranscribeJson {
    const val MODEL_ID = "gemini-transcribe-live-1"
    const val MODEL_RESOURCE = "models/$MODEL_ID"
    const val AUDIO_MIME_TYPE = "audio/pcm;rate=16000"
    const val MAX_CUSTOM_VOCABULARY = 100
    const val MAX_SOURCE_TEXT_BYTES = 60_000

    fun buildSetupMessage(config: LiveTranscriptionConfig): String {
        val transcriptionConfig = JSONObject()
            .put("mode", "SMART")

        val vocab = config.customVocabulary
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_CUSTOM_VOCABULARY)
        if (vocab.isNotEmpty()) {
            val vocabArray = JSONArray()
            vocab.forEach { vocabArray.put(it) }
            transcriptionConfig.put("customVocabulary", vocabArray)
        }

        val sourceText = config.sourceText?.trim().orEmpty()
        if (sourceText.isNotEmpty()) {
            transcriptionConfig.put("sourceText", truncateUtf8(sourceText, MAX_SOURCE_TEXT_BYTES))
        }

        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray().put("TEXT"))

        val setup = JSONObject()
            .put("model", MODEL_RESOURCE)
            .put("generationConfig", generationConfig)
            .put("inputAudioTranscription", transcriptionConfig)

        return JSONObject()
            .put("setup", setup)
            .toString()
    }

    fun buildAudioChunkMessage(pcm16kMonoLe: ByteArray): String {
        val encoded = Base64.getEncoder().encodeToString(pcm16kMonoLe)
        val audio = JSONObject()
            .put("data", encoded)
            .put("mimeType", AUDIO_MIME_TYPE)
        return JSONObject()
            .put("realtimeInput", JSONObject().put("audio", audio))
            .toString()
    }

    fun buildAudioStreamEndMessage(): String =
        JSONObject()
            .put("realtimeInput", JSONObject().put("audioStreamEnd", true))
            .toString()

    fun parseServerMessage(jsonText: String): List<LiveServerMessage> {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val root = JSONObject(trimmed)
        val events = mutableListOf<LiveServerMessage>()

        if (root.has("setupComplete")) {
            events += LiveServerMessage.SetupComplete
        }

        val errorObj = root.optJSONObject("error")
        if (errorObj != null) {
            val message = errorObj.optString("message", "").trim()
                .ifEmpty { errorObj.optString("status", "").trim() }
            events += LiveServerMessage.ServerError(message)
        }

        val serverContent = root.optJSONObject("serverContent")
        if (serverContent != null) {
            val interim = serverContent.optJSONObject("interimInputTranscription")
            if (interim != null) {
                val text = if (interim.isNull("text")) "" else interim.optString("text", "")
                events += LiveServerMessage.InterimTranscript(text)
            }

            val finalObj = serverContent.optJSONObject("inputTranscription")
            if (finalObj != null) {
                // In SMART mode, unset/null text means the buffer was cleared (e.g. "Delete everything").
                val text = if (finalObj.isNull("text")) "" else finalObj.optString("text", "")
                events += LiveServerMessage.FinalTranscript(text)
            }

            if (serverContent.optBoolean("generationComplete", false) ||
                serverContent.optBoolean("turnComplete", false)
            ) {
                events += LiveServerMessage.TurnComplete
            }
        }

        if (root.has("goAway")) {
            events += LiveServerMessage.GoAway
        }

        return events
    }

    private fun truncateUtf8(value: String, maxBytes: Int): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size <= maxBytes) return value

        var length = maxBytes
        // Back off any trailing UTF-8 continuation bytes so we never split a multi-byte character.
        while (length > 0 && (bytes[length].toInt() and 0xC0) == 0x80) {
            length--
        }
        return String(bytes, 0, length, StandardCharsets.UTF_8)
    }
}
