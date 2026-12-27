package app.podcatcher.ads

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.ForegroundInfo
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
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
import java.util.concurrent.TimeUnit

/**
 * Schedules ad scans. Only episodes you chose "Download & skip ads" for (or asked to check) are
 * scanned, so nothing is spent on episodes you never listen to.
 */
class AdScanner(
    private val context: Context,
    private val store: AdStore,
    private val settings: AppSettings,
    private val credentials: ApiCredentials,
    private val evalSet: EvalSet,
) {
    private val prefs = context.getSharedPreferences("ad_requests", Context.MODE_PRIVATE)

    val keys: AdDetector.Keys
        get() = AdDetector.Keys(credentials.groqKey, credentials.deepseekKey, credentials.deepgramKey, credentials.anthropicKey)

    /** Whether the chosen provider has the keys it needs. */
    val isConfigured: Boolean
        get() = when (settings.adProvider.value) {
            AdProvider.GROQ_DEEPSEEK -> credentials.groqKey.isNotBlank() && credentials.deepseekKey.isNotBlank()
            AdProvider.DEEPGRAM_CLAUDE -> credentials.deepgramKey.isNotBlank() && credentials.anthropicKey.isNotBlank()
        }

    private fun isRequested(id: String) = prefs.getBoolean(id, false)

    /** "Download & skip ads": remember the choice so the check runs once the download finishes. */
    fun request(id: String) {
        prefs.edit().putBoolean(id, true).apply()
        store.set(id, AdScan(AdScanStatus.WAITING))
    }

    /** Called when a download finishes. */
    fun onDownloaded(id: String) {
        if (isRequested(id) && store.get(id)?.status != AdScanStatus.DONE) enqueue(id)
    }

    fun onRemoved(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        prefs.edit().remove(id).apply()
        store.remove(id)
        evalSet.removeTranscript(id) // an approved episode keeps its own copy in the eval set
    }

    /** "Skips were right": add the episode to the eval set, fetching its transcript if it wasn't kept. */
    fun approve(episode: EpisodeEntity) {
        val scan = store.get(episode.id)?.takeIf { it.status == AdScanStatus.DONE } ?: return
        val case = evalSet.approve(episode, scan)
        if (case.transcript.isEmpty()) {
            val request = OneTimeWorkRequestBuilder<EvalTranscriptWorker>()
                .setInputData(workDataOf(AdScanWorker.KEY_ID to episode.id))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("eval-transcript:${episode.id}", ExistingWorkPolicy.KEEP, request)
        }
    }

    /** Picks up requested episodes whose check never ran, e.g. after the keys are first added. */
    fun scanMissing(downloadedIds: Collection<String>) {
        downloadedIds.filter { isRequested(it) && store.get(it)?.status.let { s -> s == null || s == AdScanStatus.WAITING } }
            .forEach(::enqueue)
    }

    /** Check (or re-check) one downloaded episode now. */
    fun enqueue(id: String) {
        prefs.edit().putBoolean(id, true).apply()
        store.set(id, AdScan(AdScanStatus.WAITING))
        val request = OneTimeWorkRequestBuilder<AdScanWorker>()
            .setInputData(workDataOf(AdScanWorker.KEY_ID to id, AdScanWorker.KEY_ASKED_AT to System.currentTimeMillis()))
            // Expedited: start straight away rather than when the system gets round to it.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (settings.adWifiOnly.value) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(id), ExistingWorkPolicy.KEEP, request)
    }

    private fun workName(id: String) = "ad-scan:$id"
}

@OptIn(UnstableApi::class)
class AdScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** Only used on Android 11 and older, where an expedited check runs with a small notification. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ad_checks", "Ad checks", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, "ad_checks")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Checking for ads")
            .setOngoing(true)
            .build()
        return ForegroundInfo(4207, notification)
    }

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

        val scanner = app.adScanner
        val hasFeedPath = episode.transcriptUrl != null &&
            (app.credentials.anthropicKey.isNotBlank() || app.credentials.deepseekKey.isNotBlank())
        if (!scanner.isConfigured && !hasFeedPath) {
            store.set(id, AdScan(AdScanStatus.FAILED, error = "Add your API key in Settings"))
            return Result.failure()
        }

        store.set(id, AdScan(AdScanStatus.ANALYSING))
        val askedAt = inputData.getLong(KEY_ASKED_AT, 0)
        val startedAt = System.currentTimeMillis()
        return try {
            val result = app.adDetector.detect(episode, media.downloadCache, app.settings.adProvider.value, scanner.keys) { p ->
                store.set(id, AdScan(AdScanStatus.ANALYSING, progress = p))
            }
            val now = System.currentTimeMillis()
            val times = result.times.copy(
                waitMs = if (askedAt > 0) startedAt - askedAt else 0,
                totalMs = now - if (askedAt > 0) askedAt else startedAt,
            )
            store.set(id, AdScan(AdScanStatus.DONE, result.segments, source = result.source, usage = result.usage, times = times))
            app.evalSet.saveTranscript(id, result.transcript)
            app.usage.add(
                CostEntry(System.currentTimeMillis(), id, episode.title, episode.podcastTitle, result.source.name, result.usage,
                    adMs = result.segments.sumOf { it.endMs - it.startMs }, times = times)
            )
            Result.success()
        } catch (e: AdDetectionException) {
            store.set(id, AdScan(AdScanStatus.FAILED, error = e.message))
            Result.failure()
        } catch (e: Exception) {
            // Network hiccups and server errors (including Claude API errors): try again a couple of times.
            // Connection problems (including Android briefly cutting off background internet, which
            // shows up as "unable to resolve host") get several patient retries; other errors two.
            val connection = e is java.net.UnknownHostException || e is java.net.ConnectException ||
                e is java.net.SocketTimeoutException || e is java.net.NoRouteToHostException
            if (runAttemptCount < if (connection) 6 else 2) {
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
        const val KEY_ASKED_AT = "asked_at"
    }
}

/** Fetches the transcript for an approved eval episode that was checked before transcripts were kept. */
@OptIn(UnstableApi::class)
class EvalTranscriptWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(AdScanWorker.KEY_ID) ?: return Result.failure()
        val app = applicationContext.appContainer
        val case = app.evalSet.cases.value[id]?.takeIf { it.transcript.isEmpty() } ?: return Result.success()
        val media = withContext(Dispatchers.Main) { app.media }
        val download = withContext(Dispatchers.IO) { media.downloadManager.downloadIndex.getDownload(id) }
        if (download?.state != Download.STATE_COMPLETED) return Result.failure() // deleted before it ran
        val episode = app.repository.findEpisode(id) ?: return Result.failure()
        return try {
            val (lines, usage) = app.adDetector.transcribeOnly(episode, media.downloadCache, app.adScanner.keys)
            app.evalSet.saveTranscript(id, lines)
            if (usage.costUsd > 0) app.usage.add(
                CostEntry(System.currentTimeMillis(), id, episode.title, episode.podcastTitle, "EVAL_TRANSCRIPT", usage,
                    adMs = case.segments.sumOf { it.endMs - it.startMs })
            )
            Result.success()
        } catch (e: AdDetectionException) {
            Result.failure()
        } catch (e: Exception) {
            if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
    }
}
