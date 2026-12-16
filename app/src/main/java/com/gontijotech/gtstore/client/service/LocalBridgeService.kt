package com.gontijotech.gtstore.client.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.gontijotech.gtstore.client.GTStoreFileLogger
import com.gontijotech.gtstore.client.server.LocalBridgeServer
import com.gontijotech.gtstore.client.ui.MainActivity

class LocalBridgeService : Service() {

    private var server: LocalBridgeServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    companion object {
        const val CHANNEL_ID = "gtstore_bridge_service_channel"
        const val NOTIFICATION_ID = 8080
        private const val SOCKET_READ_TIMEOUT_MS = 30_000
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        ensureForeground("Iniciando ponte local...")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground("Iniciando ponte local...")
        try {
            if (server == null) {
                server = LocalBridgeServer(applicationContext, 8080)
            }
            if (server?.isAlive != true) {
                server?.start(SOCKET_READ_TIMEOUT_MS, false)
            }
            isRunning = server?.isAlive == true
            if (isRunning) {
                acquireLocks()
                GTStoreFileLogger.log(applicationContext, "GTStore-Service", "Servidor local ativo na porta 8080")
                updateNotification("Servidor ativo na porta 8080")
            } else {
                releaseLocks()
                GTStoreFileLogger.log(applicationContext, "GTStore-Service", "ERROR: Servidor não permaneceu ativo na porta 8080")
                updateNotification("Servidor local inativo")
            }
        } catch (e: Exception) {
            isRunning = false
            releaseLocks()
            runCatching { server?.stop() }
            server = null
            GTStoreFileLogger.log(applicationContext, "GTStore-Service", "ERROR: Falha ao iniciar servidor: ${e.message}")
            updateNotification("Falha ao iniciar servidor: ${e.message}")
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        releaseLocks()
        runCatching { server?.stop() }
        server = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureForeground(contentText: String) {
        runCatching {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(contentText),
                fgsType
            )
        }
    }

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            runCatching {
                val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null) {
                    wakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "GTSTORE:LocalBridgeWakeLock"
                    ).apply {
                        setReferenceCounted(false)
                        acquire(WAKE_LOCK_TIMEOUT_MS)
                    }
                }
            }
        }
        if (wifiLock?.isHeld != true) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wm != null) {
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = wm.createWifiLock(mode, "GTSTORE:LocalBridgeWifiLock").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "GTSTORE Ponte Local",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Canal de execução do servidor local de injeção DPI"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GTSTORE Ponte Local")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(contentText: String) {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(contentText))
        }
    }
}
