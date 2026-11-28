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
        server?.let { return it }
        val appCtx = context.applicationContext
        val store = LocalStateStore(appCtx)
        val google = LocalGoogleAndDrive(store)
        val colab = LocalColabClient(appCtx, google)
        val engine = LocalControllerEngine(store, google, colab)
        val token = store.getOrCreateLocalToken()
        val srv = LocalHttpServer(engine, token)
        srv.start(8765)
        engine.onActiveSessionsChanged = { count ->
            activeCount = count
            LocalControlForegroundService.updateNotification(appCtx, count, srv.baseUrl)
        }
        server = srv
        LocalControlForegroundService.start(appCtx)
        return srv
    }

    @Synchronized
    fun stopAll(context: Context) {
        val srv = server ?: return
        server = null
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "XIcolab::LocalDirectKeepalive").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = LocalRuntimeHost.currentServer()?.baseUrl ?: "http://127.0.0.1:8765"
        val notif = buildNotification(LocalRuntimeHost.currentActiveCount(), url)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        super.onDestroy()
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
        val subtitle = if (activeSessions > 0) {
            "本地直连运行中 · $activeSessions 台活跃实例（心跳与令牌续签保活中）"
        } else {
            "本地直连引擎待命中 · $url"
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
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val openIntent = Intent(context, MainActivity::class.java)
            val pi = PendingIntent.getActivity(context, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val subtitle = if (activeSessions > 0) {
                "本地直连运行中 · $activeSessions 台活跃实例（心跳与令牌续签保活中）"
            } else {
                "本地直连引擎待命中 · $url"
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
