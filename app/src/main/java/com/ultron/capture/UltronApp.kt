package com.ultron.capture

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import com.ultron.capture.data.AiService
import com.ultron.capture.data.BackupManager
import com.ultron.capture.data.KeystoreSecretStore
import com.ultron.capture.data.SecretStore
import com.ultron.capture.data.SettingsStore
import com.ultron.capture.data.VaultRepository
import com.ultron.capture.data.WorkScheduler
import com.ultron.capture.data.db.UltronDatabase
import com.ultron.capture.work.AndroidWorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual dependency container. Tests can replace pieces through the constructor. */
class AppContainer(
    context: Context,
    val database: UltronDatabase = UltronDatabase.build(context),
    secretStore: Lazy<SecretStore> = lazy { KeystoreSecretStore(context) },
    scheduler: WorkScheduler = AndroidWorkScheduler(context),
    aiServiceFactory: ((SettingsStore, UltronDatabase) -> AiService)? = null,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(context, secretStore)
    val ai: AiService = aiServiceFactory?.invoke(settings, database) ?: AiService(settings, database.usage())
    val workScheduler = scheduler
    val repository = VaultRepository(database, settings, ai, scheduler, scope)
    val backup = BackupManager(context, database, repository)
    val exporter = com.ultron.capture.data.ExportService(context, backup, repository)
}

class UltronApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(android.util.Log.WARN).build()

    override fun onCreate() {
        super.onCreate()
        if (!::container.isInitialized) container = AppContainer(this)
        container.scope.launch {
            container.repository.ensureSeeded()
            container.repository.maintenance()
            container.workScheduler.scheduleDigest(container.settings.state.value.dailyDigest)
        }
    }

    /** Used by instrumentation/Robolectric tests to inject a container before UI starts. */
    fun replaceContainer(c: AppContainer) { container = c }
}
