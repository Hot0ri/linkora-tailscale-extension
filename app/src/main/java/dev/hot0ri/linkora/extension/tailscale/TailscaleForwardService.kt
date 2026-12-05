package dev.hot0ri.linkora.extension.tailscale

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
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

class TailscaleForwardService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                thread(name = "tailscale-stop") {
                    try { TsnetBridge.stop() } catch (_: Exception) { }
                    TailscaleState.update(this, "disconnected", hostname = "", url = "", message = "Stopped")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_CONNECT, ACTION_EXPOSE -> {
                val expose = intent.action == ACTION_EXPOSE
                startForegroundCompat(if (expose) "Exposing project over Tailscale" else "Connecting to Tailscale")
                TailscaleState.update(this, if (expose) "exposing" else "connecting", message = "")
                thread(name = "tailscale-tsnet") { runTsnet(expose) }
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    private fun runTsnet(expose: Boolean) {
        val state = TailscaleState.snapshot(this)
        try {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hot0ri:tailscale-forward")
                .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
            if (expose && (state.projectName.isBlank() || state.localPort !in 1..65535)) {
                throw IllegalStateException(
                    "No Linkora project supplied. Open Tailscale from a Linkora project or choose a manual project."
                )
            }
            val authKey = TailscaleState.authKey(this)
            val stateDirFile = File(filesDir, "tsnet")
            val hasNodeState = stateDirFile.listFiles()?.any { it.length() > 0 } == true
            if (authKey.isBlank() && !hasNodeState) {
                throw IllegalStateException("No saved Tailscale auth key. Paste a tskey-auth key in the extension screen, then Connect.")
            }
            val stateDir = File(filesDir, "tsnet").apply { mkdirs() }.absolutePath
            val result = TsnetBridge.start(
                authKey = authKey,
                hostname = state.deviceHostname,
                stateDir = stateDir,
                localPort = if (expose) state.localPort else 0,
            )
            TailscaleState.update(
                this,
                status = if (expose) "exposed" else result.status.ifBlank { "connected" },
                hostname = result.hostname,
                url = result.url,
                message = result.message,
            )
            startForegroundCompat(
                when {
                    result.url.isNotBlank() -> "Exposed at ${result.url}"
                    result.hostname.isNotBlank() -> "Connected as ${result.hostname}"
                    else -> "Tailscale connected"
                }
            )
        } catch (e: Exception) {
            Log.e("tailscale-extension", "tsnet failed", e)
            wakeLock?.let { if (it.isHeld) it.release() }
            TailscaleState.update(this, "error", message = e.message ?: e.javaClass.simpleName)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startForegroundCompat(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Tailscale extension", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, TailscaleActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TailscaleForwardService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Linkora Tailscale Extension")
            .setContentText(text)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_CONNECT = "dev.hot0ri.linkora.extension.tailscale.CONNECT"
        const val ACTION_EXPOSE = "dev.hot0ri.linkora.extension.tailscale.EXPOSE"
        const val ACTION_STOP = "dev.hot0ri.linkora.extension.tailscale.STOP"
        private const val CHANNEL_ID = "tailscale_extension"
        private const val NOTIFICATION_ID = 4201

        fun start(context: Context, action: String) {
            val intent = Intent(context, TailscaleForwardService::class.java).setAction(action)
            if (action == ACTION_STOP) context.startService(intent)
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
