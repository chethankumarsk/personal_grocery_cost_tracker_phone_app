package dev.groceryledger.data.scan

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files

class BillMediaPreprocessorTest {
    private lateinit var rootDir: File
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        rootDir = Files.createTempDirectory("bill-media-preprocessor").toFile()
        tempDir = File(rootDir, BillMediaPreprocessor.TEMP_DIR_NAME)
    }

    @After
    fun tearDown() {
        rootDir.deleteRecursively()
    }

    @Test
    fun isPdfHeaderValidatesMagicPrefix() {
        assertTrue(BillMediaPreprocessor.isPdfHeader("%PDF-1.7\n".toByteArray(Charsets.US_ASCII)))
        assertTrue(BillMediaPreprocessor.isPdfHeader("%PDF-".toByteArray(Charsets.US_ASCII)))
        assertFalse(BillMediaPreprocessor.isPdfHeader("%PDF".toByteArray(Charsets.US_ASCII)))
        assertFalse(BillMediaPreprocessor.isPdfHeader(byteArrayOf()))
        assertFalse(BillMediaPreprocessor.isPdfHeader("hello world".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun computeInSampleSizeBoundsLargeImagesWithoutCrushingMediumOnes() {
        assertEquals(1, BillMediaPreprocessor.computeInSampleSize(0, 0, 2048))
        assertEquals(1, BillMediaPreprocessor.computeInSampleSize(1200, 900, 2048))
        assertEquals(1, BillMediaPreprocessor.computeInSampleSize(2048, 1536, 2048))
        assertEquals(1, BillMediaPreprocessor.computeInSampleSize(2500, 1800, 2048))
        assertEquals(1, BillMediaPreprocessor.computeInSampleSize(4095, 3000, 2048))
        assertEquals(2, BillMediaPreprocessor.computeInSampleSize(4096, 3072, 2048))
        assertEquals(2, BillMediaPreprocessor.computeInSampleSize(3072, 4096, 2048))
        assertEquals(4, BillMediaPreprocessor.computeInSampleSize(8192, 6144, 2048))
        assertEquals(4, BillMediaPreprocessor.computeInSampleSize(12000, 9000, 2048))
    }

    @Test
    fun createCaptureFileInCreatesDirAndUniqueJpgNames() {
        val first = BillMediaPreprocessor.createCaptureFileIn(tempDir)
        val second = BillMediaPreprocessor.createCaptureFileIn(tempDir)

        assertTrue(tempDir.isDirectory)
        assertEquals(tempDir.canonicalPath, first.parentFile?.canonicalPath)
        assertTrue(first.name.startsWith("bill_"))
        assertTrue(first.name.endsWith(".jpg"))
        assertFalse(first.name == second.name)
    }

    @Test
    fun deleteTempFileInDeletesOnlyFilesStrictlyInsideTempDir() {
        tempDir.mkdirs()
        val inside = File(tempDir, "bill_inside.jpg").apply { writeText("photo") }
        val outside = File(rootDir, "outside.jpg").apply { writeText("keep") }
        val traversal = File(tempDir, "../outside.jpg")
        val siblingDir = File(rootDir, "${BillMediaPreprocessor.TEMP_DIR_NAME}_evil").apply { mkdirs() }
        val siblingFile = File(siblingDir, "bill_sibling.jpg").apply { writeText("keep") }

        BillMediaPreprocessor.deleteTempFileIn(tempDir, null)
        BillMediaPreprocessor.deleteTempFileIn(tempDir, File(tempDir, "missing.jpg"))
        BillMediaPreprocessor.deleteTempFileIn(tempDir, inside)
        BillMediaPreprocessor.deleteTempFileIn(tempDir, outside)
        BillMediaPreprocessor.deleteTempFileIn(tempDir, traversal)
        BillMediaPreprocessor.deleteTempFileIn(tempDir, siblingFile)
        BillMediaPreprocessor.deleteTempFileIn(tempDir, tempDir)

        assertFalse(inside.exists())
        assertTrue(outside.exists())
        assertTrue(siblingFile.exists())
        assertTrue(tempDir.exists())
    }

    @Test
    fun cleanupTempFilesRemovesFilesAndNestedDirsLeavingRootDir() {
        tempDir.mkdirs()
        val file1 = File(tempDir, "bill_1.jpg").apply { writeText("one") }
        val nested = File(tempDir, "nested").apply { mkdirs() }
        val file2 = File(nested, "bill_2.jpg").apply { writeText("two") }
        val outside = File(rootDir, "keep.txt").apply { writeText("keep") }

        BillMediaPreprocessor.cleanupTempFiles(tempDir)

        assertFalse(file1.exists())
        assertFalse(nested.exists())
        assertFalse(file2.exists())
        assertTrue(tempDir.isDirectory)
        assertTrue(outside.exists())
    }

    @Test
    fun readPdfWithLimitAcceptsValidPdfUpToExactCap() {
        assertEquals(10 * 1024 * 1024, BillMediaPreprocessor.MAX_PDF_BYTES)
        val payload = "%PDF-1.4\n0123456789".toByteArray(Charsets.US_ASCII)

        val result = BillMediaPreprocessor.readPdfWithLimit(
            input = ByteArrayInputStream(payload),
            maxBytes = payload.size,
        )

        assertArrayEquals(payload, result)
    }

    @Test
    fun readPdfWithLimitRejectsOversizedPdf() {
        val payload = "%PDF-1.4\n0123456789".toByteArray(Charsets.US_ASCII)
        var thrown: IllegalArgumentException? = null
        try {
            BillMediaPreprocessor.readPdfWithLimit(
                input = ByteArrayInputStream(payload),
                maxBytes = payload.size - 1,
            )
        } catch (ex: IllegalArgumentException) {
            thrown = ex
        }
        assertTrue(thrown != null)
        assertTrue(thrown!!.message.orEmpty().contains("exceeds"))
    }

    @Test
    fun readPdfWithLimitRejectsInvalidHeaderAndShortStream() {
        for (bad in listOf("%PDF", "", "not a pdf")) {
            var thrown: IllegalArgumentException? = null
            try {
                BillMediaPreprocessor.readPdfWithLimit(
                    input = ByteArrayInputStream(bad.toByteArray(Charsets.US_ASCII)),
                    maxBytes = 1024,
                )
            } catch (ex: IllegalArgumentException) {
                thrown = ex
            }
            assertTrue("Expected failure for '$bad'", thrown != null)
        }
    }

    @Test
    fun readPdfWithLimitHandlesSingleByteChunks() {
        val payload = "%PDF-1.7\nchunked".toByteArray(Charsets.US_ASCII)
        val singleByteStream = object : InputStream() {
            private var index = 0
            override fun read(): Int = if (index < payload.size) payload[index++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (index >= payload.size) return -1
                if (len == 0) return 0
                b[off] = payload[index++]
                return 1
            }
        }

        val result = BillMediaPreprocessor.readPdfWithLimit(singleByteStream, maxBytes = 1024)

        assertArrayEquals(payload, result)
    }
}
