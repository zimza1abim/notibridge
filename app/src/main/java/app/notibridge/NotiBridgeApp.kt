package app.notibridge

import android.app.Application
import android.util.Log
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.notibridge.core.CoreJson
import app.notibridge.delivery.Deliverer
import app.notibridge.delivery.DrainScheduler
import app.notibridge.delivery.WebhookClient
import app.notibridge.health.Alerts
import app.notibridge.health.MaintenanceWorker
import app.notibridge.health.WatchdogWorker
import app.notibridge.pipeline.Pipeline
import app.notibridge.pipeline.RecentRing
import app.notibridge.storage.AppDb
import app.notibridge.storage.SecretBox
import app.notibridge.storage.SettingsStore
import app.notibridge.storage.defaultSecretBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class AppContainer(
    val db: AppDb,
    val secrets: SecretBox,
    val settings: SettingsStore,
    val http: AtomicReference<OkHttpClient>,
    val scheduler: DrainScheduler,
    val recent: RecentRing,
    val alerts: Alerts,
    val pipeline: Pipeline,
    val deliverer: Deliverer,
    val webhook: WebhookClient,
)

open class NotiBridgeApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    protected open val scheduleWorkers: Boolean = true

    override fun onCreate() {
        super.onCreate()
        container = buildContainer()
        container.alerts.ensureChannel()
        if (scheduleWorkers) {
            val watch = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
            val clean = PeriodicWorkRequestBuilder<MaintenanceWorker>(24, TimeUnit.HOURS).build()
            WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "notibridge-watch",
                ExistingPeriodicWorkPolicy.KEEP,
                watch,
            )
            WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "notibridge-clean",
                ExistingPeriodicWorkPolicy.KEEP,
                clean,
            )
        }
    }

    protected open fun buildContainer(): AppContainer = createContainer(this, defaultSecretBox())

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(Log.INFO)
            .build()

    companion object {
        fun createContainer(app: Application, secrets: SecretBox): AppContainer {
            val db = Room.databaseBuilder(app, AppDb::class.java, "notibridge.db")
                .addMigrations(AppDb.MIGRATION_1_2, AppDb.MIGRATION_2_3)
                .build()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val settings = SettingsStore(app, scope)
            val http = AtomicReference(
                OkHttpClient.Builder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .retryOnConnectionFailure(false)
                    .build(),
            )
            val scheduler = DrainScheduler(app)
            val recent = RecentRing()
            val alerts = Alerts(app)
            val webhook = WebhookClient { http.get() }
            val pipeline = Pipeline(
                dao = db.dao(),
                secrets = secrets,
                settings = settings,
                scheduler = scheduler,
                selfPackage = app.packageName,
                recent = recent,
                json = CoreJson,
            )
            val deliverer = Deliverer(
                context = app,
                dao = db.dao(),
                secrets = secrets,
                settings = settings,
                client = webhook,
                scheduler = scheduler,
                alerts = alerts,
            )
            pipeline.immediateDrain = {
                if (scheduler.isDrainActive()) {
                    scheduler.enqueue(0L)
                } else {
                    scope.launch {
                        try {
                            deliverer.run(budgetMs = Deliverer.IMMEDIATE_RUN_BUDGET_MS)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            scheduler.enqueue(0L)
                        }
                    }
                }
            }
            return AppContainer(db, secrets, settings, http, scheduler, recent, alerts, pipeline, deliverer, webhook)
        }
    }
}
