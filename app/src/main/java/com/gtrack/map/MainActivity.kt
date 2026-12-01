package com.gtrack.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.gtrack.map.auth.Auth
import com.gtrack.map.auth.Session
import com.gtrack.map.databinding.ActivityMainBinding
import com.gtrack.map.db.Db
import com.gtrack.map.track.TrackService
import com.gtrack.map.ui.AuthActivity
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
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

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var symbolManager: SymbolManager? = null
    private var trackSource: GeoJsonSource? = null
    private var session: Session? = null

    private val prefs by lazy { getSharedPreferences("gtrack_settings", MODE_PRIVATE) }
    private val poll = Handler(Looper.getMainLooper())

    companion object {
        const val OSM_STYLE = "https://tiles.openfreemap.org/styles/liberty"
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

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.tvUser.text = "用户：${s.username}"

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

        binding.fabLocate.setOnClickListener { centerOnDeviceLocation() }
        binding.btnBasemap.setOnClickListener { toggleBasemap() }
        binding.btnKey.setOnClickListener { promptTdtKey() }
        binding.btnTrack.setOnClickListener { toggleTrack() }
        binding.btnLogout.setOnClickListener {
            Auth.logout(this); finish();
            startActivity(Intent(this, AuthActivity::class.java))
        }
        updateTrackButton()
    }

    // ---------- 底图 ----------
    private var basemap: String
        get() = prefs.getString("basemap", "osm") ?: "osm"
        set(v) { prefs.edit().putString("basemap", v).apply() }

    private fun toggleBasemap() {
        if (basemap == "osm" && tdtKey().isEmpty()) {
            Toast.makeText(this, "先输入天地图 key 才能切换天地图影像", Toast.LENGTH_SHORT).show()
            return
        }
        basemap = if (basemap == "osm") "tdt" else "osm"
        map?.let { applyBasemap(it) }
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

    private fun promptTdtKey() {
        val et = EditText(this).apply {
            hint = "天地图 key（浏览器端 key 即可）"
            setText(tdtKey())
        }
        AlertDialog.Builder(this).setTitle("天地图 key")
            .setView(et)
            .setPositiveButton("保存") { _, _ ->
                prefs.edit().putString("tdt_key", et.text.toString().trim()).apply()
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
                if (basemap == "tdt") map?.let { applyBasemap(it) }
            }
            .setNegativeButton("取消", null).show()
    }

    // ---------- 样式装载后：点/轨迹重绘 ----------
    private fun onStyle(style: Style) {
        val m = map ?: return
        Log.d("GTRACK", "style loaded, basemap=$basemap")
        symbolManager = SymbolManager(mapView!!, m, style, null, null).apply {
            iconAllowOverlap = true; textAllowOverlap = true
        }
        m.addOnMapLongClickListener { latLng -> promptAndAddPoint(latLng); true }

        var src = style.getSourceAs<GeoJsonSource>("trackline")
        if (src == null) {
            src = GeoJsonSource("trackline",
                Feature.fromGeometry(LineString.fromLngLats(emptyList())))
            style.addSource(src)
            style.addLayer(LineLayer("trackline_l", "trackline").withProperties(
                PropertyFactory.lineColor("#2E7D32"),
                PropertyFactory.lineWidth(3f)))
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
    @SuppressLint("InflateParams")
    private fun promptAndAddPoint(latLng: LatLng) {
        val uid = session?.userId ?: return
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val etTitle = EditText(this).apply { hint = "标题" }
        val etNote = EditText(this).apply { hint = "备注" }
        layout.addView(etTitle); layout.addView(etNote)
        AlertDialog.Builder(this).setTitle("新增点位").setView(layout)
            .setPositiveButton("保存") { _, _ ->
                val title = etTitle.text.toString().ifEmpty { "未命名" }
                Db.insertPoint(uid, title, etNote.text.toString(),
                    latLng.latitude, latLng.longitude)
                symbolManager?.create(SymbolOptions()
                    .withLatLng(latLng)
                    .withTextField(title)
                    .withTextOffset(arrayOf(0f, -1.5f)))
                binding.coordPanel.text =
                    "已打点 %.6f, %.6f（共 %d 个）\n长按继续打点"
                        .format(latLng.latitude, latLng.longitude, Db.pointCount(uid))
            }
            .setNegativeButton("取消", null).show()
    }

    // ---------- 轨迹 ----------
    private fun toggleTrack() {
        val uid = session?.userId ?: return
        if (TrackService.recordingTrackId != null) {
            Intent(this, TrackService::class.java).also {
                it.action = TrackService.ACTION_STOP
            }.let { startService(it) }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "需要定位权限", Toast.LENGTH_SHORT).show(); return
            }
            val title = "轨迹 " + SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(Date())
            val id = Db.startTrack(uid, title)
            TrackService.markStarting(id)
            Intent(this, TrackService::class.java).also {
                it.action = TrackService.ACTION_START
                it.putExtra(TrackService.EXTRA_TRACK_ID, id)
            }.let { startService(it) }
        }
        updateTrackButton()
    }

    private fun updateTrackButton() {
        val recording = TrackService.recordingTrackId != null
        binding.btnTrack.text = if (recording) "停止轨迹" else "开始轨迹"
        poll.removeCallbacksAndMessages(null)
        if (recording) {
            poll.postDelayed(object : Runnable {
                override fun run() {
                    if (TrackService.recordingTrackId == null) { updateTrackButton(); return }
                    redrawTrack()
                    poll.postDelayed(this, 2000)
                }
            }, 2000)
        }
    }

    // ---------- 定位 ----------
    private fun centerOnDeviceLocation() {
        val m = map ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        try {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (loc != null) {
                m.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(loc.latitude, loc.longitude)).zoom(15.0).build()
            }
        } catch (_: SecurityException) {}
    }

    // ---------- 生命周期 ----------
    override fun onStart() { super.onStart(); mapView?.onStart() }
    override fun onResume() { super.onResume(); mapView?.onResume() }
    override fun onPause() { super.onPause(); mapView?.onPause() }
    override fun onStop() { super.onStop(); mapView?.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView?.onLowMemory() }
    override fun onDestroy() { poll.removeCallbacksAndMessages(null); super.onDestroy(); mapView?.onDestroy() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); mapView?.onSaveInstanceState(outState)
    }
}
