package com.gtrack.map.map

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import org.maplibre.android.location.engine.LocationEngine
import org.maplibre.android.location.engine.LocationEngineCallback
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.engine.LocationEngineResult

/**
 * 民用高精度定位引擎（单一数据源）。
 *
 * 只用 GNSS 芯片（GPS/北斗/Galileo/GLONASS 由芯片层融合，Android 上统一走 GPS_PROVIDER）。
 * MapLibre 默认引擎会同时开网络定位（WiFi/基站，国内系统性偏移 10~50m）并允许它覆盖 GPS，
 * 导致定位球和纯 GPS 记录的轨迹互相错开。这里网络定位只在 GPS 静默超过 8 秒时兜底
 * （室内、刚出户外等场景）。
 *
 * 定位球、GPS 状态条、轨迹线尾全部订阅同一个实例，保证画面上的“我”和线头永远同源。
 */
class GpsFirstLocationEngine(context: Context) : LocationEngine {

    companion object {
        /** GPS 静默超过这个时长才放行网络定位兜底 */
        private const val GPS_GRACE_MS = 8_000L
    }

    private val appContext = context.applicationContext
    private val manager: LocationManager? =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val subscriptions =
        HashMap<LocationEngineCallback<LocationEngineResult>, SystemListener>()

    @Volatile private var lastGpsAt = 0L
    @Volatile private var lastFix: Location? = null

    private inner class SystemListener(
        private val callback: LocationEngineCallback<LocationEngineResult>,
    ) : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (location.provider == LocationManager.GPS_PROVIDER) {
                lastGpsAt = System.currentTimeMillis()
            } else if (System.currentTimeMillis() - lastGpsAt < GPS_GRACE_MS) {
                return // GPS 在线：丢弃网络定位，保持单一 GNSS 源
            }
            lastFix = location
            callback.onSuccess(LocationEngineResult.create(location))
        }

        override fun onProviderDisabled(provider: String) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    @SuppressLint("MissingPermission")
    override fun requestLocationUpdates(
        request: LocationEngineRequest,
        callback: LocationEngineCallback<LocationEngineResult>,
        looper: Looper?,
    ) {
        val lm = manager ?: run {
            callback.onFailure(Exception("LocationManager unavailable"))
            return
        }
        val listener = SystemListener(callback)
        subscriptions[callback] = listener
        try {
            lm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                request.interval, request.displacement, listener, looper,
            )
            if (lm.allProviders.contains(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    request.interval, request.displacement, listener, looper,
                )
            }
        } catch (security: SecurityException) {
            subscriptions.remove(callback)
            throw security
        } catch (_: IllegalArgumentException) {
            // 个别设备/模拟器没有网络定位 provider：GPS 单路继续
        }
    }

    @SuppressLint("MissingPermission")
    override fun requestLocationUpdates(
        request: LocationEngineRequest,
        pendingIntent: PendingIntent,
    ) {
        try {
            manager?.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                request.interval, request.displacement, pendingIntent,
            )
        } catch (_: SecurityException) {
        } catch (_: IllegalArgumentException) {
        }
    }

    @SuppressLint("MissingPermission")
    override fun getLastLocation(
        callback: LocationEngineCallback<LocationEngineResult>,
    ) {
        val lm = manager ?: run {
            callback.onFailure(Exception("LocationManager unavailable"))
            return
        }
        val best = lastFix
            ?: runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
            ?: runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
        if (best != null) {
            callback.onSuccess(LocationEngineResult.create(best))
        } else {
            callback.onFailure(Exception("Last location unavailable"))
        }
    }

    override fun removeLocationUpdates(
        callback: LocationEngineCallback<LocationEngineResult>,
    ) {
        val listener = subscriptions.remove(callback) ?: return
        try {
            manager?.removeUpdates(listener)
        } catch (_: SecurityException) {
        }
    }

    override fun removeLocationUpdates(pendingIntent: PendingIntent) {
        try {
            manager?.removeUpdates(pendingIntent)
        } catch (_: SecurityException) {
        }
    }
}
