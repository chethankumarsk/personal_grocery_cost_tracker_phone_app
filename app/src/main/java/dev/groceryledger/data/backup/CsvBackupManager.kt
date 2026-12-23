package dev.groceryledger.data.backup

import android.content.Context
import android.net.Uri
import dev.groceryledger.data.csv.CsvBackup
import dev.groceryledger.data.csv.ImportAnalysis
import dev.groceryledger.domain.repository.ExpenseRepository
import dev.groceryledger.domain.time.DateProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class CsvBackupManager(
    private val context: Context,
    private val repository: ExpenseRepository,
    private val dateProvider: DateProvider,
) {
    suspend fun export(uri: Uri): Int = withContext(Dispatchers.IO) {
        val entries = repository.all()
        val csv = CsvBackup.write(entries)
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: context.contentResolver.openOutputStream(uri)
            ?: throw IOException("Could not open the selected file")
        stream.use { output ->
            output.write(csv.toByteArray(Charsets.UTF_8))
        }
        entries.size
    }

    suspend fun analyze(uri: Uri): ImportAnalysis = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            readWithLimit(input, MAX_BACKUP_BYTES)
        } ?: throw IOException("Could not open the selected file")
        val text = bytes.toString(Charsets.UTF_8)

        CsvBackup.analyze(
            text = text,
            existingUids = repository.existingUids(),
            today = dateProvider.today(),
            nowMillis = System.currentTimeMillis(),
        )
    }

    suspend fun import(analysis: ImportAnalysis): Int = withContext(Dispatchers.IO) {
        repository.importAll(analysis.entries)
    }

    private fun readWithLimit(input: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("Backup file is too large")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    companion object {
        private const val MAX_BACKUP_BYTES = 25_000_000
    }
}
