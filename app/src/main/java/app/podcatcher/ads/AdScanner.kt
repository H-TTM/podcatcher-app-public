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
        // Check the first 10 minutes while the rest downloads, so it can be played straight away.
        if (settings.adProvider.value == AdProvider.GROQ_DEEPSEEK && isConfigured) {
            val early = OneTimeWorkRequestBuilder<EarlyAdWorker>()
                .setInputData(workDataOf(AdScanWorker.KEY_ID to id))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, early)
        }
    }

    private fun networkConstraints() = Constraints.Builder()
        .setRequiredNetworkType(if (settings.adWifiOnly.value) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .build()

    /** Called when a download finishes. */
    fun onDownloaded(id: String) {
        if (isRequested(id) && store.get(id)?.status != AdScanStatus.DONE) enqueue(id)
    }

    fun onRemoved(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        prefs.edit().remove(id).apply()
        store.remove(id)
        evalSet.removeTranscript(id) // an approved episode keeps its own copy in the eval set
        evalSet.removeEarly(id)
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
            .setConstraints(networkConstraints())
            .build()
        // Runs after any early check of the start that's still going (and reuses its transcript).
        WorkManager.getInstance(context).enqueueUniqueWork(workName(id), ExistingWorkPolicy.APPEND_OR_REPLACE, request)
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

        val askedAt = inputData.getLong(KEY_ASKED_AT, 0)
        // Queued twice (e.g. on reopening the app while waiting)? Skip if a check finished since this was asked.
        val done = applicationContext.getSharedPreferences("ad_done_at", Context.MODE_PRIVATE)
        if (askedAt > 0 && done.getLong(id, 0) > askedAt && store.get(id)?.status == AdScanStatus.DONE) return Result.success()
        // The first minutes may already have been checked while downloading: keep skipping those ads meanwhile.
        val early = app.evalSet.early(id)
        val earlyAds = early?.segments.orEmpty()
        store.set(id, AdScan(AdScanStatus.ANALYSING, earlyAds, partialUpToSec = early?.upToSec))
        val startedAt = System.currentTimeMillis()
        return try {
            val result = app.adDetector.detect(episode, media.downloadCache, app.settings.adProvider.value, scanner.keys, early) { p ->
                store.set(id, AdScan(AdScanStatus.ANALYSING, earlyAds, partialUpToSec = early?.upToSec, progress = p))
            }
            val now = System.currentTimeMillis()
            val totalMs = now - if (askedAt > 0) askedAt else startedAt
            val times = result.times.copy(
                waitMs = if (askedAt > 0) startedAt - askedAt else 0,
                totalMs = totalMs,
                // With an early check, ad-free listening could start when it was ready (often before the download finished).
                listenMs = if (early != null && askedAt > 0) (early.readyAt - askedAt).coerceAtLeast(0) else totalMs,
            )
            app.evalSet.removeEarly(id)
            done.edit().putLong(id, now).apply()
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

/**
 * Checks the first 10 minutes of an episode while it's still downloading, so its ads are skipped
 * straight away; the full check later reuses this transcript. Always ends in success, because the
 * full check is queued after it and would otherwise be cancelled too.
 */
@OptIn(UnstableApi::class)
class EarlyAdWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ad_checks", "Ad checks", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, "ad_checks")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Checking for ads")
            .setOngoing(true)
            .build()
        return ForegroundInfo(4208, notification)
    }

    override suspend fun doWork(): Result {
        runCatching { check() }
        return Result.success()
    }

    private suspend fun check() {
        val id = inputData.getString(AdScanWorker.KEY_ID) ?: return
        val app = applicationContext.appContainer
        val media = withContext(Dispatchers.Main) { app.media }
        val cache = media.downloadCache
        var episode: EpisodeEntity? = app.repository.findEpisode(id)
        val deadline = System.currentTimeMillis() + 60 * 60 * 1000L
        var bytes: Long
        // Wait until the first 10 minutes are on the phone.
        while (true) {
            if (isStopped || System.currentTimeMillis() > deadline) return
            val download = withContext(Dispatchers.IO) { media.downloadManager.downloadIndex.getDownload(id) }
            if (download != null) {
                if (download.state == Download.STATE_COMPLETED || download.state == Download.STATE_FAILED ||
                    download.state == Download.STATE_REMOVING
                ) return // finished (the full check takes over) or abandoned
                if (episode == null) episode = runCatching {
                    Json { ignoreUnknownKeys = true }.decodeFromString(EpisodeEntity.serializer(), String(download.request.data))
                }.getOrNull()
            }
            val ep = episode
            if (ep != null) {
                // Only worth it for long MP3s (which can be cut anywhere) without a transcript in the feed.
                if (ep.transcriptUrl != null || CachedAudio.mimeType(ep.audioUrl) != "audio/mpeg" || ep.durationSec < 15 * 60) return
                val length = CachedAudio.length(cache, ep.audioUrl).takeIf { it > 0 } ?: download?.contentLength ?: -1
                if (length > 0) {
                    bytes = length * EARLY_SEC / ep.durationSec
                    if (cache.getCachedLength(ep.audioUrl, 0, bytes) >= bytes) break
                }
            }
            kotlinx.coroutines.delay(2000)
        }
        val ep = episode ?: return
        val early = app.adDetector.earlyCheck(ep, cache, app.adScanner.keys, bytes, EARLY_SEC.toDouble())
        val store = app.adStore
        if (store.get(id)?.status == AdScanStatus.DONE) return // the full check got there first
        app.evalSet.saveEarly(id, early)
        if (store.get(id)?.status != AdScanStatus.ANALYSING) {
            store.set(id, AdScan(AdScanStatus.WAITING, early.segments, partialUpToSec = early.upToSec))
        }
    }

    private companion object {
        const val EARLY_SEC = 600L
    }
}
