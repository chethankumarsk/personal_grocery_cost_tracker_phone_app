package dev.groceryledger.data.scan

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.groceryledger.domain.scan.VoiceAudioCapture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Captures 16 kHz, 16-bit little-endian mono PCM audio in 100 ms chunks purely in RAM.
 * Callers must check/request `RECORD_AUDIO` before invoking [streamPcm16k].
 */
class AndroidVoiceAudioCapture : VoiceAudioCapture {

    @SuppressLint("MissingPermission")
    override suspend fun streamPcm16k(onChunk: suspend (ByteArray) -> Unit) =
        withContext(Dispatchers.IO) {
            val minBufferBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBufferBytes <= 0) {
                throw IOException("Unsupported 16 kHz mono PCM recording configuration")
            }

            val bufferSize = maxOf(minBufferBytes * 2, CHUNK_BYTES * 4)
            val recorder = createRecorder(bufferSize)
                ?: throw IOException("Could not initialize microphone recorder")

            val chunkBuffer = ByteArray(CHUNK_BYTES)
            try {
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IOException("Microphone recording failed to start")
                }

                while (currentCoroutineContext().isActive) {
                    var offset = 0
                    while (offset < CHUNK_BYTES && currentCoroutineContext().isActive) {
                        val read = recorder.read(chunkBuffer, offset, CHUNK_BYTES - offset)
                        if (read < 0) {
                            throw IOException("AudioRecord read error: $read")
                        }
                        if (read == 0) break
                        offset += read
                    }
                    if (offset > 0 && currentCoroutineContext().isActive) {
                        onChunk(chunkBuffer.copyOf(offset))
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }

    @SuppressLint("MissingPermission")
    private fun createRecorder(bufferSize: Int): AudioRecord? {
        for (source in AUDIO_SOURCES) {
            val candidate = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
            }.getOrNull() ?: continue

            if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                return candidate
            }
            runCatching { candidate.release() }
        }
        return null
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        /** 100 ms of 16 kHz, 16-bit mono PCM (1,600 samples * 2 bytes). */
        const val CHUNK_BYTES = 3_200

        private val AUDIO_SOURCES = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
    }
}
