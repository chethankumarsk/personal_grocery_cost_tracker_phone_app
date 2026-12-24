package dev.groceryledger.data.scan

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal class WebSocketHttpException(
    val statusCode: Int,
    message: String,
) : IOException(message)

internal sealed interface WebSocketFrame {
    data class Text(val text: String) : WebSocketFrame
    data class Close(val code: Int, val reason: String) : WebSocketFrame
}

/**
 * Minimal RFC 6455 WebSocket client built on JVM sockets/SSLSocket so the app keeps
 * zero third-party networking dependencies. Supports `wss://` (with HTTPS hostname
 * verification) and `ws://` (for loopback unit tests).
 */
internal class LiveWebSocketClient private constructor(
    private val socket: Socket,
    private val input: BufferedInputStream,
    private val output: OutputStream,
) {
    private val writeLock = Any()
    private val random = SecureRandom()
    private val closed = AtomicBoolean(false)

    fun sendText(text: String) {
        val payload = text.toByteArray(StandardCharsets.UTF_8)
        sendFrame(OPCODE_TEXT, payload)
    }

    fun sendClose(code: Int = CLOSE_NORMAL) {
        if (closed.get()) return
        val payload = byteArrayOf(
            ((code shr 8) and 0xFF).toByte(),
            (code and 0xFF).toByte(),
        )
        runCatching { sendFrame(OPCODE_CLOSE, payload) }
    }

    fun readMessage(): WebSocketFrame? {
        val messageBuffer = ByteArrayOutputStream()
        var messageOpcode = -1

        while (true) {
            val firstByte = input.read()
            if (firstByte == -1) return null
            val secondByte = input.read()
            if (secondByte == -1) return null

            val fin = (firstByte and 0x80) != 0
            val opcode = firstByte and 0x0F
            val masked = (secondByte and 0x80) != 0
            val payloadLength = readPayloadLength(secondByte and 0x7F)
            if (payloadLength > MAX_MESSAGE_BYTES) {
                throw IOException("WebSocket frame exceeds max size")
            }

            val maskKey = if (masked) readExact(4) else null
            val payload = readExact(payloadLength.toInt())
            if (maskKey != null) {
                for (index in payload.indices) {
                    payload[index] = (payload[index].toInt() xor maskKey[index % 4].toInt()).toByte()
                }
            }

            when (opcode) {
                OPCODE_PING -> {
                    runCatching { sendFrame(OPCODE_PONG, payload) }
                }
                OPCODE_PONG -> Unit
                OPCODE_CLOSE -> {
                    val code = if (payload.size >= 2) {
                        ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                    } else {
                        CLOSE_NORMAL
                    }
                    val reason = if (payload.size > 2) {
                        String(payload, 2, payload.size - 2, StandardCharsets.UTF_8)
                    } else {
                        ""
                    }
                    sendClose(code)
                    return WebSocketFrame.Close(code, reason)
                }
                OPCODE_TEXT, OPCODE_BINARY -> {
                    messageBuffer.reset()
                    messageOpcode = opcode
                    messageBuffer.write(payload)
                    if (fin) {
                        return WebSocketFrame.Text(
                            messageBuffer.toString(StandardCharsets.UTF_8.name()),
                        )
                    }
                }
                OPCODE_CONTINUATION -> {
                    if (messageOpcode == -1) {
                        throw IOException("Unexpected WebSocket continuation frame")
                    }
                    if (messageBuffer.size() + payload.size > MAX_MESSAGE_BYTES) {
                        throw IOException("Fragmented WebSocket message exceeds max size")
                    }
                    messageBuffer.write(payload)
                    if (fin) {
                        val decoded = messageBuffer.toString(StandardCharsets.UTF_8.name())
                        messageBuffer.reset()
                        messageOpcode = -1
                        return WebSocketFrame.Text(decoded)
                    }
                }
                else -> throw IOException("Unsupported WebSocket opcode: $opcode")
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
    }

    private fun sendFrame(opcode: Int, payload: ByteArray) {
        if (closed.get()) throw IOException("WebSocket is closed")
        sendFrameUnchecked(opcode, payload)
    }

    private fun sendFrameUnchecked(opcode: Int, payload: ByteArray) {
        val mask = ByteArray(4)
        random.nextBytes(mask)
        val length = payload.size

        synchronized(writeLock) {
            output.write(0x80 or (opcode and 0x0F))
            when {
                length <= 125 -> output.write(0x80 or length)
                length <= 65_535 -> {
                    output.write(0x80 or 126)
                    output.write((length shr 8) and 0xFF)
                    output.write(length and 0xFF)
                }
                else -> {
                    output.write(0x80 or 127)
                    val longLen = length.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        output.write(((longLen shr shift) and 0xFFL).toInt())
                    }
                }
            }
            output.write(mask)
            val masked = ByteArray(length)
            for (index in 0 until length) {
                masked[index] = (payload[index].toInt() xor mask[index and 3].toInt()).toByte()
            }
            output.write(masked)
            output.flush()
        }
    }

    private fun readPayloadLength(initial: Int): Long = when (initial) {
        in 0..125 -> initial.toLong()
        126 -> {
            val bytes = readExact(2)
            (((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)).toLong()
        }
        127 -> {
            val bytes = readExact(8)
            var result = 0L
            for (b in bytes) {
                result = (result shl 8) or (b.toLong() and 0xFFL)
            }
            if (result < 0L) throw IOException("Negative WebSocket frame length")
            result
        }
        else -> throw IOException("Invalid WebSocket length prefix: $initial")
    }

    private fun readExact(count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read == -1) throw EOFException("Unexpected end of WebSocket stream")
            offset += read
        }
        return buffer
    }

    companion object {
        const val CLOSE_NORMAL = 1000

        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_BINARY = 0x2
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA
        private const val MAX_MESSAGE_BYTES = 4 * 1024 * 1024
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        fun connect(
            url: String,
            headers: Map<String, String> = emptyMap(),
            connectTimeoutMs: Int = 15_000,
            handshakeTimeoutMs: Int = 15_000,
        ): LiveWebSocketClient {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
                ?: throw IOException("Missing WebSocket scheme")
            val isSecure = when (scheme) {
                "wss" -> true
                "ws" -> false
                else -> throw IOException("Unsupported WebSocket scheme: $scheme")
            }
            val host = uri.host ?: throw IOException("Missing WebSocket host")
            val port = if (uri.port != -1) uri.port else if (isSecure) 443 else 80
            val rawPath = uri.rawPath.orEmpty().ifEmpty { "/" }
            val requestTarget = if (uri.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${uri.rawQuery}"

            val socket = openSocket(host, port, isSecure, connectTimeoutMs, handshakeTimeoutMs)
            try {
                val input = BufferedInputStream(socket.getInputStream())
                val output = socket.getOutputStream()

                val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
                val secKey = Base64.getEncoder().encodeToString(keyBytes)
                val hostHeader = if ((isSecure && port == 443) || (!isSecure && port == 80)) {
                    host
                } else {
                    "$host:$port"
                }

                val request = buildString {
                    append("GET ").append(requestTarget).append(" HTTP/1.1\r\n")
                    append("Host: ").append(hostHeader).append("\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: ").append(secKey).append("\r\n")
                    append("Sec-WebSocket-Version: 13\r\n")
                    for ((name, value) in headers) {
                        val cleanName = name.replace("\r", "").replace("\n", "")
                        val cleanValue = value.replace("\r", "").replace("\n", "")
                        append(cleanName).append(": ").append(cleanValue).append("\r\n")
                    }
                    append("\r\n")
                }
                output.write(request.toByteArray(StandardCharsets.US_ASCII))
                output.flush()

                val statusLine = readHeaderLine(input)
                    ?: throw IOException("Empty WebSocket handshake response")
                val statusCode = parseStatusCode(statusLine)

                val responseHeaders = mutableMapOf<String, String>()
                while (true) {
                    val line = readHeaderLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val headerName = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                        val headerValue = line.substring(colon + 1).trim()
                        responseHeaders[headerName] = headerValue
                    }
                }

                if (statusCode != 101) {
                    throw WebSocketHttpException(statusCode, statusLine)
                }

                val expectedAccept = computeAcceptKey(secKey)
                val actualAccept = responseHeaders["sec-websocket-accept"]
                if (actualAccept != expectedAccept) {
                    throw IOException("Invalid Sec-WebSocket-Accept header")
                }

                // Switch to blocking read for live streaming; close() interrupts reads immediately.
                socket.soTimeout = 0
                return LiveWebSocketClient(socket, input, output)
            } catch (ex: Exception) {
                runCatching { socket.close() }
                throw ex
            }
        }

        private fun openSocket(
            host: String,
            port: Int,
            isSecure: Boolean,
            connectTimeoutMs: Int,
            handshakeTimeoutMs: Int,
        ): Socket {
            val socket = if (isSecure) {
                val sslSocket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
                val params = sslSocket.sslParameters
                params.endpointIdentificationAlgorithm = "HTTPS"
                sslSocket.sslParameters = params
                sslSocket
            } else {
                Socket()
            }

            try {
                socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
                socket.soTimeout = handshakeTimeoutMs
                if (socket is SSLSocket) {
                    socket.startHandshake()
                    if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, socket.session)) {
                        throw SSLPeerUnverifiedException("Hostname verification failed for $host")
                    }
                }
                return socket
            } catch (ex: Exception) {
                runCatching { socket.close() }
                throw ex
            }
        }

        private fun readHeaderLine(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            var prev = -1
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (out.size() == 0) null else out.toString(StandardCharsets.US_ASCII.name())
                }
                if (prev == '\r'.code && b == '\n'.code) {
                    val bytes = out.toByteArray()
                    val len = (bytes.size - 1).coerceAtLeast(0)
                    return String(bytes, 0, len, StandardCharsets.US_ASCII)
                }
                if (out.size() >= MAX_HEADER_LINE_BYTES) {
                    throw IOException("HTTP response header line too long")
                }
                out.write(b)
                prev = b
            }
        }

        private fun parseStatusCode(statusLine: String): Int {
            val parts = statusLine.trim().split(' ')
            if (parts.size < 2) throw IOException("Malformed HTTP status line: $statusLine")
            return parts[1].toIntOrNull()
                ?: throw IOException("Malformed HTTP status code: $statusLine")
        }

        internal fun computeAcceptKey(secKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((secKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }
    }
}
