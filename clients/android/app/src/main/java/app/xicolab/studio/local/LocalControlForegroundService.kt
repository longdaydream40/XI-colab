package app.xicolab.studio.local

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
import androidx.core.app.NotificationCompat
import app.xicolab.studio.MainActivity
import app.xicolab.studio.R

/**
 * Process-scoped holder bridging ComfyViewModel and the Android Foreground Service hosting LocalHttpServer.
 */
object LocalRuntimeHost {
    @Volatile
    private var server: LocalHttpServer? = null
    @Volatile
    private var activeCount: Int = 0

    @Synchronized
    fun ensureStarted(context: Context): LocalHttpServer {
        val appCtx = context.applicationContext
        server?.let { existing ->
            if (!LocalControlForegroundService.isRunning()) {
                LocalControlForegroundService.start(appCtx)
            }
            return existing
        }
        val store = LocalStateStore(appCtx)
        val google = LocalGoogleAndDrive(store)
        val colab = LocalColabClient(appCtx, google)
        val engine = LocalControllerEngine(store, google, colab)
        val token = store.getOrCreateLocalToken()
        val srv = LocalHttpServer(engine, token)
        srv.start(8765)
        activeCount = engine.activeSessionCount()
        engine.onActiveSessionsChanged = { count ->
            activeCount = count
            LocalControlForegroundService.updateNotification(appCtx, count, srv.baseUrl)
        }
        server = srv
        LocalControlForegroundService.start(appCtx)
        return srv
    }

    @Synchronized
    fun ensureForegroundService(context: Context) {
        if (server != null && !LocalControlForegroundService.isRunning()) {
            LocalControlForegroundService.start(context.applicationContext)
        }
    }

    @Synchronized
    fun stopAll(context: Context) {
        val srv = server ?: return
        server = null
        activeCount = 0
        runCatching { srv.stop() }
        runCatching { srv.engine.shutdown() }
        LocalControlForegroundService.stop(context.applicationContext)
    }

    fun currentServer(): LocalHttpServer? = server
    fun currentActiveCount(): Int = activeCount
}

/**
 * Foreground Service keeping the local Colab WebSocket heartbeat, hourly Drive token refresh,
 * and loopback HTTP control server alive while running in Android Local Direct Mode.
 */
class LocalControlForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var destroyed: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        synchronized(this) {
            destroyed = false
            activeInstance = this
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val srv = LocalRuntimeHost.currentServer()
        if (srv == null) {
            promoteToForeground(buildNotification(0, ""))
            synchronized(this) {
                if (activeInstance === this) activeInstance = null
                releaseWakeLock()
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val activeSessions = LocalRuntimeHost.currentActiveCount()
        val notif = buildNotification(activeSessions, srv.baseUrl)
        promoteToForeground(notif)
        synchronized(this) {
            if (!destroyed) activeInstance = this
        }
        syncWakeLock(activeSessions)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            synchronized(this) {
                if (activeInstance === this) activeInstance = null
                releaseWakeLock()
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
    }

    @Synchronized
    override fun onDestroy() {
        destroyed = true
        if (activeInstance === this) activeInstance = null
        releaseWakeLock()
        wakeLock = null
        super.onDestroy()
    }

    @Synchronized
    internal fun syncWakeLock(activeSessions: Int) {
        if (destroyed) return
        if (activeSessions > 0) {
            val wl = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "XIcolab::LocalDirectKeepalive")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            runCatching { wl.acquire(WAKE_LOCK_TIMEOUT_MS) }
        } else {
            releaseWakeLock()
        }
    }

    @Synchronized
    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
    }

    private fun promoteToForeground(notif: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun ensureChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "XIcolab Local Runtime", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Keeps Colab heartbeat and Drive token refresh active in Local Direct Mode"
                }
            )
        }
    }

    private fun buildNotification(activeSessions: Int, url: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val subtitle = when {
            activeSessions > 0 -> "本地直连运行中 · $activeSessions 台活跃实例（心跳与令牌续签保活中）"
            url.isNotEmpty() -> "本地直连引擎待命中 · $url"
            else -> "本地直连服务正在关闭…"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("XIcolab 本机直连模式")
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "xicolab_local_runtime"
        private const val NOTIF_ID = 4108
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L

        @Volatile
        private var activeInstance: LocalControlForegroundService? = null

        fun isRunning(): Boolean = activeInstance != null

        fun start(context: Context) {
            val intent = Intent(context, LocalControlForegroundService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, LocalControlForegroundService::class.java)) }
        }

        fun updateNotification(context: Context, activeSessions: Int, url: String) {
            val instance = activeInstance ?: return
            instance.syncWakeLock(activeSessions)
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val openIntent = Intent(context, MainActivity::class.java)
            val pi = PendingIntent.getActivity(context, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val subtitle = when {
                activeSessions > 0 -> "本地直连运行中 · $activeSessions 台活跃实例（心跳与令牌续签保活中）"
                url.isNotEmpty() -> "本地直连引擎待命中 · $url"
                else -> "本地直连服务正在关闭…"
            }
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("XIcolab 本机直连模式")
                .setContentText(subtitle)
                .setOngoing(true)
                .setContentIntent(pi)
                .build()
            runCatching { mgr.notify(NOTIF_ID, notif) }
        }
    }
}
