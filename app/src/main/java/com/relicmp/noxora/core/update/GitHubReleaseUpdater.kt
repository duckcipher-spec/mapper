package com.relicmp.noxora.core.update

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseUpdateInfo(
    val latestTag: String,
    val releaseUrl: String,
    val apkDownloadUrl: String,
    val hasUpdate: Boolean
)

object GitHubReleaseUpdater {
    private const val LATEST_API = "https://api.github.com/repos/duckcipher-spec/mapper/releases/latest"

    suspend fun checkLatestRelease(currentVersionName: String): Result<ReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (code !in 200..299) {
                error("HTTP $code")
            }
            val root = JSONObject(body)
            val tag = root.optString("tag_name", "v$currentVersionName")
            val htmlUrl = root.optString("html_url", "https://github.com/duckcipher-spec/mapper/releases")
            val assets = root.optJSONArray("assets")
            val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
            var matchedApk = htmlUrl
            var universalApk = htmlUrl
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name", "")
                    val dl = asset.optString("browser_download_url", "")
                    if (name.contains("universal", ignoreCase = true) && dl.isNotBlank()) {
                        universalApk = dl
                    }
                    if (primaryAbi.isNotBlank() && name.contains(primaryAbi, ignoreCase = true) && dl.isNotBlank()) {
                        matchedApk = dl
                    }
                }
            }
            val finalUrl = if (matchedApk != htmlUrl) matchedApk else universalApk
            val normalizedLatest = tag.removePrefix("v").trim()
            val normalizedCurrent = currentVersionName.removePrefix("v").trim()
            ReleaseUpdateInfo(
                latestTag = tag,
                releaseUrl = htmlUrl,
                apkDownloadUrl = finalUrl,
                hasUpdate = normalizedLatest.isNotBlank() && normalizedLatest != normalizedCurrent
            )
        }
    }
}

