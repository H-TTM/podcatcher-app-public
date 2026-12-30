package app.podcatcher

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Updates the app from the public GitHub repo's releases, no app store or Obtainium needed.
 * Checks when you open or come back to the app; downloading and installing only happen when you tap Update,
 * and Android always asks you to confirm the install.
 */
class UpdateChecker(private val context: Context, private val http: OkHttpClient) {
    sealed interface State {
        data object None : State
        /** [later]: you tapped Later, so only the button on Home still shows it. */
        data class Available(val version: String, val apkUrl: String, val later: Boolean = false) : State
        data class Downloading(val version: String, val percent: Int) : State
        data class Failed(val version: String, val apkUrl: String, val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = _state.asStateFlow()

    private var checkedAt = 0L

    /** Checks again when you come back to the app, at most once an hour. */
    suspend fun checkIfDue(now: Long = System.currentTimeMillis()) {
        if (now - checkedAt < 60 * 60 * 1000L) return
        val before = checkedAt
        checkedAt = now
        if (check(asked = false) == null) checkedAt = before // couldn't reach GitHub: try again next time
    }

    /** [asked]: you tapped a button to check, so show the update even if you'd said Later. Returns true if a newer version was found, false if up to date, null if GitHub couldn't be reached. */
    suspend fun check(asked: Boolean = true): Boolean? {
        if (BuildConfig.UPDATE_REPO.isBlank() || BuildConfig.DEBUG) return false
        val latest = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", USER_AGENT)
                    .build()
                http.newCall(request).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    val o = Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
                    val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull?.removePrefix("v") ?: return@use null
                    val apk = o["assets"]?.jsonArray?.map { it.jsonObject }
                        ?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true }
                        ?.get("browser_download_url")?.jsonPrimitive?.contentOrNull ?: return@use null
                    tag to apk
                }
            }.getOrNull()
        } ?: return null
        val newer = isNewer(latest.first, BuildConfig.VERSION_NAME)
        if (newer) found(latest.first, latest.second, asked)
        return newer
    }

    internal fun found(version: String, apkUrl: String, asked: Boolean) {
        val now = _state.value
        if (now is State.Downloading) return
        val later = !asked && now is State.Available && now.version == version && now.later
        _state.value = State.Available(version, apkUrl, later)
    }

    /** Downloads the new version, then hands it to Android's installer (which asks you to confirm). */
    suspend fun install(version: String, apkUrl: String) {
        _state.value = State.Downloading(version, 0)
        val file = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val out = File(dir, "podcatcher-$version.apk")
                http.newCall(Request.Builder().url(apkUrl).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                    if (!r.isSuccessful) error("Download failed (${r.code})")
                    val body = r.body ?: error("Download failed")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        out.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var last = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                if (pct != last) { last = pct; _state.value = State.Downloading(version, pct) }
                            }
                        }
                    }
                }
                out
            }
        }
        file.onFailure { _state.value = State.Failed(version, apkUrl, it.message ?: "Download failed") }
        file.onSuccess { apk ->
            _state.value = State.Available(version, apkUrl) // stays offered if the install is cancelled
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Later: hides the strip, but the button on Home stays blue. */
    fun dismiss() {
        (_state.value as? State.Available)?.let { _state.value = it.copy(later = true) }
    }

    private fun isNewer(candidate: String, current: String): Boolean {
        val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
