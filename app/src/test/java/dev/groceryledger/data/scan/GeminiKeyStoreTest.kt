package dev.groceryledger.data.scan

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class GeminiKeyStoreTest {
    private lateinit var tempDir: File
    private lateinit var keyFile: File
    private lateinit var cipher: InMemoryAesGcmCipher

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("gemini-key-store").toFile()
        keyFile = File(tempDir, GeminiKeyStore.KEY_FILE_NAME)
        cipher = InMemoryAesGcmCipher()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun initiallyUnsetHasNoKeyOrMaskedValue() {
        val store = GeminiKeyStore(keyFile, cipher)

        assertFalse(store.hasKey())
        assertNull(store.readKey())
        assertNull(store.maskedKey.value)
    }

    @Test
    fun saveAndReadRoundTripsTrimmedKeyAndMasksLastFour() {
        val store = GeminiKeyStore(keyFile, cipher)

        val saved = store.saveKey("  AIzaSyDemoKeyABCD  ")

        assertTrue(saved)
        assertTrue(keyFile.exists())
        assertTrue(store.hasKey())
        assertEquals("AIzaSyDemoKeyABCD", store.readKey())
        assertEquals("••••ABCD", store.maskedKey.value)
        assertFalse(File(tempDir, "${GeminiKeyStore.KEY_FILE_NAME}.tmp").exists())
        // Ciphertext on disk must not contain the plaintext key.
        assertFalse(keyFile.readBytes().toString(Charsets.ISO_8859_1).contains("AIzaSyDemoKeyABCD"))
    }

    @Test
    fun maskHandlesShortAndLongKeys() {
        assertEquals("••••", GeminiKeyStore.mask(""))
        assertEquals("••••", GeminiKeyStore.mask("abc"))
        assertEquals("••••", GeminiKeyStore.mask("1234567"))
        assertEquals("••••5678", GeminiKeyStore.mask("12345678"))
        assertEquals("••••ABCD", GeminiKeyStore.mask("  long-key-ABCD  "))
    }

    @Test
    fun saveRejectsBlankAndOversizedKeysWithoutOverwritingExisting() {
        val store = GeminiKeyStore(keyFile, cipher)
        assertTrue(store.saveKey("valid-key-1234"))

        assertFalse(store.saveKey(""))
        assertFalse(store.saveKey("   \n\t  "))
        assertFalse(store.saveKey("a".repeat(GeminiKeyStore.MAX_KEY_LENGTH + 1)))

        assertEquals("valid-key-1234", store.readKey())
        assertEquals("••••1234", store.maskedKey.value)
    }

    @Test
    fun saveAcceptsKeyAtMaxLength() {
        val store = GeminiKeyStore(keyFile, cipher)
        val maxKey = "k".repeat(GeminiKeyStore.MAX_KEY_LENGTH - 4) + "WXYZ"

        assertTrue(store.saveKey(maxKey))
        assertEquals(maxKey, store.readKey())
        assertEquals("••••WXYZ", store.maskedKey.value)
    }

    @Test
    fun clearKeyDeletesFileAndResetsMaskedKey() {
        val store = GeminiKeyStore(keyFile, cipher)
        assertTrue(store.saveKey("AIzaSyClearMe9999"))
        val leftoverTmp = File(tempDir, "${GeminiKeyStore.KEY_FILE_NAME}.tmp").apply {
            writeText("stale")
        }

        store.clearKey()

        assertFalse(keyFile.exists())
        assertFalse(leftoverTmp.exists())
        assertFalse(store.hasKey())
        assertNull(store.readKey())
        assertNull(store.maskedKey.value)
    }

    @Test
    fun corruptFileIsDeletedAndReturnsNull() {
        val store = GeminiKeyStore(keyFile, cipher)
        assertTrue(store.saveKey("AIzaSyGoodKey1234"))

        keyFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5))

        assertNull(store.readKey())
        assertFalse(keyFile.exists())
        assertFalse(store.hasKey())
        assertNull(store.maskedKey.value)
    }

    @Test
    fun invalidatedCipherKeyDeletesFileAndRecoversOnNextSave() {
        val originalStore = GeminiKeyStore(keyFile, cipher)
        assertTrue(originalStore.saveKey("AIzaSyOldKey5678"))

        // Simulate a new hardware Keystore key after invalidation.
        val replacementCipher = InMemoryAesGcmCipher()
        val reopenedStore = GeminiKeyStore(keyFile, replacementCipher)

        assertNull(reopenedStore.readKey())
        assertFalse(keyFile.exists())
        assertNull(reopenedStore.maskedKey.value)

        assertTrue(reopenedStore.saveKey("AIzaSyNewKey9012"))
        assertEquals("AIzaSyNewKey9012", reopenedStore.readKey())
        assertEquals("••••9012", reopenedStore.maskedKey.value)
    }

    @Test
    fun saveCreatesMissingParentDirectoriesAndUpdatesMaskedKeyOnReopen() {
        val nestedFile = File(tempDir, "nested/dir/${GeminiKeyStore.KEY_FILE_NAME}")
        val store = GeminiKeyStore(nestedFile, cipher)

        assertTrue(store.saveKey("AIzaSyNested4321"))
        val reopened = GeminiKeyStore(nestedFile, cipher)

        assertTrue(reopened.hasKey())
        assertEquals("••••4321", reopened.maskedKey.value)
        assertEquals("AIzaSyNested4321", reopened.readKey())
    }

    private class InMemoryAesGcmCipher : KeyCipher {
        private val key: SecretKey = KeyGenerator.getInstance("AES").run {
            init(256)
            generateKey()
        }
        private val random = SecureRandom()

        override fun encrypt(plaintext: ByteArray): ByteArray {
            val iv = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val body = cipher.doFinal(plaintext)
            return iv + body
        }

        override fun decrypt(ciphertext: ByteArray): ByteArray {
            if (ciphertext.size <= 12 + 16) {
                throw GeneralSecurityException("Truncated payload")
            }
            val iv = ciphertext.copyOfRange(0, 12)
            val body = ciphertext.copyOfRange(12, ciphertext.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(body)
        }
    }
}
