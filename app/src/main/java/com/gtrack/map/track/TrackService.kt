package com.gtrack.map.track

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.gtrack.map.db.Db
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 轨迹记录前台服务：GPS 1s 更新 + 2m 最小距离过滤，逐点写库。
 * UI 侧通过查询 DB 刷新折线（MVP 轮询，后续换 Flow）。
 */
class TrackService : Service(), LocationListener {

    companion object {
        const val ACTION_START = "com.gtrack.map.track.START"
        const val ACTION_STOP = "com.gtrack.map.track.STOP"
        const val EXTRA_TRACK_ID = "track_id"
        const val CHANNEL_ID = "gtrack_track"
        const val NOTIF_ID = 42

        @Volatile var recordingTrackId: Long? = null
        @Volatile var recordingStartedAt: Long = 0L
        @Volatile var currentDistanceM: Double = 0.0

        /** UI 派发 START 前同步标记，避免 startService 异步导致按钮态错乱 */
        fun markStarting(id: Long) {
            recordingTrackId = id
            recordingStartedAt = System.currentTimeMillis()
            currentDistanceM = 0.0
        }

        fun haversine(a: Location, b: Location): Double = a.distanceTo(b).toDouble()
    }

    private var locationManager: LocationManager? = null
    private var trackId: Long = -1
    private var lastLoc: Location? = null
    private var distanceM = 0.0
    /** 精度门槛（米）：差于该值的点不入库；0=关闭。开始录制时读取，录制中不变。 */
    private var accGateM = 0

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "轨迹记录", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopRecording(); return Service.START_NOT_STICKY }
            else -> {
                trackId = intent?.getLongExtra(EXTRA_TRACK_ID, -1L) ?: -1L
                if (trackId < 0) { stopSelf(); return Service.START_NOT_STICKY }
                startRecording()
            }
        }
        return START_STICKY
    }

    private fun startRecording() {
        lastLoc = null
        distanceM = 0.0
        accGateM = getSharedPreferences("gtrack_settings", MODE_PRIVATE)
            .getInt("track_acc_gate_m", 0)
        startForeground(NOTIF_ID, buildNotification("轨迹记录中"))
        recordingTrackId = trackId
        recordingStartedAt = System.currentTimeMillis()
        currentDistanceM = 0.0
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        try {
            locationManager?.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 500L, 0f, this)
        } catch (_: SecurityException) { stopSelf() }
    }

    private fun stopRecording() {
        locationManager?.removeUpdates(this)
        locationManager = null
        if (trackId > 0) Db.endTrack(trackId, distanceM)
        recordingTrackId = null
        recordingStartedAt = 0L
        currentDistanceM = 0.0
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recordingTrackId != null) Db.endTrack(trackId, distanceM)
        recordingTrackId = null
        super.onDestroy()
    }

    override fun onLocationChanged(loc: Location) {
        // 精度门槛：差于阈值的野点直接不入库（不影响跳点门的基准点）
        if (accGateM > 0 && loc.hasAccuracy() && loc.accuracy > accGateM) return
        val prev = lastLoc
        if (prev != null) {
            val jump = haversine(prev, loc)
            // 跳点门：隐含速度超过 30 m/s 的野点直接丢弃，避免轨迹乱甩
            val dtSec = (loc.time - prev.time).coerceAtLeast(1L) / 1000.0
            if (jump / dtSec > 30.0) return
            if (jump < 2.0) return
            distanceM += jump
        }
        currentDistanceM = distanceM
        lastLoc = loc
        // Do not discard a sample because of poor accuracy; persist its acc value for review.
        Db.addTrackPoint(trackId, loc.latitude, loc.longitude,
            if (loc.hasAltitude()) loc.altitude else null,
            if (loc.hasSpeed()) loc.speed else null,
            if (loc.hasAccuracy()) loc.accuracy else null)
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(
            "轨迹记录中 · ${(distanceM / 1000 * 10).roundToInt() / 10.0} km"))
    }

    override fun onProviderDisabled(provider: String) {}
    override fun onProviderEnabled(provider: String) {}
    @Deprecated("deprecated in API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Gtrack")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()

    override fun onBind(intent: Intent?): IBinder? = null
}
