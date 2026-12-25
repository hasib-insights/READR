package com.readr.app.domain.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * GitHub Releases API DTOs, parsed with the kotlinx.serialization that READR
 * already depends on. Unknown fields are ignored so new API properties never
 * break the updater.
 */
@Serializable
data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
data class GitHubAssetDto(
    val name: String,
    val size: Long = 0,
    @SerialName("browser_download_url") val url: String,
)

/**
 * What the dialog and downloader need from a release, independent of the
 * wire format. The APK URL comes from the API response — never hardcoded.
 */
data class UpdateRelease(
    val versionName: String,
    val releaseTitle: String?,
    val notes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
)

object GitHubReleases {

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): GitHubReleaseDto = json.decodeFromString(text)

    /**
     * Picks the installable APK asset: "READR.apk" (the published release
     * artifact) first, then any non-debug .apk, then anything else. Returns
     * null when the release has no usable APK.
     */
    fun apkAsset(release: GitHubReleaseDto): GitHubAssetDto? {
        val apks = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        return apks.firstOrNull { it.name.equals("READR.apk", ignoreCase = true) }
            ?: apks.firstOrNull { !it.name.contains("debug", ignoreCase = true) }
            ?: apks.firstOrNull()
    }
}
