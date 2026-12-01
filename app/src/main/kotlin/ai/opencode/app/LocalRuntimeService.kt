package ai.opencode.app

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.server.runtime.LocalRuntimeClient
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface LocalRuntimeServiceClient {
    fun start()
    fun setWorkActive(active: Boolean)

    companion object Key : DependencyKey<LocalRuntimeServiceClient> {
        override val liveValue: LocalRuntimeServiceClient = object : LocalRuntimeServiceClient {
            override fun start() = LocalRuntimeService.start(dependency(AppContext))
            override fun setWorkActive(active: Boolean) = LocalRuntimeService.setWorkActive(dependency(AppContext), active)
        }
        override val testValue: LocalRuntimeServiceClient = object : LocalRuntimeServiceClient {
            override fun start() = Unit
            override fun setWorkActive(active: Boolean) = Unit
        }
    }
}

class LocalRuntimeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var workActive = false
    @Volatile private var starting = false
    @Volatile private var startGeneration = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        createChannel()
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpenCode:LocalRuntime")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            startGeneration++
            workActive = false
            starting = false
            updateWakeLock()
            scope.launch {
                lifecycleMutex.withLock { dependency(LocalRuntimeClient).stop() }
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_WORK_STATE) {
            workActive = intent.getBooleanExtra(EXTRA_WORK_ACTIVE, false)
        }
        startForeground()
        if (intent?.action == ACTION_WORK_STATE && !workActive) {
            updateWakeLock()
            return START_STICKY
        }
        val generation = ++startGeneration
        starting = true
        updateWakeLock()
        scope.launch {
            lifecycleMutex.withLock {
                runCatching {
                    if (intent?.action == ACTION_RESTART) dependency(LocalRuntimeClient).restart()
                    else dependency(LocalRuntimeClient).ensureStarted()
                }
            }
            if (generation == startGeneration) starting = false
            updateWakeLock()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        startGeneration++
        workActive = false
        starting = false
        updateWakeLock()
        scope.launch { lifecycleMutex.withLock { dependency(LocalRuntimeClient).stop() } }
        super.onDestroy()
    }

    @Synchronized
    private fun updateWakeLock() {
        val lock = wakeLock ?: return
        val held = lock.isHeld
        if ((workActive || starting) && !held) lock.acquire()
        if (!workActive && !starting && held) lock.release()
    }

    private fun startForeground() {
        val stop = Intent(this, LocalRuntimeService::class.java).apply { action = ACTION_STOP }
        val content = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = PendingIntent.getService(
            this,
            1,
            stop,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val restartIntent = Intent(this, LocalRuntimeService::class.java).apply { action = ACTION_RESTART }
        val restartAction = PendingIntent.getService(
            this,
            2,
            restartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.flashcode_notify)
            .setContentTitle(getString(R.string.local_runtime_notification_title))
            .setContentText(getString(R.string.local_runtime_notification_text))
            .setContentIntent(content)
            .addAction(0, getString(R.string.local_runtime_notification_restart), restartAction)
            .addAction(0, getString(R.string.local_runtime_notification_stop), stopAction)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                getString(R.string.local_runtime_notification_title),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) },
        )
    }

    companion object {
        private const val CHANNEL = "local-runtime"
        private const val NOTIFICATION_ID = 4099
        private const val ACTION_STOP = "ai.opencode.app.STOP_LOCAL_RUNTIME"
        private const val ACTION_RESTART = "ai.opencode.app.RESTART_LOCAL_RUNTIME"
        private const val ACTION_WORK_STATE = "ai.opencode.app.LOCAL_RUNTIME_WORK_STATE"
        private const val EXTRA_WORK_ACTIVE = "active"
        @Volatile private var running = false

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LocalRuntimeService::class.java))
        }

        fun setWorkActive(context: Context, active: Boolean) {
            if (!active && !running) return
            val intent = Intent(context, LocalRuntimeService::class.java)
                .setAction(ACTION_WORK_STATE)
                .putExtra(EXTRA_WORK_ACTIVE, active)
            context.startForegroundService(intent)
        }
    }
}
