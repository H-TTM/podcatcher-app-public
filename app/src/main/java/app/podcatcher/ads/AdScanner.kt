package app.podcatcher.ads

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.podcatcher.appContainer
import app.podcatcher.data.ApiCredentials
import app.podcatcher.data.AppSettings
import app.podcatcher.data.db.EpisodeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException

/** Schedules ad scans for downloaded episodes and keeps their status in [AdStore]. */
class AdScanner(
    private val context: Context,
    private val store: AdStore,
    private val settings: AppSettings,
    private val credentials: ApiCredentials,
) {
    /** Claude is required; Deepgram is only needed for episodes without a usable feed transcript. */
    val isConfigured: Boolean get() = credentials.anthropicKey.isNotBlank()

    /** Called when a download finishes. */
    fun onDownloaded(id: String) {
        if (settings.adSkipEnabled.value && isConfigured && store.get(id)?.status != AdScanStatus.DONE) enqueue(id)
    }

    fun onRemoved(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        store.remove(id)
    }

    /** Scans downloaded episodes that were never scanned, e.g. after the keys are first added. */
    fun scanMissing(downloadedIds: Collection<String>) {
        if (!settings.adSkipEnabled.value || !isConfigured) return
        downloadedIds.filter { store.get(it) == null }.forEach(::enqueue)
    }

    /** Scan (or re-scan) one episode now. */
    fun enqueue(id: String) {
        store.set(id, AdScan(AdScanStatus.WAITING))
        val request = OneTimeWorkRequestBuilder<AdScanWorker>()
            .setInputData(workDataOf(AdScanWorker.KEY_ID to id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (settings.adWifiOnly.value) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, request)
    }

    private fun workName(id: String) = "ad-scan:$id"
}

@OptIn(UnstableApi::class)
class AdScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val app = applicationContext.appContainer
        val store = app.adStore
        val media = withContext(Dispatchers.Main) { app.media } // created on the main thread

        val download = withContext(Dispatchers.IO) { media.downloadManager.downloadIndex.getDownload(id) }
        if (download == null || download.state != Download.STATE_COMPLETED) {
            store.remove(id)
            return Result.failure()
        }
        // Prefer the stored episode: it has the feed's transcript link, which older downloads didn't record.
        val episode = app.repository.findEpisode(id) ?: runCatching {
            Json { ignoreUnknownKeys = true }.decodeFromString(EpisodeEntity.serializer(), String(download.request.data))
        }.getOrNull() ?: return Result.failure()

        val creds = app.credentials
        if (creds.anthropicKey.isBlank()) {
            store.set(id, AdScan(AdScanStatus.FAILED, error = "Add your Anthropic key in Settings"))
            return Result.failure()
        }

        store.set(id, AdScan(AdScanStatus.ANALYSING))
        return try {
            val result = app.adDetector.detect(episode, media.downloadCache, creds.deepgramKey, creds.anthropicKey)
            store.set(id, AdScan(AdScanStatus.DONE, result.segments, source = result.source))
            Result.success()
        } catch (e: AdDetectionException) {
            store.set(id, AdScan(AdScanStatus.FAILED, error = e.message))
            Result.failure()
        } catch (e: Exception) {
            // Network hiccups and server errors (including Claude API errors): try again a couple of times.
            if (runAttemptCount < 2) {
                store.set(id, AdScan(AdScanStatus.WAITING))
                Result.retry()
            } else {
                store.set(id, AdScan(AdScanStatus.FAILED, error = (e as? IOException)?.message ?: "Couldn't analyse this episode"))
                Result.failure()
            }
        }
    }

    companion object {
        const val KEY_ID = "id"
    }
}
