package dev.groceryledger.data.scan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface KeyCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}

class GeminiKeyStore(
    private val keyFile: File,
    private val cipher: KeyCipher = AndroidKeystoreCipher(),
) {
    constructor(
        context: Context,
        cipher: KeyCipher = AndroidKeystoreCipher(),
    ) : this(
        keyFile = File(context.applicationContext.filesDir, KEY_FILE_NAME),
        cipher = cipher,
    )

    private val lock = Any()
    private val _maskedKey = MutableStateFlow<String?>(null)
    val maskedKey: StateFlow<String?> = _maskedKey.asStateFlow()

    init {
        if (keyFile.exists()) {
            readKey()
        }
    }

    fun hasKey(): Boolean = synchronized(lock) {
        keyFile.exists() && _maskedKey.value != null
    }

    fun readKey(): String? = synchronized(lock) {
        if (!keyFile.exists()) {
            _maskedKey.value = null
            return null
        }

        var decrypted: ByteArray? = null
        try {
            val length = keyFile.length()
            if (length <= 0L || length > MAX_ENCRYPTED_FILE_BYTES) {
                deleteCorruptFile()
                return null
            }
            val encrypted = keyFile.readBytes()
            val plainBytes = cipher.decrypt(encrypted)
            decrypted = plainBytes
            val decoded = decodeStrictUtf8(plainBytes).trim()
            if (decoded.isEmpty() || decoded.length > MAX_KEY_LENGTH) {
                deleteCorruptFile()
                return null
            }
            _maskedKey.value = mask(decoded)
            return decoded
        } catch (_: Exception) {
            deleteCorruptFile()
            return null
        } finally {
            decrypted?.fill(0)
        }
    }

    fun saveKey(rawKey: String): Boolean = synchronized(lock) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_KEY_LENGTH) {
            return false
        }

        val plainBytes = trimmed.toByteArray(Charsets.UTF_8)
        val tmpFile = tmpFileFor(keyFile)
        return try {
            val encrypted = cipher.encrypt(plainBytes)
            val parent = keyFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                return false
            }
            FileOutputStream(tmpFile).use { output ->
                output.write(encrypted)
                output.flush()
                output.fd.sync()
            }
            moveAtomically(tmpFile, keyFile)
            _maskedKey.value = mask(trimmed)
            true
        } catch (_: Exception) {
            runCatching { tmpFile.delete() }
            false
        } finally {
            plainBytes.fill(0)
        }
    }

    fun clearKey() = synchronized(lock) {
        runCatching { keyFile.delete() }
        runCatching { tmpFileFor(keyFile).delete() }
        _maskedKey.value = null
    }

    private fun deleteCorruptFile() {
        runCatching { keyFile.delete() }
        runCatching { tmpFileFor(keyFile).delete() }
        _maskedKey.value = null
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }

    private fun tmpFileFor(target: File): File = File(target.parentFile, "${target.name}.tmp")

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (ex: IOException) {
            if (!source.renameTo(target)) {
                throw ex
            }
        }
    }

    class AndroidKeystoreCipher : KeyCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray {
            val cipher = try {
                val key = getOrCreateKey()
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, key)
                }
            } catch (_: KeyPermanentlyInvalidatedException) {
                deleteAlias()
                val key = generateKey()
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, key)
                }
            } catch (_: UnrecoverableKeyException) {
                deleteAlias()
                val key = generateKey()
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, key)
                }
            }

            val iv = cipher.iv ?: throw GeneralSecurityException("Missing GCM IV")
            if (iv.size != IV_SIZE_BYTES) {
                throw GeneralSecurityException("Unexpected GCM IV length: ${iv.size}")
            }
            val ciphertext = cipher.doFinal(plaintext)
            return ByteArray(iv.size + ciphertext.size).apply {
                System.arraycopy(iv, 0, this, 0, iv.size)
                System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
            }
        }

        override fun decrypt(ciphertext: ByteArray): ByteArray {
            if (ciphertext.size <= IV_SIZE_BYTES + GCM_TAG_BYTES) {
                throw GeneralSecurityException("Encrypted key payload is truncated")
            }
            val key = try {
                existingKey()
            } catch (ex: KeyPermanentlyInvalidatedException) {
                deleteAlias()
                throw ex
            } catch (ex: UnrecoverableKeyException) {
                deleteAlias()
                throw ex
            }

            val iv = ciphertext.copyOfRange(0, IV_SIZE_BYTES)
            val body = ciphertext.copyOfRange(IV_SIZE_BYTES, ciphertext.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            return try {
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.doFinal(body)
            } catch (ex: KeyPermanentlyInvalidatedException) {
                deleteAlias()
                throw ex
            }
        }

        private fun loadKeyStore(): KeyStore =
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        private fun existingKey(): SecretKey {
            val keyStore = loadKeyStore()
            val key = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            return key ?: throw GeneralSecurityException("Keystore key missing")
        }

        private fun getOrCreateKey(): SecretKey {
            val keyStore = loadKeyStore()
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            return existing ?: generateKey()
        }

        private fun generateKey(): SecretKey {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .setRandomizedEncryptionRequired(true)
                .build()
            generator.init(spec)
            return generator.generateKey()
        }

        private fun deleteAlias() {
            runCatching {
                val keyStore = loadKeyStore()
                if (keyStore.containsAlias(KEY_ALIAS)) {
                    keyStore.deleteEntry(KEY_ALIAS)
                }
            }
        }
    }

    companion object {
        const val KEY_FILE_NAME = "gemini_key.enc"
        const val MAX_KEY_LENGTH = 256
        private const val MAX_ENCRYPTED_FILE_BYTES = 4096L
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "grocery_ledger_gemini_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val IV_SIZE_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        private const val MASK_PREFIX = "••••"
        private const val MASK_MIN_LENGTH = 8
        private const val MASK_VISIBLE_SUFFIX = 4

        fun mask(rawKey: String): String {
            val trimmed = rawKey.trim()
            return if (trimmed.length >= MASK_MIN_LENGTH) {
                "$MASK_PREFIX${trimmed.takeLast(MASK_VISIBLE_SUFFIX)}"
            } else {
                MASK_PREFIX
            }
        }
    }
}
