package app.podcatcher

import app.podcatcher.ads.UsageTracker
import android.app.Application
import android.content.Context
import androidx.room.Room
import app.podcatcher.ads.AdDetector
import app.podcatcher.ads.AdScanner
import app.podcatcher.ads.AdStore
import app.podcatcher.data.ApiCredentials
import app.podcatcher.data.AppSettings
import app.podcatcher.data.PodcastIndexApi
import app.podcatcher.data.PodcastRepository
import app.podcatcher.data.db.AppDatabase
import app.podcatcher.data.db.MIGRATION_1_2
import app.podcatcher.data.db.MIGRATION_2_3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import app.podcatcher.playback.DownloadTracker
import app.podcatcher.playback.MediaComponents
import okhttp3.OkHttpClient
import app.podcatcher.ads.Gbp
import app.podcatcher.ads.EvalSet
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

const val USER_AGENT = "Podcatcher/1.0 (Android)"

class PodcastApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Hand-rolled dependency container; one per process. */
class AppContainer(private val app: Application) {
    /** Outlives screens and services; for fire-and-forget writes. */
    val appScope: CoroutineScope = MainScope()

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val db = Room.databaseBuilder(app, AppDatabase::class.java, "podcasts.db")
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
        .build()

    val credentials = ApiCredentials(app)
    val settings = AppSettings(app)
    private val api = PodcastIndexApi(http, credentials)

    val repository = PodcastRepository(api, db.podcastDao(), http)

    val adStore = AdStore(app)
    val usage = UsageTracker(app)
        .also { Gbp.load(app); appScope.launch { Gbp.refresh(app, http) } }
    val adDetector = AdDetector(app, http)
    val updates = UpdateChecker(app, http).also { u -> appScope.launch { u.checkIfDue() } }
    val evalSet = EvalSet(app)
    val adScanner = AdScanner(app, adStore, settings, credentials, evalSet, usage)
        .also { usage.fillAdLengths(adStore.scans.value); evalSet.fillRuns(usage.entries.value) }

    // Created lazily on the main thread (DownloadManager must live on one looper).
    val media by lazy { MediaComponents(app) }
    val downloads by lazy {
        DownloadTracker(app, media.downloadManager, onCompleted = adScanner::onDownloaded, onRemoved = adScanner::onRemoved)
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as PodcastApp).container
