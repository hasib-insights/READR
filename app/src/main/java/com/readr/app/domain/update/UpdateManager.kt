package com.readr.app.domain.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.readr.app.util.FileUtils.humanSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** UI state of the in-app updater; collected by the update dialog. */
sealed class UpdateUiState {
    data object Idle : UpdateUiState()
    data object Checking : UpdateUiState()
    data class Available(val release: UpdateRelease) : UpdateUiState()
    data class Downloading(val bytesRead: Long, val totalBytes: Long) : UpdateUiState()
    data class ReadyToInstall(val apk: File, val release: UpdateRelease) : UpdateUiState()
    data class Failed(
        val stage: Stage,
        val message: String,
        val release: UpdateRelease?,
    ) : UpdateUiState() {
        enum class Stage { CHECK, DOWNLOAD, INSTALL }
    }
}

/**
 * Checks GitHub Releases at launch, prompts with a Material 3 dialog when a
 * newer version exists, downloads the attached APK with progress and hands it
 * to the system package installer.
 *
 * Deliberately small network footprint: exactly one GET to
 * `releases/latest` per process start (silent on failure), and the APK is
 * only downloaded when the user taps "Update now". A finished APK stays in
 * cache and is reused if the user backs out of the installer and tries again.
 *
 * "Later" suppresses every prompt for the rest of the process AND records
 * the offered release tag in a tiny private preference file: without the
 * persisted part, every app restart re-showed the same dialog for a release
 * the user had already declined (the 1.4.1 → v1.4.1.1 update loop). A
 * strictly newer release re-prompts as normal.
 *
 * Application data (bookshelf, reading positions, preferences) is untouched:
 * the install is a normal same-signature, same-applicationId update.
 */
class UpdateManager(appContext: Context) {

    private val appContext = appContext.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updateDir = File(this.appContext.cacheDir, "updates").apply { mkdirs() }

    /** "1.2.0" read from the installed package; used for the comparison. */
    val currentVersionName: String = readInstalledVersion()

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    /** One network check per process start; re-checks only on explicit retry. */
    @Volatile private var checkedThisProcess = false

    /** Set by "Later"; every prompt is suppressed until the process restarts. */
    @Volatile private var sessionDismissed = false

    /**
     * Tag of the release currently offered in the dialog, so "Later" can
     * persist exactly what the user declined — and only that release stays
     * quiet across restarts.
     */
    @Volatile private var offeredTag: String? = null

    /**
     * Release the user already answered "Later" to, persisted across
     * restarts. Kept in its own private SharedPreferences (not the DataStore
     * preferences) because it is update bookkeeping, not a user setting.
     */
    private val updatePrefs =
        appContext.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)

    private var downloadJob: Job? = null

    /**
     * Launch-time entry point. Runs the release check once per process, in
     * the background, and never throws: network failure simply leaves the
     * state at Idle so READR keeps behaving exactly like before.
     */
    fun checkOnLaunch() {
        if (checkedThisProcess || sessionDismissed) return
        if (_state.value !is UpdateUiState.Idle) return
        checkedThisProcess = true
        scope.launch {
            _state.value = UpdateUiState.Checking
            try {
                val dto = fetchLatestRelease()
                val asset = dto?.let { GitHubReleases.apkAsset(it) }
                val newer = dto != null && asset != null && !dto.draft && !dto.prerelease &&
                    UpdateLogic.shouldPrompt(
                        dto.tagName, currentVersionName,
                        updatePrefs.getString(KEY_DISMISSED_TAG, null),
                    )
                _state.value = if (newer && dto != null && asset != null) {
                    offeredTag = dto.tagName
                    UpdateUiState.Available(toUpdateRelease(dto, asset))
                } else {
                    UpdateUiState.Idle // already current, dismissed, or nothing usable: stay quiet
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Update check failed silently", e)
                _state.value = UpdateUiState.Idle
            }
        }
    }

    /** "Later": suppresses the prompt for the rest of this app session AND
     *  for this exact release across restarts. A newer release re-prompts. */
    fun onLater() {
        sessionDismissed = true
        offeredTag?.let { tag ->
            updatePrefs.edit().putString(KEY_DISMISSED_TAG, tag).apply()
        }
        downloadJob?.cancel()
        downloadJob = null
        _state.value = UpdateUiState.Idle
    }

    /** "Update now": downloads the release APK (or reuses a cached copy). */
    fun onUpdateNow() {
        when (val s = _state.value) {
            is UpdateUiState.Available -> startDownload(s.release)
            is UpdateUiState.Failed -> if (s.release != null) startDownload(s.release)
            else -> Unit
        }
    }

    /** "Install now": hands the verified APK to the system installer. */
    fun installUpdate() {
        val s = _state.value
        if (s !is UpdateUiState.ReadyToInstall) return
        try {
            val uri: Uri = FileProvider.getUriForFile(
                appContext, "${appContext.packageName}.fileprovider", s.apk,
            )
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_ACTIVITY_NEW_TASK
                )
            }
            appContext.startActivity(intent)
            // The installer takes over; keep the cached APK so a cancelled
            // install can be retried without downloading again.
            _state.value = UpdateUiState.Available(s.release)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Could not launch the package installer", e)
            _state.value = UpdateUiState.Failed(
                UpdateUiState.Failed.Stage.INSTALL,
                "Couldn't open the installer. Try again, or download the APK " +
                    "from github.com/${REPO.replaceFirst("/", "/releases/tag/")}",
                s.release,
            )
        }
    }

    /** "Cancel" while downloading: keeps the release available for retry. */
    fun cancelDownload() {
        val job = downloadJob
        downloadJob = null
        job?.cancel() // the cancelled coroutine deletes its own partial file
        _state.value = UpdateUiState.Idle
        partialFile().delete()
    }

    private fun startDownload(release: UpdateRelease) {
        downloadJob?.cancel()
        _state.value = UpdateUiState.Downloading(0, release.apkSizeBytes)
        downloadJob = scope.launch {
            val target = partialFile()
            try {
                // A previously completed download (installer backed out) is
                // reused when its size matches the release asset exactly.
                if (target.exists() && release.apkSizeBytes > 0 &&
                    target.length() == release.apkSizeBytes
                ) {
                    _state.value = UpdateUiState.ReadyToInstall(target, release)
                    return@launch
                }
                _state.value = UpdateUiState.Downloading(0, release.apkSizeBytes)

                val conn = URL(release.apkUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", "application/octet-stream")
                val total = if (conn.contentLengthLong > 0) {
                    conn.contentLengthLong
                } else {
                    release.apkSizeBytes
                }
                var bytesRead = 0L
                var lastEmitted = -1L
                conn.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            bytesRead += n
                            // Throttle state emissions to ~1% steps.
                            if (total <= 0 || bytesRead - lastEmitted >= total / 100 ||
                                bytesRead == total
                            ) {
                                _state.value = UpdateUiState.Downloading(bytesRead, total)
                                lastEmitted = bytesRead
                            }
                        }
                        output.flush()
                    }
                }

                // Verify the download actually completed and looks like an APK.
                if (total > 0 && target.length() != total) {
                    throw IOException(
                        "Incomplete download: ${target.length()} of $total bytes",
                    )
                }
                if (!looksLikeApk(target)) {
                    throw IOException("Downloaded file is not a valid APK package")
                }
                _state.value = UpdateUiState.ReadyToInstall(target, release)
            } catch (e: CancellationException) {
                runCatching { target.delete() }
                // Post-cancel state is owned by the initiator (cancelDownload
                // or onLater) to avoid racing it — just clean up and stop.
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "APK download failed", e)
                runCatching { target.delete() }
                _state.value = UpdateUiState.Failed(
                    UpdateUiState.Failed.Stage.DOWNLOAD,
                    "Download failed: ${e.humanMessage()}. Check your connection " +
                        "and try again.",
                    release,
                )
            }
        }
    }

    private fun fetchLatestRelease(): GitHubReleaseDto? {
        val conn = URL(API_LATEST).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", USER_AGENT)
        val code = conn.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            throw IOException("GitHub API returned HTTP $code")
        }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        return GitHubReleases.parse(text)
    }

    private fun toUpdateRelease(dto: GitHubReleaseDto, asset: GitHubAssetDto): UpdateRelease =
        UpdateRelease(
            versionName = dto.tagName.removePrefix("v").removePrefix("V"),
            releaseTitle = dto.name,
            notes = UpdateLogic.formatReleaseNotes(dto.body),
            apkUrl = asset.url,
            apkSizeBytes = asset.size,
        )

    private fun partialFile(): File = File(updateDir, UPDATE_FILE)

    /** Cheap integrity check: an APK is a ZIP, so it must start "PK". */
    private fun looksLikeApk(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        val header = ByteArray(2)
        file.inputStream().use { it.read(header) }
        return header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
    }

    /** Human-sized download progress line, e.g. "0.9 MB of 2.0 MB". */
    fun progressLabel(bytesRead: Long, totalBytes: Long): String = when {
        totalBytes <= 0 -> humanSize(bytesRead)
        else -> "${humanSize(bytesRead)} of ${humanSize(totalBytes)}"
    }

    private fun readInstalledVersion(): String = try {
        val pm = appContext.packageManager
        @Suppress("DEPRECATION")
        pm.getPackageInfo(appContext.packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        Log.w(TAG, "Could not read the installed version", e)
        ""
    }

    private fun Exception.humanMessage(): String = when (this) {
        is java.net.UnknownHostException -> "GitHub couldn't be reached"
        is java.net.SocketTimeoutException -> "the connection timed out"
        is java.net.ConnectException -> "the connection was refused"
        is IOException -> message ?: "a network error occurred"
        else -> message ?: "an unexpected error occurred"
    }

    companion object {
        private const val TAG = "READR-Update"
        private const val REPO = "hasib-insights/READR"
        private const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
        private const val USER_AGENT = "READR-Android-update-checker"
        private const val UPDATE_FILE = "READR-update.apk"
        private const val APK_MIME = "application/vnd.android.package-archive"
        private const val UPDATE_PREFS = "readr_update"
        private const val KEY_DISMISSED_TAG = "dismissed_release_tag"
    }
}
