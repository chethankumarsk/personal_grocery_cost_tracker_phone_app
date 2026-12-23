package dev.groceryledger.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

sealed interface ApkVerification {
    data object Valid : ApkVerification
    data class Invalid(val reason: ApkVerificationFailure) : ApkVerification
}

enum class ApkVerificationFailure {
    UNREADABLE,
    WRONG_PACKAGE,
    NOT_NEWER,
    SIGNATURE_MISMATCH,
}

/**
 * Refuses an APK that is not a newer Grocery Ledger built with the same signing key.
 *
 * GitHub's SHA-256 digest catches a corrupted download. This check is the stronger one: even
 * if the repository or release asset were replaced, an APK signed with a different key can
 * never be installed over the existing app.
 */
class ApkVerifier(
    private val context: Context,
    private val expectedPackageName: String,
    private val currentVersionCode: Long,
) {
    fun verify(apk: File): ApkVerification {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val packageManager = context.packageManager
        val archive = getPackageArchiveInfo(packageManager, apk.absolutePath, flags)
            ?: return ApkVerification.Invalid(ApkVerificationFailure.UNREADABLE)

        if (archive.packageName != expectedPackageName) {
            return ApkVerification.Invalid(ApkVerificationFailure.WRONG_PACKAGE)
        }
        if (PackageInfoCompat.getLongVersionCode(archive) <= currentVersionCode) {
            return ApkVerification.Invalid(ApkVerificationFailure.NOT_NEWER)
        }

        val archiveSigners = extractSigners(archive)
        val installed = runCatching {
            getPackageInfo(packageManager, expectedPackageName, flags)
        }.getOrNull() ?: return ApkVerification.Invalid(ApkVerificationFailure.UNREADABLE)
        val installedSigners = extractSigners(installed)

        if (archiveSigners.current.isEmpty() || installedSigners.current.isEmpty()) {
            return ApkVerification.Invalid(ApkVerificationFailure.SIGNATURE_MISMATCH)
        }
        val matches = if (installedSigners.hasMultipleSigners) {
            archiveSigners.current == installedSigners.current
        } else {
            !archiveSigners.hasMultipleSigners &&
                installedSigners.current.all { it in archiveSigners.lineage }
        }
        return if (matches) {
            ApkVerification.Valid
        } else {
            ApkVerification.Invalid(ApkVerificationFailure.SIGNATURE_MISMATCH)
        }
    }

    private fun getPackageArchiveInfo(
        packageManager: PackageManager,
        archivePath: String,
        flags: Int,
    ): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getPackageArchiveInfo(
            archivePath,
            PackageManager.PackageInfoFlags.of(flags.toLong()),
        )
    } else {
        @Suppress("DEPRECATION")
        packageManager.getPackageArchiveInfo(archivePath, flags)
    }

    private fun getPackageInfo(
        packageManager: PackageManager,
        packageName: String,
        flags: Int,
    ): PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getPackageInfo(
            packageName,
            PackageManager.PackageInfoFlags.of(flags.toLong()),
        )
    } else {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, flags)
    }

    /**
     * On API 28+, an updated APK carries its current signers in `apkContentsSigners` and,
     * after key rotation, its past signing certificates in `signingCertificateHistory`.
     * Comparing the installed app's current signers against the archive's current signers
     * (exact match for multiple signers) or lineage (for single-signer / rotated keys)
     * accepts legitimate forward key rotation while rejecting reverted or unrelated keys.
     */
    private fun extractSigners(info: PackageInfo): SignerSet {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
                ?: return SignerSet(emptySet(), emptySet(), hasMultipleSigners = false)
            val current = (signingInfo.apkContentsSigners ?: emptyArray())
                .map { it.toByteArray().sha256() }
                .toSet()
            val past = if (signingInfo.hasPastSigningCertificates()) {
                (signingInfo.signingCertificateHistory ?: emptyArray())
                    .map { it.toByteArray().sha256() }
                    .toSet()
            } else {
                emptySet()
            }
            return SignerSet(
                current = current,
                lineage = current + past,
                hasMultipleSigners = signingInfo.hasMultipleSigners(),
            )
        } else {
            @Suppress("DEPRECATION")
            val current = (info.signatures ?: emptyArray())
                .map { it.toByteArray().sha256() }
                .toSet()
            return SignerSet(
                current = current,
                lineage = current,
                hasMultipleSigners = current.size > 1,
            )
        }
    }

    private data class SignerSet(
        val current: Set<String>,
        val lineage: Set<String>,
        val hasMultipleSigners: Boolean,
    )

    private fun ByteArray.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(this)
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX_DIGITS[value ushr 4])
                append(HEX_DIGITS[value and 0x0F])
            }
        }
    }

    private companion object {
        val HEX_DIGITS = "0123456789abcdef".toCharArray()
    }
}
