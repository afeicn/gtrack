package com.gtrack.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.gtrack.map.auth.Auth
import com.gtrack.map.auth.Session
import com.gtrack.map.databinding.ActivityMainBinding
import com.gtrack.map.db.Db
import com.gtrack.map.track.TrackService
import com.gtrack.map.ui.AuthActivity
import com.gtrack.map.ui.PointSheetFragment
import com.gtrack.map.ui.SettingsActivity
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.plugins.annotation.SymbolManager
import org.maplibre.android.plugins.annotation.SymbolOptions
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity(), PointSheetFragment.OnSave {

    private lateinit var binding: ActivityMainBinding
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var symbolManager: SymbolManager? = null
    private var trackSource: GeoJsonSource? = null
    private var session: Session? = null

    private val prefs by lazy { getSharedPreferences("gtrack_settings", MODE_PRIVATE) }
    private val poll = Handler(Looper.getMainLooper())
    private var locationManager: LocationListener? = null

    companion object {
        const val OSM_STYLE = "asset://styles/dark_forest.json"
        const val EMPTY_STYLE = """{"version":8,"sources":{},"layers":[]}"""
        const val REQ_LOC = 100
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)

        val s = Auth.currentUser(this)
        if (s == null) {
            startActivity(Intent(this, AuthActivity::class.java))
            finish(); return
        }
        session = s
        // 进程被杀后遗留的未闭合轨迹：启动时自动收尾
        Db.activeTrack(s.userId)?.let {
            if (TrackService.recordingTrackId == null) Db.endTrack(it.id, Db.trackDistanceM(it.id))
        }

        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 手势导航条/状态栏适配：底部卡、右下控制列、顶部条随系统栏上提
        val density = resources.displayMetrics.density
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val status = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            (binding.header.layoutParams as android.widget.FrameLayout.LayoutParams)
                .topMargin = (8 * density).toInt() + status.top
            binding.header.requestLayout()
            (binding.recordBar.layoutParams as android.widget.FrameLayout.LayoutParams)
                .topMargin = (4 * density).toInt() + status.top
            binding.recordBar.requestLayout()
            (binding.recordCard.layoutParams as android.widget.FrameLayout.LayoutParams)
                .topMargin = (64 * density).toInt() + status.top
            binding.recordCard.requestLayout()
            (binding.controlCol.layoutParams as android.widget.FrameLayout.LayoutParams)
                .bottomMargin = (172 * density).toInt() + nav.bottom
            binding.controlCol.requestLayout()
            (binding.dock.layoutParams as android.widget.FrameLayout.LayoutParams)
                .bottomMargin = (12 * density).toInt() + nav.bottom
            binding.dock.requestLayout()
            insets
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
        }

        mapView = binding.mapView
        mapView?.onCreate(savedInstanceState)
        mapView!!.getMapAsync { readyMap ->
            map = readyMap
            applyBasemap(readyMap)
        }

        binding.btnLocate.setOnClickListener { centerOnDeviceLocation() }
        binding.btnLayers.setOnClickListener { toggleBasemap() }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnPoint.setOnClickListener {
            val target = map?.cameraPosition?.target ?: lastKnownLatLng()
            if (target == null) {
                Toast.makeText(this, "尚未取得位置，请先定位", Toast.LENGTH_SHORT).show()
            } else openPointSheet(target)
        }
        binding.btnTrack.setOnClickListener { startTrack() }
        binding.btnStop.setOnClickListener { stopTrack() }

        updateRecordingUi()
        startGpsMonitor()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOC && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            startGpsMonitor()
            centerOnDeviceLocation()
            map?.style?.let { setupLocationLayer(it) }
        }
    }

    override fun onResume() {
        super.onResume(); mapView?.onResume()
        // 设置页可能改过底图/key
        map?.let { applyBasemap(it) }
        refreshRecentRow()
    }

    // ---------- 底图 ----------
    private var basemap: String
        get() = prefs.getString("basemap", "osm") ?: "osm"
        set(v) { prefs.edit().putString("basemap", v).apply() }

    private fun toggleBasemap() {
        if (basemap == "osm" && tdtKey().isEmpty()) {
            Toast.makeText(this, "请先在设置中配置天地图密钥", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        basemap = if (basemap == "osm") "tdt" else "osm"
        map?.let { applyBasemap(it) }
        Toast.makeText(this,
            if (basemap == "tdt") "已切换：天地图影像" else "已切换：OSM 矢量",
            Toast.LENGTH_SHORT).show()
    }

    private fun applyBasemap(m: MapLibreMap) {
        if (basemap == "osm") {
            m.setStyle(Style.Builder().fromUri(OSM_STYLE)) { onStyle(it) }
        } else {
            m.setStyle(Style.Builder().fromJson(EMPTY_STYLE)) { style ->
                addTdtLayers(style)
                onStyle(style)
            }
        }
    }

    private fun tdtKey() = prefs.getString("tdt_key", "") ?: ""

    private fun addTdtLayers(style: Style) {
        val key = tdtKey()
        if (key.isEmpty()) return
        fun url(layer: String) =
            "https://t0.tianditu.gov.cn/${layer}_w/wmts?SERVICE=WMTS&REQUEST=GetTile" +
            "&VERSION=1.0.0&LAYER=$layer&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles" +
            "&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}&tk=$key"
        listOf("img", "cia").forEach { layer ->
            style.addSource(RasterSource("tdt_$layer",
                TileSet("1.0.0", url(layer)).apply { minZoom = 1f; maxZoom = 18f }))
            style.addLayer(RasterLayer("tdt_${layer}_l", "tdt_$layer"))
        }
    }

    // ---------- 样式装载后：点/轨迹重绘 ----------
    private fun onStyle(style: Style) {
        val m = map ?: return
        setupLocationLayer(style)
        Log.d("GTRACK", "style loaded, basemap=$basemap")
        symbolManager = SymbolManager(mapView!!, m, style, null, null).apply {
            iconAllowOverlap = true; textAllowOverlap = true
        }
        m.addOnMapLongClickListener { latLng -> openPointSheet(latLng); true }

        var src = style.getSourceAs<GeoJsonSource>("trackline")
        if (src == null) {
            src = GeoJsonSource("trackline",
                Feature.fromGeometry(LineString.fromLngLats(emptyList())))
            style.addSource(src)
            style.addLayer(LineLayer("trackline_l", "trackline").withProperties(
                PropertyFactory.lineColor("#C64037"),
                PropertyFactory.lineWidth(3.5f)))
        }
        trackSource = src

        redrawPoints()
        redrawTrack()
        centerOnDeviceLocation()
    }

    private fun redrawPoints() {
        val sm = symbolManager ?: return
        val uid = session?.userId ?: return
        sm.deleteAll()
        Db.pointsOf(uid).forEach { p ->
            sm.create(SymbolOptions()
                .withLatLng(LatLng(p.lat, p.lng))
                .withTextField(p.title)
                .withTextOffset(arrayOf(0f, -1.5f)))
        }
    }

    private fun redrawTrack() {
        val uid = session?.userId ?: return
        val track = Db.activeTrack(uid) ?: return
        val pts = Db.trackPoints(track.id).map { Point.fromLngLat(it.second, it.first) }
        trackSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(pts)))
    }

    // ---------- 打点 ----------
    private fun openPointSheet(latLng: LatLng) {
        PointSheetFragment.of(latLng).show(supportFragmentManager, "point")
    }

    override fun onSavePoint(latLng: LatLng, title: String, note: String) {
        val uid = session?.userId ?: return
        Db.insertPoint(uid, title, note, latLng.latitude, latLng.longitude)
        symbolManager?.create(SymbolOptions()
            .withLatLng(latLng)
            .withTextField(title)
            .withTextOffset(arrayOf(0f, -1.5f)))
        binding.root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        Toast.makeText(this, "已保存「$title」", Toast.LENGTH_SHORT).show()
        refreshRecentRow()
    }

    private fun refreshRecentRow() {
        val uid = session?.userId ?: return
        val pts = Db.pointsOf(uid)
        if (pts.isEmpty()) { binding.recentRow.visibility = View.GONE; return }
        val p = pts.last()
        binding.recentText.text = "最近记录：%s · %s · 共 %d 个"
            .format(p.title,
                SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(p.createdAt)),
                Db.pointCount(uid))
        binding.recentRow.visibility = View.VISIBLE
    }

    // ---------- 轨迹 ----------
    private fun startTrack() {
        val uid = session?.userId ?: return
        if (TrackService.recordingTrackId != null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "需要定位权限", Toast.LENGTH_SHORT).show(); return
        }
        val title = "轨迹 " + SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date())
        val id = Db.startTrack(uid, title)
        TrackService.markStarting(id)
        Intent(this, TrackService::class.java).also {
            it.action = TrackService.ACTION_START
            it.putExtra(TrackService.EXTRA_TRACK_ID, id)
        }.let { startService(it) }
        updateRecordingUi()
    }

    private fun stopTrack() {
        if (TrackService.recordingTrackId == null) return
        Intent(this, TrackService::class.java).also {
            it.action = TrackService.ACTION_STOP
        }.let { startService(it) }
        updateRecordingUi()
    }

    /** 录制态：红色顶栏 + 数据卡 + 停止按钮；空闲态：双主操作。 */
    private fun updateRecordingUi() {
        val recording = TrackService.recordingTrackId != null
        binding.recordBar.visibility = if (recording) View.VISIBLE else View.GONE
        binding.recordCard.visibility = if (recording) View.VISIBLE else View.GONE
        binding.actionRow.visibility = if (recording) View.GONE else View.VISIBLE
        binding.btnStop.visibility = if (recording) View.VISIBLE else View.GONE
        binding.gpsMini.setBackgroundResource(
            if (recording) R.drawable.bg_gps_mini_record else R.drawable.bg_gps_mini)
        binding.gpsMiniDot.setBackgroundResource(
            if (recording) R.drawable.dot_record else R.drawable.dot_green)
        if (recording) binding.gpsMiniText.text = "轨迹记录中 · GPS 稳定"

        poll.removeCallbacksAndMessages(null)
        if (recording) {
            poll.postDelayed(object : Runnable {
                override fun run() {
                    if (TrackService.recordingTrackId == null) { updateRecordingUi(); return }
                    redrawTrack()
                    updateStats()
                    poll.postDelayed(this, 1000)
                }
            }, 500)
        } else {
            redrawTrack()
        }
    }

    private fun updateStats() {
        val km = TrackService.currentDistanceM / 1000.0
        binding.statDist.text = "%.2f km".format(km)
        val elapsed = System.currentTimeMillis() - TrackService.recordingStartedAt
        val h = TimeUnit.MILLISECONDS.toHours(elapsed)
        val m = TimeUnit.MILLISECONDS.toMinutes(elapsed) % 60
        val s = TimeUnit.MILLISECONDS.toSeconds(elapsed) % 60
        binding.statTime.text = "%02d:%02d:%02d".format(h, m, s)
    }

    // ---------- 定位与 GPS 状态 ----------
    private var lastKnown: Location? = null

    private fun setupLocationLayer(style: Style) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        val m = map ?: return
        m.locationComponent.apply {
            activateLocationComponent(
                LocationComponentActivationOptions.builder(this@MainActivity, style)
                    .useDefaultLocationEngine(true)
                    .locationComponentOptions(
                        LocationComponentOptions.builder(this@MainActivity)
                            .foregroundDrawable(R.drawable.puck)
                            .elevation(2f)
                            .accuracyColor(0x336DB342.toInt())
                            .accuracyAlpha(0.4f)
                            .build(),
                    )
                    .build(),
            )
            isLocationComponentEnabled = true
        }
    }

    private fun lastKnownLatLng(): LatLng? =
        lastKnown?.let { LatLng(it.latitude, it.longitude) }

    @SuppressLint("MissingPermission")
    private fun startGpsMonitor() {
        if (locationManager != null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                lastKnown = loc
                val acc = if (loc.hasAccuracy()) "±%.0f m".format(loc.accuracy) else "±— m"
                binding.gpsPillText.text = "GPS $acc"
                binding.gpsMiniAcc.text = acc
                if (TrackService.recordingTrackId == null) {
                    binding.gpsMiniText.text =
                        if (loc.accuracy <= 30) "GPS 精度良好 · 可采集" else "GPS 精度较弱"
                }
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("deprecated in API 29")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        locationManager = listener
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 0f, listener)
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, listener)
            lastKnown = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (_: SecurityException) {}
    }

    private fun centerOnDeviceLocation() {
        val m = map ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
            return
        }
        val loc = lastKnown ?: return
        m.animateCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder()
                .target(LatLng(loc.latitude, loc.longitude)).zoom(15.0).build()), 700, null)
    }

    // ---------- 生命周期 ----------
    override fun onStart() { super.onStart(); mapView?.onStart() }
    override fun onPause() { super.onPause(); mapView?.onPause() }
    override fun onStop() { super.onStop(); mapView?.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView?.onLowMemory() }
    override fun onDestroy() {
        poll.removeCallbacksAndMessages(null)
        (locationManager as? LocationListener)?.let { l ->
            try { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(l) }
            catch (_: Exception) {}
        }
        super.onDestroy(); mapView?.onDestroy()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); mapView?.onSaveInstanceState(outState)
    }
}
