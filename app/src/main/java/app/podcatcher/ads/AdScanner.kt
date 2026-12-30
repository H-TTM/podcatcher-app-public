package app.podcatcher.ads

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import app.podcatcher.AppContainer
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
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
    private val usage: UsageTracker,
) {
    private val prefs = context.getSharedPreferences("ad_requests", Context.MODE_PRIVATE)

    val keys: AdDetector.Keys
        get() = AdDetector.Keys(credentials.groqKey, credentials.deepseekKey, credentials.deepgramKey, credentials.anthropicKey, credentials.openaiKey)

    /** Whether the chosen provider has the keys it needs. */
    val isConfigured: Boolean
        get() = keys.canUse(settings.adProvider.value)

    /** Checks queued since the app started, with the Wi-Fi setting they were queued under. */
    private val queued = ConcurrentHashMap<String, Boolean>()
    /** Episodes whose early check of the start was queued since the app started. */
    private val earlyQueued: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun isRequested(id: String) = prefs.getBoolean(id, false)

    /** "Download & skip ads": remember the choice so the check runs once the download finishes. */
    fun request(id: String) {
        prefs.edit().putBoolean(id, true).apply()
        queued.remove(id)
        store.set(id, AdScan(AdScanStatus.WAITING, needsWifi = settings.adWifiOnly.value))
        // Check the first 10 minutes while the rest downloads, so it can be played straight away.
        if (settings.adProvider.value.usesGroq && isConfigured) {
            val early = OneTimeWorkRequestBuilder<EarlyAdWorker>()
                .setInputData(workDataOf(AdScanWorker.KEY_ID to id))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(networkConstraints(settings.adWifiOnly.value))
                .build()
            earlyQueued += id
            WorkManager.getInstance(context).enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, early)
        }
    }

    private fun networkConstraints(wifiOnly: Boolean) = Constraints.Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .build()

    /** Called when a download finishes. */
    fun onDownloaded(id: String) {
        if (isRequested(id) && !queued.containsKey(id) && store.get(id)?.status != AdScanStatus.DONE) enqueue(id, replace = false)
    }

    fun onRemoved(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        prefs.edit().remove(id).apply()
        queued.remove(id)
        earlyQueued.remove(id)
        store.remove(id)
        evalSet.removeTranscript(id) // an approved episode keeps its own copy in the eval set
        evalSet.removeEarly(id)
    }

    /** "Skips were right": add the episode to the eval set, fetching its transcript if it wasn't kept. */
    fun approve(episode: EpisodeEntity) {
        val scan = store.get(episode.id)?.takeIf { it.status == AdScanStatus.DONE } ?: return
        val case = evalSet.approve(episode, scan)
        evalSet.fillRuns(usage.entries.value)
        if (case.transcript.isEmpty()) {
            val request = OneTimeWorkRequestBuilder<EvalTranscriptWorker>()
                .setInputData(workDataOf(AdScanWorker.KEY_ID to episode.id))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("eval-transcript:${episode.id}", ExistingWorkPolicy.KEEP, request)
        }
    }

    /** Runs every approved episode's saved transcript past [reader], to compare it with the approved ads. */
    fun runEval(reader: AdReader) {
        if (evalSet.runStatus.value?.running == true) return
        evalSet.runStatus.value = EvalSet.RunStatus(true, "Starting…")
        val request = OneTimeWorkRequestBuilder<EvalRunWorker>()
            .setInputData(workDataOf(EvalRunWorker.KEY_READER to reader.name, EvalRunWorker.KEY_ASKED_AT to System.currentTimeMillis()))
            .setConstraints(networkConstraints(wifiOnly = false)) // only text is sent
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("eval-run", ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Picks up requested episodes whose check never ran, e.g. after the keys are first added. When the
     * app is opened afresh this also replaces a check left waiting to retry, so it runs straight away.
     * Checks already queued since then are left alone unless the Wi-Fi setting has changed.
     */
    fun scanMissing(downloadedIds: Collection<String>) {
        downloadedIds.filter { isRequested(it) && store.get(it)?.status.let { s -> s == null || s == AdScanStatus.WAITING } }
            .filter { queued[it] != settings.adWifiOnly.value }
            .forEach { enqueue(it, replace = queued.containsKey(it) || it !in earlyQueued) }
    }

    /**
     * "Check for ads", "Check now", "Check again": check one downloaded episode now, instead of any
     * check still waiting. [anyNetwork] allows mobile data for this check whatever the setting says.
     */
    fun checkNow(id: String, anyNetwork: Boolean) = enqueue(id, replace = true, anyNetwork = anyNetwork)

    private fun enqueue(id: String, replace: Boolean, anyNetwork: Boolean = false) {
        val wifiOnly = settings.adWifiOnly.value && !anyNetwork
        queued[id] = settings.adWifiOnly.value
        prefs.edit().putBoolean(id, true).apply()
        // Ads already found in the first minutes keep being skipped meanwhile.
        val early = store.get(id)?.takeIf { it.status == AdScanStatus.WAITING && it.partialUpToSec != null }
        store.set(id, AdScan(AdScanStatus.WAITING, early?.segments.orEmpty(), partialUpToSec = early?.partialUpToSec, needsWifi = wifiOnly))
        val request = OneTimeWorkRequestBuilder<AdScanWorker>()
            .setInputData(workDataOf(AdScanWorker.KEY_ID to id, AdScanWorker.KEY_ASKED_AT to System.currentTimeMillis(), AdScanWorker.KEY_WIFI to wifiOnly))
            // Expedited: start straight away rather than when the system gets round to it.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, FIRST_RETRY_MS, TimeUnit.MILLISECONDS)
            .setConstraints(networkConstraints(wifiOnly))
            .build()
        // Unless replacing, runs after any early check of the start that's still going (and reuses its transcript).
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
        WorkManager.getInstance(context).enqueueUniqueWork(workName(id), policy, request)
    }

    private fun workName(id: String) = "ad-scan:$id"

    companion object {
        /** Wait before the first retry; WorkManager doubles it each time. */
        const val FIRST_RETRY_MS = 60_000L

        /** What to show while waiting to retry after [e]; [attempt] counts from 0. */
        fun waitingToRetry(e: Exception, attempt: Int, now: Long, needsWifi: Boolean, early: EarlyCheck?): AdScan {
            val message = e.message.orEmpty()
            val reason = when {
                listOf("Groq", "DeepSeek", "Deepgram", "Claude", "OpenAI").any { message.startsWith(it) } -> message
                e is IOException -> "Connection problem"
                else -> "Something went wrong"
            }
            return AdScan(
                AdScanStatus.WAITING, early?.segments.orEmpty(), error = reason, partialUpToSec = early?.upToSec,
                needsWifi = needsWifi, retryAtMs = now + (FIRST_RETRY_MS shl attempt),
            )
        }
    }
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
        val episode = (app.repository.findEpisode(id) ?: runCatching {
            Json { ignoreUnknownKeys = true }.decodeFromString(EpisodeEntity.serializer(), String(download.request.data))
        }.getOrNull())?.downloadedAs(download) ?: return Result.failure()

        val scanner = app.adScanner
        val hasFeedPath = episode.transcriptUrl != null && scanner.keys.readerFor(app.settings.adProvider.value) != null
        if (!scanner.isConfigured && !hasFeedPath) {
            store.set(id, AdScan(AdScanStatus.FAILED, error = "Add your API key in Settings"))
            return Result.failure()
        }

        val needsWifi = inputData.getBoolean(KEY_WIFI, false)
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
            val result = app.adDetector.detect(episode, media.downloadCache, app.settings.adProvider.value, scanner.keys, early, app.evalSet.parts(id)) { p ->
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
            store.set(id, AdScan(AdScanStatus.DONE, result.segments, source = result.source, usage = result.usage, times = times, reader = result.reader))
            app.evalSet.addRun(id, result.segments, now, result.reader, result.source.name, result.usage, times.readMs, heard = result.transcript)
            app.evalSet.saveTranscript(id, result.transcript)
            app.usage.add(
                CostEntry(System.currentTimeMillis(), id, episode.title, episode.podcastTitle, result.source.name, result.usage,
                    adMs = result.segments.sumOf { it.endMs - it.startMs }, times = times)
            )
            Result.success()
        } catch (e: CancellationException) {
            // Stopped by Android (say Wi-Fi dropped; it restarts by itself), or the download was deleted.
            if (store.get(id)?.status == AdScanStatus.ANALYSING) {
                store.set(id, AdScan(AdScanStatus.WAITING, earlyAds, partialUpToSec = early?.upToSec, needsWifi = needsWifi))
            }
            throw e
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
                store.set(id, AdScanner.waitingToRetry(e, runAttemptCount, System.currentTimeMillis(), needsWifi, early))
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
        const val KEY_WIFI = "wifi_only"
    }
}

/** The episode with the address its downloaded copy is filed under, in case the feed has changed it since. */
@OptIn(UnstableApi::class)
private fun EpisodeEntity.downloadedAs(download: Download) = copy(audioUrl = download.request.uri.toString())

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
        val episode = app.repository.findEpisode(id)?.downloadedAs(download) ?: return Result.failure()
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

/** Re-runs the eval set with one AI, a few episodes at a time. Each result is saved as it arrives. */
class EvalRunWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.appContainer
        val set = app.evalSet
        val reader = AdReader.valueOf(inputData.getString(KEY_READER) ?: return Result.failure())
        val askedAt = inputData.getLong(KEY_ASKED_AT, 0)
        val ready = set.cases.value.values.filter { it.transcript.isNotEmpty() }
        // If Android stopped and restarted this, don't pay again for the ones already done.
        val todo = ready.filter { c -> c.runs.none { !it.approved && it.ai == reader && it.at >= askedAt } }
        val done = AtomicInteger(ready.size - todo.size)
        val failed = AtomicInteger(0)
        var why = ""
        fun progress() { set.runStatus.value = EvalSet.RunStatus(true, "${reader.label}: ${done.get()} of ${ready.size} done…") }
        progress()
        val gate = Semaphore(3)
        return try {
            coroutineScope {
                todo.map { case ->
                    async {
                        gate.withPermit {
                            val problem = runOne(app, case, reader)
                            if (problem == null) done.incrementAndGet() else { failed.incrementAndGet(); why = problem }
                            progress()
                        }
                    }
                }.awaitAll()
            }
            set.runStatus.value = EvalSet.RunStatus(false, "${reader.label}: finished ${done.get()} of ${ready.size}" +
                if (failed.get() > 0) ". The rest failed ($why)." else ".")
            Result.success()
        } catch (e: CancellationException) {
            set.runStatus.value = null
            throw e
        } catch (e: AdDetectionException) { // a rejected key or no credit: the rest would fail too
            set.runStatus.value = EvalSet.RunStatus(false, "Stopped after ${done.get()} of ${ready.size}. ${e.message}")
            Result.failure()
        }
    }

    /** Null when it worked, otherwise what went wrong. */
    private suspend fun runOne(app: AppContainer, case: EvalCase, reader: AdReader): String? {
        var problem = "unknown error"
        repeat(3) { attempt ->
            try {
                val start = System.currentTimeMillis()
                val (found, usage) = app.adDetector.rerun(case, reader, app.adScanner.keys)
                val now = System.currentTimeMillis()
                app.evalSet.addRun(case.episodeId, found, now, reader, null, usage, now - start)
                app.usage.add(
                    CostEntry(now, case.episodeId, case.episodeTitle, case.podcastTitle, "EVAL_RUN", usage, checks = 0,
                        adMs = case.segments.sumOf { it.endMs - it.startMs })
                )
                return null
            } catch (e: CancellationException) {
                throw e
            } catch (e: AdDetectionException) {
                if ("declined" in e.message.orEmpty()) return e.message // just this episode
                throw e
            } catch (e: Exception) {
                problem = (e as? IOException)?.message ?: "unreadable answer"
                if (attempt < 2) kotlinx.coroutines.delay(5_000L * (attempt + 1))
            }
        }
        return problem
    }

    companion object {
        const val KEY_READER = "reader"
        const val KEY_ASKED_AT = "asked_at"
    }
}

/**
 * Works through an episode while it's still downloading. The first 10 minutes are checked for ads
 * as soon as they arrive, so they're skipped straight away; the rest is transcribed piece by piece
 * as it lands, which leaves the full check only the ads to find. Always ends in success, because the
 * full check is queued after it and would otherwise be cancelled too. Anything that fails or doesn't
 * get done here is simply left for the full check.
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
        suspend fun download() = withContext(Dispatchers.IO) { media.downloadManager.downloadIndex.getDownload(id) }
        var episode: EpisodeEntity? = app.repository.findEpisode(id)
        val deadline = System.currentTimeMillis() + 60 * 60 * 1000L
        var bytes: Long
        var length: Long
        // Wait until the first 10 minutes are on the phone.
        while (true) {
            if (isStopped || System.currentTimeMillis() > deadline) return
            val download = download()
            if (download != null) {
                if (download.state == Download.STATE_COMPLETED || download.state == Download.STATE_FAILED ||
                    download.state == Download.STATE_REMOVING
                ) return // finished (the full check takes over) or abandoned
                if (episode == null) episode = runCatching {
                    Json { ignoreUnknownKeys = true }.decodeFromString(EpisodeEntity.serializer(), String(download.request.data))
                }.getOrNull()
            }
            episode = download?.let { episode?.downloadedAs(it) } ?: episode
            val ep = episode
            if (ep != null) {
                // Only worth it for long MP3s (which can be cut anywhere) without a transcript in the feed.
                if (ep.transcriptUrl != null || CachedAudio.mimeType(ep.audioUrl) != "audio/mpeg" || ep.durationSec < 15 * 60) return
                length = androidx.media3.datasource.cache.ContentMetadata.getContentLength(cache.getContentMetadata(ep.audioUrl))
                    .takeIf { it > 0 } ?: download?.contentLength ?: -1
                if (length > 0) {
                    bytes = length * EARLY_SEC / ep.durationSec
                    if (cache.getCachedLength(ep.audioUrl, 0, bytes) >= bytes) break
                }
            }
            delay(POLL_MS)
        }
        val ep = episode ?: return
        val keys = app.adScanner.keys
        val provider = app.settings.adProvider.value
        val saved = app.evalSet.parts(id).filter { it.fileLength == length } // from before Android stopped this check, if it did
        val sendUntil = System.currentTimeMillis() + SEND_FOR_MS
        val gaveUp = AtomicBoolean(false)

        suspend fun transcribe(position: Long, size: Long): SentPart? = saved.find { it.position == position && it.size == size } ?: try {
            app.adDetector.transcribePart(ep, cache, keys, position, size, length).also {
                currentCoroutineContext().ensureActive() // not if the download was deleted meanwhile
                app.evalSet.savePart(id, it)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            gaveUp.set(true) // e.g. over Groq's limit: send no more now, the full check retries patiently
            null
        }

        coroutineScope {
            launch {
                if (app.evalSet.early(id) != null) return@launch
                val start = transcribe(0, bytes) ?: return@launch
                val early = try {
                    app.adDetector.earlyCheck(ep, provider, keys, start.lines, bytes, EARLY_SEC.toDouble())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@launch
                }
                ensureActive()
                val waiting = app.adStore.get(id) ?: return@launch // deleted meanwhile
                app.evalSet.saveEarly(id, early)
                app.adStore.set(id, waiting.copy(segments = early.segments, partialUpToSec = early.upToSec))
            }
            val gate = Semaphore(PARALLEL)
            for ((position, size) in GroqTranscriber.cut(bytes, length, PIECE)) {
                // Wait for this piece to land.
                while (cache.getCachedLength(ep.audioUrl, position, size) < size) {
                    val state = download()?.state
                    if (state == null || state == Download.STATE_FAILED || state == Download.STATE_REMOVING ||
                        state == Download.STATE_COMPLETED && cache.getCachedLength(ep.audioUrl, position, size) < size ||
                        gaveUp.get() || System.currentTimeMillis() > sendUntil
                    ) return@coroutineScope
                    delay(POLL_MS)
                }
                launch { gate.withPermit { if (!gaveUp.get()) transcribe(position, size) } }
            }
        }
    }

    private companion object {
        const val EARLY_SEC = 600L
        const val POLL_MS = 500L
        /** Size of each piece sent while downloading, and how many go up at once. */
        const val PIECE = 6L * 1024 * 1024
        const val PARALLEL = 3
        /** On a slow download, stop here and leave the rest to the full check, as Android limits long urgent work. */
        const val SEND_FOR_MS = 5 * 60 * 1000L
    }
}
