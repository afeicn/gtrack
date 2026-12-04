package com.gtrack.map.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.gtrack.map.MainActivity
import com.gtrack.map.R
import com.gtrack.map.auth.Auth
import com.gtrack.map.auth.Session
import com.gtrack.map.databinding.ActivityTrackBinding
import com.gtrack.map.db.Db
import com.gtrack.map.track.TrackService
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Two-stage route flow: this page owns the explicit slide confirmation for start and stop. */
class TrackActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTrackBinding
    private var session: Session? = null
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var trackSource: GeoJsonSource? = null
    private var gpsEngine: com.gtrack.map.map.GpsFirstLocationEngine? = null
    private var engineCallback:
        org.maplibre.android.location.engine.LocationEngineCallback<
            org.maplibre.android.location.engine.LocationEngineResult>? = null
    private var gnssCallback: android.location.GnssStatus.Callback? = null
    @Volatile private var satellitesUsed = 0
    private var lastLocation: Location? = null
    private var closedSummary = false
    private var stopConfirming = false
    private var trackedStartAt = 0L
    private var stoppedTrackId: Long? = null
    private val handler = Handler(Looper.getMainLooper())

    private val refreshPage = object : Runnable {
        override fun run() {
            updateStats()
            updateGpsStatus(lastLocation)
            redrawPageTrack()
            if (TrackService.recordingTrackId != null) handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        session = Auth.currentUser(this)
        if (session == null) {
            finish()
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityTrackBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val density = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(binding.trackRoot) { _, insets ->
            val status = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            (binding.trackHeader.layoutParams as FrameLayout.LayoutParams).topMargin =
                (8 * density).toInt() + status.top
            binding.trackHeader.requestLayout()
            (binding.trackRecordBar.layoutParams as FrameLayout.LayoutParams).topMargin =
                (64 * density).toInt() + status.top
            binding.trackRecordBar.requestLayout()
            (binding.btnLocateFloat.layoutParams as FrameLayout.LayoutParams).bottomMargin =
                (120 * density).toInt() + nav.bottom
            binding.btnLocateFloat.requestLayout()
            (binding.btnStopFloat.layoutParams as FrameLayout.LayoutParams).bottomMargin =
                (40 * density).toInt() + nav.bottom
            binding.btnStopFloat.requestLayout()
            (binding.trackDock.layoutParams as FrameLayout.LayoutParams).bottomMargin =
                resources.getDimension(R.dimen.dock_bottom_margin).toInt() + nav.bottom
            binding.trackDock.requestLayout()
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (stopConfirming) {
                    stopConfirming = false
                    showCurrentMode()
                } else {
                    returnToMain()
                }
            }
        })
        binding.btnTrackBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.btnTrackDone.setOnClickListener {
            // 轨迹结束态：直达「我的数据 · 轨迹」列表
            startActivity(Intent(this, DataActivity::class.java)
                .putExtra(DataActivity.EXTRA_TAB, "tracks"))
            finish()
        }
        binding.slideTrackAction.setOnSlideConfirmedListener {
            if (TrackService.recordingTrackId == null) startRecording() else stopRecording()
        }
        binding.btnStopFloat.setOnClickListener {
            stopConfirming = true
            showCurrentMode()
        }
        binding.tvStopCancel.setOnClickListener {
            stopConfirming = false
            showCurrentMode()
        }
        binding.btnLocateFloat.setOnClickListener {
            val target = lastLocation?.let { LatLng(it.latitude, it.longitude) }
            if (target != null) {
                map?.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 16.0), 400)
            } else {
                binding.root.showGtrackMessage("尚未取得位置")
            }
        }
        binding.trackRecentRow.setOnClickListener {
            startActivity(Intent(this, DataActivity::class.java))
        }

        mapView = binding.trackMapView
        mapView?.onCreate(savedInstanceState)
        mapView?.getMapAsync { readyMap ->
            map = readyMap
            readyMap.setStyle(MainActivity.OSM_STYLE) { style ->
                val source = GeoJsonSource(
                    "trackpage_line",
                    Feature.fromGeometry(LineString.fromLngLats(emptyList())),
                )
                style.addSource(source)
                style.addLayer(
                    LineLayer("trackpage_line_layer", "trackpage_line").withProperties(
                        PropertyFactory.lineColor("#C64037"),
                        PropertyFactory.lineWidth(4.5f),
                    ),
                )
                trackSource = source
                setupLocationLayer(style)
                redrawPageTrack()
                centerOnCurrentTrack()
            }
        }

        showCurrentMode()
        renderRecentPoint()
        startLocationUpdates()
        handler.post(refreshPage)
    }

    override fun onStart() {
        super.onStart()
        mapView?.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
        startLocationUpdates()
        showCurrentMode()
        handler.removeCallbacks(refreshPage)
        handler.post(refreshPage)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshPage)
        stopLocationUpdates()
        mapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        mapView?.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView?.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView?.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopLocationUpdates()
        mapView?.onDestroy()
        super.onDestroy()
    }

    private fun gpsEngine(): com.gtrack.map.map.GpsFirstLocationEngine =
        gpsEngine ?: com.gtrack.map.map.GpsFirstLocationEngine(this).also { gpsEngine = it }

    private fun setupLocationLayer(style: Style) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        val m = map ?: return
        m.locationComponent.apply {
            activateLocationComponent(
                LocationComponentActivationOptions.builder(this@TrackActivity, style)
                    .locationEngine(gpsEngine())
                    .useDefaultLocationEngine(false)
                    .locationComponentOptions(
                        LocationComponentOptions.builder(this@TrackActivity)
                            .foregroundDrawable(R.drawable.puck)
                            .elevation(2f)
                            .accuracyColor(0x336DB342.toInt())
                            .accuracyAlpha(0.4f)
                            .bearingDrawable(R.drawable.ic_bearing)
                            .build(),
                    )
                    .build(),
            )
            isLocationComponentEnabled = true
        }
    }

    private fun showCurrentMode() {
        if (closedSummary) return
        val trackId = TrackService.recordingTrackId
        if (trackId == null) {
            stopConfirming = false
            trackedStartAt = 0L
            binding.trackInfoCard.visibility = View.VISIBLE
            binding.trackRecordBar.visibility = View.GONE
            binding.btnLocateFloat.visibility = View.GONE
            binding.trackDock.visibility = View.VISIBLE
            binding.trackGpsMini.visibility = View.VISIBLE
            binding.slideTrackAction.visibility = View.VISIBLE
            binding.slideTrackAction.isEnabled = true
            binding.slideTrackAction.setAction(SlideConfirmView.Action.START)
            binding.btnStopFloat.visibility = View.GONE
            binding.tvStopCancel.visibility = View.GONE
            binding.btnTrackDone.visibility = View.GONE
            binding.trackInfoTitle.text = "准备开始记录"
            binding.trackInfoMessage.text = "滑动下方控件后开始采集位置，里程和时长会保存在本机。"
            binding.trackDistance.text = "0.00 km"
            binding.trackDuration.text = "00:00:00"
            renderRecentPoint()
            return
        }

        stoppedTrackId = null
        trackedStartAt = Db.activeTrack(session!!.userId)?.startAt ?: TrackService.recordingStartedAt
        // 录制中：隐藏卡片与底栏，只留顶部半透条 + 悬浮停止/定位；确认停止时才弹出滑动面板
        binding.trackInfoCard.visibility = View.GONE
        binding.trackRecordBar.visibility = View.VISIBLE
        binding.btnLocateFloat.visibility = if (stopConfirming) View.GONE else View.VISIBLE
        binding.btnStopFloat.visibility = if (stopConfirming) View.GONE else View.VISIBLE
        binding.btnTrackDone.visibility = View.GONE
        binding.trackDock.visibility = if (stopConfirming) View.VISIBLE else View.GONE
        binding.trackGpsMini.visibility = View.GONE
        binding.trackRecentRow.visibility = View.GONE
        binding.tvStopCancel.visibility = if (stopConfirming) View.VISIBLE else View.GONE
        binding.slideTrackAction.visibility = if (stopConfirming) View.VISIBLE else View.GONE
        binding.slideTrackAction.isEnabled = true
        binding.slideTrackAction.setAction(SlideConfirmView.Action.STOP)
        updateStats()
    }

    private fun returnToMain() {
        if (TrackService.recordingTrackId != null) {
            MainActivity.pendingTrackBackNotice = true
        }
        finish()
    }

    private fun renderRecentPoint() {
        val uid = session?.userId ?: return
        val point = Db.pointsOf(uid).lastOrNull() ?: return
        binding.trackRecentText.text = "最近记录：%s · %s · 共 %d 个".format(
            point.title,
            SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(point.createdAt)),
            Db.pointCount(uid),
        )
        binding.trackRecentRow.visibility = View.VISIBLE
    }

    private fun startRecording() {
        val uid = session?.userId ?: return
        if (TrackService.recordingTrackId != null) {
            showCurrentMode()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            binding.root.showGtrackMessage("需要定位权限才能开始轨迹")
            return
        }

        val title = "轨迹 " + SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date())
        val id = Db.startTrack(uid, title)
        TrackService.markStarting(id)
        Intent(this, TrackService::class.java).also {
            it.action = TrackService.ACTION_START
            it.putExtra(TrackService.EXTRA_TRACK_ID, id)
        }.let { startService(it) }
        trackedStartAt = TrackService.recordingStartedAt
        showCurrentMode()
        handler.removeCallbacks(refreshPage)
        handler.post(refreshPage)
    }

    private fun stopRecording() {
        val trackId = TrackService.recordingTrackId ?: return
        binding.slideTrackAction.isEnabled = false
        val startedAt = Db.activeTrack(session!!.userId)?.startAt ?: TrackService.recordingStartedAt
        startService(Intent(this, TrackService::class.java).apply { action = TrackService.ACTION_STOP })

        val deadline = System.currentTimeMillis() + 3000L
        val waitForClose = object : Runnable {
            override fun run() {
                if (Db.isTrackClosed(trackId)) {
                    showClosedSummary(trackId, startedAt)
                } else if (System.currentTimeMillis() < deadline) {
                    handler.postDelayed(this, 100L)
                } else {
                    binding.slideTrackAction.isEnabled = true
                    showCurrentMode()
                    binding.root.showGtrackMessage("停止尚未完成，请再试一次")
                }
            }
        }
        handler.post(waitForClose)
    }

    private fun showClosedSummary(trackId: Long, startedAt: Long) {
        if (closedSummary) return
        closedSummary = true
        stopConfirming = false
        stoppedTrackId = trackId
        trackedStartAt = startedAt
        binding.trackRecordBar.visibility = View.GONE
        binding.btnLocateFloat.visibility = View.GONE
        binding.btnStopFloat.visibility = View.GONE
        binding.tvStopCancel.visibility = View.GONE
        binding.trackInfoCard.visibility = View.VISIBLE
        binding.trackDock.visibility = View.VISIBLE
        binding.trackGpsMini.visibility = View.VISIBLE
        binding.slideTrackAction.visibility = View.GONE
        binding.btnTrackDone.visibility = View.VISIBLE
        renderRecentPoint()
        binding.trackInfoTitle.text = "轨迹已保存"
        binding.trackInfoMessage.text = if (Db.isTrackClosed(trackId)) {
            "本次轨迹已闭合并保存在本机。"
        } else {
            "轨迹停止完成。"
        }
        binding.trackDistance.text = "%.2f km".format(Db.trackDistanceM(trackId) / 1000.0)
        binding.trackDuration.text = formatDuration(System.currentTimeMillis() - startedAt)
        redrawPageTrack()
    }

    private fun updateStats() {
        if (closedSummary) return
        if (TrackService.recordingTrackId == null) {
            binding.trackDistance.text = "0.00 km"
            binding.trackDuration.text = "00:00:00"
            return
        }
        binding.trackDistance.text = "%.2f km".format(TrackService.currentDistanceM / 1000.0)
        binding.trackDuration.text = formatDuration(System.currentTimeMillis() - trackedStartAt)
        binding.recordBarDist.text = "%.2f km".format(TrackService.currentDistanceM / 1000.0)
        binding.recordBarTime.text = formatDuration(System.currentTimeMillis() - trackedStartAt)
    }

    private fun formatDuration(millis: Long): String {
        val hours = TimeUnit.MILLISECONDS.toHours(millis)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(millis) % 60
        val seconds = TimeUnit.MILLISECONDS.toSeconds(millis) % 60
        return "%02d:%02d:%02d".format(hours, minutes, seconds)
    }

    private fun redrawPageTrack() {
        val source = trackSource ?: return
        val uid = session?.userId ?: return
        val track = Db.activeTrack(uid) ?: Db.latestTrack(uid)
        val points = track?.let { Db.trackPoints(it.id) }.orEmpty()
            .map { Point.fromLngLat(it.second, it.first) }
            .toMutableList()
        // 录制中：把折线实时接到最新定位点，线尾始终跟着定位球走
        if (TrackService.recordingTrackId != null && points.isNotEmpty()) {
            lastLocation?.takeIf { System.currentTimeMillis() - it.time <= 5_000L }?.let {
                val last = points.last()
                if (last.longitude() != it.longitude || last.latitude() != it.latitude) {
                    points.add(Point.fromLngLat(it.longitude, it.latitude))
                }
            }
        }
        if (points.size >= 2) {
            source.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(points)))
        } else if (points.size == 1) {
            source.setGeoJson(Feature.fromGeometry(Point.fromLngLat(points[0].longitude(), points[0].latitude())))
        }
    }

    private fun centerOnCurrentTrack() {
        val m = map ?: return
        val uid = session?.userId ?: return
        val track = Db.activeTrack(uid) ?: Db.latestTrack(uid)
        val coordinates = track?.let { Db.trackPoints(it.id) }.orEmpty()
        if (coordinates.size >= 2) {
            val points = coordinates.map { LatLng(it.first, it.second) }
            val bounds = LatLngBounds.Builder().includes(points).build()
            val density = resources.displayMetrics.density
            m.animateCamera(
                CameraUpdateFactory.newLatLngBounds(
                    bounds,
                    (32 * density).toInt(),
                    (260 * density).toInt(),
                    (32 * density).toInt(),
                    (280 * density).toInt(),
                ),
                500,
            )
        } else {
            val target = lastLocation?.let { LatLng(it.latitude, it.longitude) }
            if (target != null) m.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 15.0), 350)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (engineCallback != null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            updateGpsStatus(null)
            return
        }
        // 与定位球同一个引擎实例：线尾、状态条、绿点全部同源，不再互相错开
        val callback = object :
            org.maplibre.android.location.engine.LocationEngineCallback<
                org.maplibre.android.location.engine.LocationEngineResult> {
            override fun onSuccess(result: org.maplibre.android.location.engine.LocationEngineResult) {
                result.lastLocation?.let { loc ->
                    lastLocation = loc
                    updateGpsStatus(loc)
                }
            }
            override fun onFailure(error: Exception) = Unit
        }
        engineCallback = callback
        try {
            gpsEngine().requestLocationUpdates(
                org.maplibre.android.location.engine.LocationEngineRequest
                    .Builder(500L)
                    .setPriority(org.maplibre.android.location.engine.LocationEngineRequest
                        .PRIORITY_HIGH_ACCURACY)
                    .build(),
                callback, android.os.Looper.getMainLooper(),
            )
            registerGnssCount()
            gpsEngine().getLastLocation(callback)
        } catch (_: SecurityException) {
            engineCallback = null
        }
    }

    /** 参与定位的卫星数（多星座），显示在 GPS 状态条上。 */
    private fun registerGnssCount() {
        if (gnssCallback != null) return
        val lm = getSystemService(LOCATION_SERVICE) as? LocationManager ?: return
        val callback = object : android.location.GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: android.location.GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) {
                    if (status.usedInFix(i)) used++
                }
                satellitesUsed = used
            }
        }
        gnssCallback = callback
        try {
            lm.registerGnssStatusCallback(callback, handler)
        } catch (_: SecurityException) {
            gnssCallback = null
        }
    }

    private fun stopLocationUpdates() {
        val callback = engineCallback ?: return
        try {
            gpsEngine?.removeLocationUpdates(callback)
        } catch (_: SecurityException) {
        }
        engineCallback = null
        gnssCallback?.let { cb ->
            try { (getSystemService(LOCATION_SERVICE) as? LocationManager)?.unregisterGnssStatusCallback(cb) }
            catch (_: Exception) {}
        }
        gnssCallback = null
    }

    private fun updateGpsStatus(location: Location?) {
        val accuracy = location
            ?.takeIf { it.hasAccuracy() && System.currentTimeMillis() - it.time <= 20_000L }
            ?.accuracy
        val label: String
        val dot: Int
        val color: Int
        when {
            accuracy == null -> {
                label = "GPS 信号待更新"
                dot = R.drawable.dot_muted
                color = R.color.muted
            }
            accuracy <= 10f -> {
                label = "GPS 精度良好 · ±%.0f m".format(accuracy)
                dot = R.drawable.dot_green
                color = R.color.green_bright
            }
            accuracy <= 30f -> {
                label = "GPS 精度一般 · ±%.0f m".format(accuracy)
                dot = R.drawable.dot_amber
                color = R.color.amber
            }
            else -> {
                label = "GPS 精度较弱 · ±%.0f m".format(accuracy)
                dot = R.drawable.dot_record
                color = R.color.record
            }
        }
        val satSuffix = if (satellitesUsed > 0) " · ${satellitesUsed}星" else ""
        binding.trackGpsText.text = label + satSuffix
        binding.trackGpsText.setTextColor(ContextCompat.getColor(this, color))
        binding.trackGpsDot.setBackgroundResource(dot)

        val miniLabel = when {
            accuracy == null -> "GPS 信号待更新"
            accuracy <= 10f -> "GPS 精度良好 · 可采集"
            accuracy <= 30f -> "GPS 精度一般 · 可采集"
            else -> "GPS 精度较弱"
        }
        val miniTextColor = when {
            accuracy == null -> R.color.muted
            accuracy <= 10f -> R.color.ink
            accuracy <= 30f -> R.color.ink_soft
            else -> R.color.record
        }
        val miniBackground = when {
            accuracy == null -> R.drawable.bg_gps_mini_neutral
            accuracy <= 10f -> R.drawable.bg_gps_mini
            accuracy <= 30f -> R.drawable.bg_gps_mini_amber
            else -> R.drawable.bg_gps_mini_record
        }
        binding.trackGpsMiniText.text = miniLabel
        binding.trackGpsMiniText.setTextColor(ContextCompat.getColor(this, miniTextColor))
        binding.trackGpsMiniDot.setBackgroundResource(dot)
        binding.trackGpsMiniAcc.text = accuracy?.let { "±%.0f m".format(it) } ?: "±— m"
        binding.trackGpsMiniAcc.setTextColor(ContextCompat.getColor(this, miniTextColor))
        binding.trackGpsMini.setBackgroundResource(miniBackground)
        binding.recordBarAcc.text = accuracy?.let { "±%.0f m".format(it) } ?: "±— m"
    }
}
