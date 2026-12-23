package dev.groceryledger.data.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.util.Locale

interface UpdateChecker {
    suspend fun checkForUpdates(): UpdateCheckResult
}

class GitHubUpdateChecker(
    private val currentVersion: String,
    private val repository: String = UpdateConfig.GITHUB_REPOSITORY,
) : UpdateChecker {

    override suspend fun checkForUpdates(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val url = URL("https://api.github.com/repos/$repository/releases/latest")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "GroceryLedger/$currentVersion")
        }

        try {
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    GitHubReleaseParser.parse(body, currentVersion, repository)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> UpdateCheckResult.NoReleases
                HttpURLConnection.HTTP_FORBIDDEN,
                HTTP_TOO_MANY_REQUESTS -> UpdateCheckResult.Failure(UpdateFailureReason.RATE_LIMITED)
                else -> UpdateCheckResult.Failure(UpdateFailureReason.SERVER)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: IOException) {
            UpdateCheckResult.Failure(UpdateFailureReason.NETWORK)
        } catch (_: JSONException) {
            UpdateCheckResult.Failure(UpdateFailureReason.PARSE)
        } catch (_: Exception) {
            UpdateCheckResult.Failure(UpdateFailureReason.NETWORK)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val HTTP_TOO_MANY_REQUESTS = 429
    }
}

object GitHubReleaseParser {
    fun parse(
        jsonText: String,
        currentVersion: String,
        repository: String,
    ): UpdateCheckResult {
        val json = JSONObject(jsonText)
        val tag = json.optString("tag_name").trim()
        if (tag.isEmpty()) return UpdateCheckResult.Failure(UpdateFailureReason.PARSE)

        val version = VersionComparator.normalize(tag)
        val pageUrl = trustedGitHubUrl(json.optString("html_url"))
            ?: "https://github.com/$repository/releases/tag/$tag"
        val title = json.optString("name").ifBlank { version }

        var apkUrl: String? = null
        var apkSha256: String? = null
        var apkSizeBytes: Long? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                    apkUrl = trustedGitHubUrl(asset.optString("browser_download_url"))
                    apkSha256 = parseSha256(asset.optString("digest"))
                    apkSizeBytes = asset.optLong("size", -1L).takeIf { it > 0 }
                    break
                }
            }
        }

        val release = ReleaseInfo(
            versionName = version,
            tag = tag,
            title = title,
            notes = json.optString("body"),
            pageUrl = pageUrl,
            apkUrl = apkUrl,
            apkSha256 = apkSha256,
            apkSizeBytes = apkSizeBytes,
        )

        return if (VersionComparator.isNewer(currentVersion, tag)) {
            UpdateCheckResult.UpdateAvailable(release)
        } else {
            UpdateCheckResult.UpToDate
        }
    }

    private fun trustedGitHubUrl(raw: String): String? {
        val candidate = raw.trim()
        if (candidate.isEmpty()) return null
        val uri = try {
            URI(candidate)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.userInfo != null) return null
        if (uri.port != -1 && uri.port != 443) return null
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        val trusted = host == "github.com" ||
            host.endsWith(".github.com") ||
            host.endsWith(".githubusercontent.com")
        return candidate.takeIf { trusted }
    }

    /**
     * GitHub returns the asset digest as `sha256:<hex>`. Anything else is ignored: the APK is
     * still checked against the installed app's signing certificate before installation.
     */
    private fun parseSha256(digest: String): String? {
        val value = digest.trim().lowercase()
        if (!value.startsWith("sha256:")) return null
        val hash = value.removePrefix("sha256:")
        return hash.takeIf { candidate ->
            candidate.length == 64 && candidate.all { it in '0'..'9' || it in 'a'..'f' }
        }
    }
}
