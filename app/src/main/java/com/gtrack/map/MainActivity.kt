package com.gtrack.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.location.GnssStatus
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.gtrack.map.auth.Auth
import com.gtrack.map.auth.Session
import com.gtrack.map.databinding.ActivityMainBinding
import com.gtrack.map.databinding.SheetLayersBinding
import com.gtrack.map.databinding.SheetPointDetailBinding
import com.gtrack.map.databinding.SheetTrackDetailBinding
import com.gtrack.map.db.Db
import com.gtrack.map.export.ExportShare
import com.gtrack.map.export.MapSnapshotExporter
import com.gtrack.map.search.PlaceSearchResult
import com.gtrack.map.search.TiandituSearchClient
import com.gtrack.map.track.TrackService
import com.gtrack.map.ui.AuthActivity
import com.gtrack.map.ui.DataActivity
import com.gtrack.map.ui.PointDetailSheet
import com.gtrack.map.ui.PointSheetFragment
import com.gtrack.map.ui.SettingsActivity
import com.gtrack.map.ui.TrackDetailSheet
import com.gtrack.map.export.CsvExporter
import com.gtrack.map.export.GpxExporter
import com.gtrack.map.export.KmlExporter
import com.gtrack.map.map.GpsFirstLocationEngine
import com.gtrack.map.ui.showGtrackDialog
import com.gtrack.map.ui.showGtrackMessage
import com.gtrack.map.ui.setGtrackSurface
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.plugins.annotation.SymbolManager
import org.maplibre.android.plugins.annotation.SymbolOptions
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterDemSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.text.SimpleDateFormat
import java.net.HttpURLConnection
import java.net.URL
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity(), PointSheetFragment.OnSave,
    PointDetailSheet.Listener, TrackDetailSheet.Listener, com.gtrack.map.ui.ViewerBackHost {

    private data class GpsQualityUi(
        val label: String,
        val dot: Int,
        val background: Int,
        val textColor: Int,
    )

    private lateinit var binding: ActivityMainBinding
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var layerSheetDialog: BottomSheetDialog? = null
    private var layerSheetBinding: SheetLayersBinding? = null
    private var symbolManager: SymbolManager? = null
    private var trackEndsManager: SymbolManager? = null
    private var trackSource: GeoJsonSource? = null
    private var searchHighlightSource: GeoJsonSource? = null
    private var currentSearchResult: PlaceSearchResult? = null
    private var searchExpanded = false
    private var session: Session? = null

    private val prefs by lazy { getSharedPreferences("gtrack_settings", MODE_PRIVATE) }
    private val poll = Handler(Looper.getMainLooper())
    private val gpsQualityHandler = Handler(Looper.getMainLooper())
    private val mapFeedbackHandler = Handler(Looper.getMainLooper())
    private var mapLoadWatchdog: Runnable? = null
    private var gpsEngine: GpsFirstLocationEngine? = null
    private var gpsMonitorCallback:
        org.maplibre.android.location.engine.LocationEngineCallback<
            org.maplibre.android.location.engine.LocationEngineResult>? = null
    private var gnssCallback: GnssStatus.Callback? = null
    @Volatile private var satellitesUsed = 0
    private var lastGpsQualityUi: GpsQualityUi? = null

    private val gpsQualityRefresh = object : Runnable {
        override fun run() {
            updateGpsQuality(lastKnown)
            gpsQualityHandler.postDelayed(this, 5_000L)
        }
    }

    companion object {
        const val OSM_STYLE = "asset://styles/dark_forest.json"
        const val EMPTY_STYLE = """{"version":8,"glyphs":"https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf","sources":{},"layers":[]}"""
        const val REQ_LOC = 100
        private const val REQ_SETTINGS = 101
        private const val REQ_DATA = 102
        @Volatile var pendingTrackBackNotice = false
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
                .topMargin = (126 * density).toInt() + status.top
            binding.recordCard.requestLayout()
            (binding.mapStatus.layoutParams as android.widget.FrameLayout.LayoutParams)
                .topMargin = (80 * density).toInt() + status.top
            binding.mapStatus.requestLayout()
            (binding.btnCompass.layoutParams as android.widget.FrameLayout.LayoutParams)
                .topMargin = (76 * density).toInt() + status.top
            binding.btnCompass.requestLayout()
            (binding.dock.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams)
                .bottomMargin = (resources.getDimension(R.dimen.dock_bottom_margin)).toInt() + nav.bottom
            binding.dock.requestLayout()
            val pad = (20 * density).toInt()
            binding.viewerCard.setPadding(pad, pad, pad, pad + nav.bottom)
            insets
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
        }

        mapView = binding.mapView
        mapView?.onCreate(savedInstanceState)
        mapView?.addOnDidFinishLoadingMapListener { clearMapLoadingFeedback() }
        mapView?.addOnDidFinishRenderingMapListener { fullyRendered ->
            if (fullyRendered) clearMapLoadingFeedback()
        }
        mapView?.addOnDidFailLoadingMapListener { _ ->
            showMapLoadingFeedback("底图暂不可用 · 点位仍会本机保存")
        }
        mapView!!.getMapAsync { readyMap ->
            map = readyMap
            readyMap.addOnCameraMoveListener { updateCompass(readyMap.cameraPosition.bearing) }
            updateCompass(readyMap.cameraPosition.bearing)
            applyBasemap(readyMap)
        }

        binding.btnLocate.setOnClickListener { centerOnDeviceLocation() }
        binding.btnCompass.setOnClickListener { resetMapOrientation() }
        binding.btnSearch.setOnClickListener {
            if (searchExpanded) submitPlaceSearch() else showPlaceSearch()
        }
        binding.etHeaderSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitPlaceSearch()
                true
            } else false
        }
        binding.btnLayers.setOnClickListener { showLayerSheet() }
        binding.btnSettings.setOnClickListener {
            openSettings()
        }
        binding.btnSettingsRecording.setOnClickListener {
            openSettings()
        }
        binding.recordBar.setOnClickListener { openTrackPage() }
        binding.recentRow.setOnClickListener { openDataPage() }
        binding.btnTrackOverview.setOnClickListener { showTrackOverview() }
        binding.btnMapRetry.setOnClickListener { map?.let { applyBasemap(it) } }
        binding.btnPoint.setOnClickListener {
            val target = map?.cameraPosition?.target ?: lastKnownLatLng()
            if (target == null) {
                binding.root.showGtrackMessage("尚未取得位置，请先定位")
            } else openPointSheet(screenToWgs(target))
        }
        binding.btnTrack.setOnClickListener { openTrackPage() }
        binding.btnStop.setOnClickListener { openTrackPage() }

        updateRecordingUi()
        startGpsMonitor()
        gpsQualityHandler.post(gpsQualityRefresh)

        // 从「我的数据」列表进入：在新地图页展示轨迹/点位/分组全览，系统返回直接回列表
        val viewTrackId = intent.getLongExtra(DataActivity.EXTRA_TRACK_ID, -1L)
        val viewPointId = intent.getLongExtra(DataActivity.EXTRA_POINT_ID, -1L)
        val viewFitIds = intent.getLongArrayExtra(DataActivity.EXTRA_FIT_IDS)
        if (viewTrackId > 0 || viewPointId > 0 || viewFitIds != null) {
            viewerMode = true
            binding.root.post {
                if (isFinishing || isDestroyed) return@post
                when {
                    viewTrackId > 0 -> showTrackDetail(viewTrackId)
                    viewPointId > 0 -> showPointDetail(viewPointId)
                    else -> fitPoints(viewFitIds ?: LongArray(0))
                }
            }
        }
    }

    /** 列表→地图查看模式：返回键一步回列表。 */
    private var viewerMode = false

    override val viewerWantsBack: Boolean get() = viewerMode

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (ExportShare.onRequestPermissionsResult(this, requestCode, grantResults)) return
        if (requestCode == REQ_LOC && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            startGpsMonitor()
            centerOnDeviceLocation()
            map?.style?.let { setupLocationLayer(it) }
        }
    }

    override fun onResume() {
        super.onResume(); mapView?.onResume()
        updateGpsQuality(lastKnown)
        updateRecordingUi()
        // 设置页可能改过底图/key
        map?.let { applyBasemap(it) }
        layerSheetBinding?.let(::renderLayerSheet)
        refreshRecentRow()
        if (pendingTrackBackNotice && TrackService.recordingTrackId != null) {
            pendingTrackBackNotice = false
            binding.root.post {
                if (!isFinishing) binding.root.showGtrackMessage("录制继续，可从红色顶栏返回轨迹页")
            }
        }
    }

    // ---------- 底图 ----------
    private var basemap: String
        get() = prefs.getString("basemap", "osm") ?: "osm"
        set(v) { prefs.edit().putString("basemap", v).apply() }

    private val ciaEnabled: Boolean
        get() = prefs.getBoolean("cia_on", true)

    private val hillshadeEnabled: Boolean
        get() = prefs.getBoolean("hillshade", basemap != "tdt")

    private fun showLayerSheet() {
        val sheet = SheetLayersBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_Gtrack_PointSheet)
        layerSheetBinding = sheet
        layerSheetDialog = dialog
        dialog.setContentView(sheet.root)

        sheet.btnLayerSheetClose.setOnClickListener { dialog.dismiss() }
        sheet.cardBasemapOsm.setOnClickListener { chooseBasemap("osm", sheet) }
        sheet.cardBasemapTdt.setOnClickListener { chooseBasemap("tdt", sheet) }
        sheet.cardBasemapTerrain.setOnClickListener { chooseBasemap("ter", sheet) }
        sheet.cardBasemapVec.setOnClickListener { chooseBasemap("vec", sheet) }
        sheet.cardBasemapCustom.setOnClickListener { chooseBasemap("custom", sheet) }
        sheet.cardBasemapAmap.setOnClickListener { chooseBasemap("amap", sheet) }
        sheet.cardBasemapGoogle.setOnClickListener { chooseBasemap("google", sheet) }
        sheet.cardBasemapArcgis.setOnClickListener { chooseBasemap("arcgis", sheet) }
        val originalBottomPadding = sheet.layerSheetRoot.paddingBottom
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(sheet.layerSheetScroll) { _, insets ->
            val navBottom = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.navigationBars(),
            ).bottom
            sheet.layerSheetRoot.setPadding(
                sheet.layerSheetRoot.paddingLeft,
                sheet.layerSheetRoot.paddingTop,
                sheet.layerSheetRoot.paddingRight,
                originalBottomPadding + navBottom,
            )
            insets
        }
        renderLayerSheet(sheet)

        dialog.setOnShowListener {
            dialog.window?.let { window ->
                WindowCompat.setDecorFitsSystemWindows(window, false)
                window.setDimAmount(0.16f)
            }
            dialog.behavior.apply {
                skipCollapsed = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dialog.setOnDismissListener {
            if (layerSheetDialog === dialog) {
                layerSheetDialog = null
                layerSheetBinding = null
            }
        }
        dialog.show()
    }

    private fun chooseBasemap(next: String, sheet: SheetLayersBinding) {
        if (next == "custom") {
            if (customUrl().isEmpty()) {
                binding.root.showGtrackMessage("请先在设置中配置自定义瓦片地址")
                startActivity(Intent(this, SettingsActivity::class.java))
                return
            }
        } else if (next !in setOf("osm", "amap", "google", "arcgis") && tdtKey().isEmpty()) {
            binding.root.showGtrackMessage("请先在设置中配置天地图密钥")
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        if (basemap != next) {
            basemap = next
            map?.let { applyBasemap(it) }
        }
        renderLayerSheet(sheet)
    }

    private fun renderLayerSheet(sheet: SheetLayersBinding) {
        val selected = basemap
        sheet.cardBasemapOsm.isSelected = selected == "osm"
        sheet.cardBasemapTdt.isSelected = selected == "tdt"
        sheet.cardBasemapTerrain.isSelected = selected == "ter"
        sheet.cardBasemapVec.isSelected = selected == "vec"
        sheet.cardBasemapCustom.isSelected = selected == "custom"
        sheet.cardBasemapAmap.isSelected = selected == "amap"
        sheet.cardBasemapGoogle.isSelected = selected == "google"
        sheet.cardBasemapArcgis.isSelected = selected == "arcgis"
        sheet.markBasemapOsm.visibility = if (selected == "osm") View.VISIBLE else View.GONE
        sheet.markBasemapTdt.visibility = if (selected == "tdt") View.VISIBLE else View.GONE
        sheet.markBasemapTerrain.visibility = if (selected == "ter") View.VISIBLE else View.GONE
        sheet.markBasemapVec.visibility = if (selected == "vec") View.VISIBLE else View.GONE
        sheet.markBasemapCustom.visibility = if (selected == "custom") View.VISIBLE else View.GONE
        sheet.markBasemapAmap.visibility = if (selected == "amap") View.VISIBLE else View.GONE
        sheet.markBasemapGoogle.visibility = if (selected == "google") View.VISIBLE else View.GONE
        sheet.markBasemapArcgis.visibility = if (selected == "arcgis") View.VISIBLE else View.GONE

        val hasTdtKey = tdtKey().isNotEmpty()
        val tdtAlpha = if (hasTdtKey) 1f else 0.48f
        sheet.cardBasemapTdt.alpha = tdtAlpha
        sheet.cardBasemapTerrain.alpha = tdtAlpha
        sheet.cardBasemapVec.alpha = tdtAlpha
        val hasCustom = customUrl().isNotEmpty()
        sheet.cardBasemapCustom.alpha = if (hasCustom) 1f else 0.48f
        sheet.tvCustomBasemapSummary.text = if (hasCustom) {
            val u = customUrl()
            if (u.length > 30) u.take(30) + "…" else u
        } else {
            "在设置中配置企业瓦片 XYZ 地址后可用"
        }

        sheet.switchCia.setOnCheckedChangeListener(null)
        sheet.switchCia.isChecked = ciaEnabled
        val ciaAvailable = selected == "amap" ||
            (selected in setOf("tdt", "ter", "vec") && hasTdtKey)
        sheet.switchCia.isEnabled = ciaAvailable
        sheet.switchCia.alpha = if (sheet.switchCia.isEnabled) 1f else 0.55f
        sheet.tvCiaSummary.text = when {
            selected == "amap" -> "高德路网注记（与高德影像配套）"
            selected == "osm" || selected == "custom" || selected == "google" || selected == "arcgis" ->
                "切换到天地图 / 高德底图后可用"
            !hasTdtKey -> "配置天地图密钥后可用"
            else -> "天地图中文注记"
        }
        sheet.switchCia.setOnCheckedChangeListener { _, enabled ->
            if (ciaEnabled == enabled) return@setOnCheckedChangeListener
            prefs.edit().putBoolean("cia_on", enabled).apply()
            if (basemap != "osm") map?.let { applyBasemap(it) }
        }

        sheet.switchHillshade.setOnCheckedChangeListener(null)
        sheet.switchHillshade.isChecked = hillshadeEnabled
        sheet.switchHillshade.setOnCheckedChangeListener { _, enabled ->
            if (hillshadeEnabled == enabled) return@setOnCheckedChangeListener
            prefs.edit().putBoolean("hillshade", enabled).apply()
            map?.let { applyBasemap(it) }
        }
    }

    private fun applyBasemap(m: MapLibreMap) {
        clearMapLoadingFeedback()
        startMapLoadingFeedbackWatchdog()
        if (basemap == "osm") {
            m.setMaxZoomPreference(22.0)
            m.setStyle(Style.Builder().fromUri(OSM_STYLE)) { onStyle(it) }
        } else if (basemap == "custom") {
            m.setMaxZoomPreference(21.0)
            m.setStyle(Style.Builder().fromJson(EMPTY_STYLE)) { style ->
                addCustomLayers(style)
                onStyle(style)
            }
        } else if (basemap in setOf("amap", "google", "arcgis")) {
            val maxZoom = when (basemap) {
                "google" -> 20.0
                else -> 19.0
            }
            m.setMaxZoomPreference(maxZoom)
            if (m.cameraPosition.zoom > maxZoom) {
                m.moveCamera(CameraUpdateFactory.zoomTo(maxZoom))
            }
            m.setStyle(Style.Builder().fromJson(EMPTY_STYLE)) { style ->
                addXyzLayers(style)
                onStyle(style)
            }
        } else {
            // 天地图地形晕渲内容到 z13；z14 起返回占位图。
            val maxZoom = when (basemap) {
                "ter" -> 13.0
                else -> 18.0
            }
            m.setMaxZoomPreference(maxZoom)
            if (m.cameraPosition.zoom > maxZoom) {
                m.moveCamera(CameraUpdateFactory.zoomTo(maxZoom))
            }
            m.setStyle(Style.Builder().fromJson(EMPTY_STYLE)) { style ->
                addTdtLayers(style)
                onStyle(style)
            }
        }
    }

    /**
     * 插入底图栅格层。切底图重载样式时，MapLibre 会先把定位球图层加回新样式、
     * 再回调我们加瓦片层——直接 addLayer 会把影像盖在定位球上面（绿点消失）。
     * 因此若定位图层已存在，把栅格插到它下面。
     */
    private fun addBasemapLayer(style: Style, layer: RasterLayer) {
        val anchor = locationStackAnchor(style)
        if (anchor != null) style.addLayerBelow(layer, anchor) else style.addLayer(layer)
    }

    /**
     * 定位图层栈的最底层 id（脉冲圈层，恒存在）。栈自下而上：
     * 脉冲圈 → 精度圈 → 阴影 → 背景 → 前景(puck) → 罗盘。
     * 所有业务图层插到它下面，保证精度圈和绿点永远浮在历史数据之上。
     */
    private fun locationStackAnchor(style: Style): String? {
        return style.getLayer(
            org.maplibre.android.location.LocationComponentConstants.PULSING_CIRCLE_LAYER)?.id
            ?: style.getLayer(
                org.maplibre.android.location.LocationComponentConstants.ACCURACY_LAYER)?.id
            ?: style.getLayer(
                org.maplibre.android.location.LocationComponentConstants.FOREGROUND_LAYER)?.id
    }

    /** 注记层压在影像/晕渲之上、定位球之下。 */
    private fun addAnnotationLayer(style: Style, layer: RasterLayer, baseLayerId: String) {
        when {
            style.getLayer("gtrack_hillshade") != null ->
                style.addLayerAbove(layer, "gtrack_hillshade")
            style.getLayer(baseLayerId) != null -> style.addLayerAbove(layer, baseLayerId)
            else -> style.addLayer(layer)
        }
    }

    private fun tdtKey() = prefs.getString("tdt_key", "") ?: ""

    private fun customUrl() = (prefs.getString("custom_xyz", "") ?: "").trim()

    private fun addCustomLayers(style: Style) {
        val url = customUrl()
        if (url.isEmpty()) return
        style.addSource(RasterSource("custom_img",
            TileSet("1.0.0", url).apply {
                minZoom = 1f
                maxZoom = 19f
                attribution = "自定义影像源"
            }, 256))
        addBasemapLayer(style, RasterLayer("custom_img_l", "custom_img"))
        Log.d("GTRACK", "custom raster layer installed: $url")
    }

    /** 免密钥 XYZ 影像底图：高德 / Google / ArcGIS。高德是火星坐标，叠加层走 GCJ 纠偏。 */
    private fun addXyzLayers(style: Style) {
        val (id, url, srcMaxZoom) = when (basemap) {
            "amap" -> Triple("amap_sat",
                "https://webst01.is.autonavi.com/appmaptile?style=6&x={x}&y={y}&z={z}", 18f)
            "google" -> Triple("google_sat",
                "https://mt1.google.com/vt?lyrs=s&x={x}&y={y}&z={z}", 20f)
            else -> Triple("arcgis_sat",
                "https://server.arcgisonline.com/arcgis/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}", 19f)
        }
        style.addSource(RasterSource(id,
            TileSet("1.0.0", url).apply {
                minZoom = 1f
                maxZoom = srcMaxZoom
            }, 256))
        addBasemapLayer(style, RasterLayer("${id}_l", id))
        Log.d("GTRACK", "XYZ raster layer installed: $basemap")

        addHillshadeLayer(style, aboveLayerId = "${id}_l")

        if (basemap == "amap" && ciaEnabled) {
            style.addSource(RasterSource("amap_annot",
                TileSet("1.0.0",
                    "https://webst01.is.autonavi.com/appmaptile?style=8&x={x}&y={y}&z={z}").apply {
                    minZoom = 1f
                    maxZoom = 18f
                }, 256))
            addAnnotationLayer(style, RasterLayer("amap_annot_l", "amap_annot"), "${id}_l")
            Log.d("GTRACK", "amap annotation layer installed")
        }
    }

    private fun addTdtLayers(style: Style) {
        val key = tdtKey()
        if (key.isEmpty()) return
        val baseLayer = when (basemap) {
            "ter" -> "ter"
            "vec" -> "vec"
            else -> "img"
        }
        val annLayer = when (baseLayer) {
            "ter" -> "cta"
            "vec" -> "cva"
            else -> "cia"
        }
        val baseMaxZoom = if (baseLayer == "ter") 13f else 18f
        style.addSource(RasterSource("tdt_$baseLayer",
            TileSet("1.0.0", tdtTileUrl(baseLayer, key)).apply {
                minZoom = 1f
                maxZoom = baseMaxZoom
            }))
        val baseLayerId = "tdt_${baseLayer}_l"
        addBasemapLayer(style, RasterLayer(baseLayerId, "tdt_$baseLayer"))
        Log.d("GTRACK", "TDT raster layer installed: $baseLayer")

        addHillshadeLayer(style, aboveLayerId = baseLayerId)

        if (ciaEnabled) {
            style.addSource(RasterSource("tdt_$annLayer",
                TileSet("1.0.0", tdtTileUrl(annLayer, key)).apply { minZoom = 1f; maxZoom = baseMaxZoom }))
            addAnnotationLayer(style, RasterLayer("tdt_${annLayer}_l", "tdt_$annLayer"), baseLayerId)
            Log.d("GTRACK", "TDT raster layer installed: $annLayer")
        }
    }

    private fun addHillshadeLayer(style: Style, aboveLayerId: String? = null) {
        if (!hillshadeEnabled || style.getSource("gtrack_hillshade_dem") != null) return

        val tiles = TileSet(
            "1.0.0",
            "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png",
        ).apply {
            minZoom = 0f
            maxZoom = 15f
            encoding = "terrarium"
            attribution = "Elevation data by Open Elevation / Mapzen"
        }
        style.addSource(RasterDemSource("gtrack_hillshade_dem", tiles, 256))

        val hillshade = HillshadeLayer("gtrack_hillshade", "gtrack_hillshade_dem").withProperties(
            PropertyFactory.hillshadeIlluminationDirection(315f),
            PropertyFactory.hillshadeIlluminationAnchor("map"),
            PropertyFactory.hillshadeExaggeration(0.48f),
            PropertyFactory.hillshadeAccentColor("rgba(18, 25, 21, 0.34)"),
            PropertyFactory.hillshadeShadowColor("rgba(16, 23, 20, 0.32)"),
            PropertyFactory.hillshadeHighlightColor("rgba(255, 247, 222, 0.35)"),
        )
        if (aboveLayerId != null && style.getLayer(aboveLayerId) != null) {
            style.addLayerAbove(hillshade, aboveLayerId)
        } else {
            // 深色矢量样式首层是背景色；插在其后、所有道路和注记之前。
            style.addLayerAt(hillshade, 1.coerceAtMost(style.getLayers().size))
        }
    }

    private fun tdtTileUrl(layer: String, key: String, z: String = "{z}", y: String = "{y}", x: String = "{x}"): String {
        val endpointLayer = "${layer}_w"
        return "https://t0.tianditu.gov.cn/$endpointLayer/wmts?SERVICE=WMTS&REQUEST=GetTile" +
            "&VERSION=1.0.0&LAYER=$layer&STYLE=default&TILEMATRIXSET=w&FORMAT=tiles" +
            "&TILEMATRIX=$z&TILEROW=$y&TILECOL=$x&tk=$key"
    }

    // ---------- GCJ-02 纠偏（高德底图专用） ----------
    /** 高德影像瓦片是火星坐标（GCJ-02）；DB 里始终存 WGS84，渲染时按底图换算。 */
    private fun gcjOn() = basemap == "amap"

    private fun mapLatLng(lat: Double, lng: Double): LatLng =
        if (gcjOn()) { val g = wgs2gcj(lng, lat); LatLng(g[1], g[0]) } else LatLng(lat, lng)

    private fun mapPoint(lat: Double, lng: Double): org.maplibre.geojson.Point =
        if (gcjOn()) { val g = wgs2gcj(lng, lat); org.maplibre.geojson.Point.fromLngLat(g[0], g[1]) }
        else org.maplibre.geojson.Point.fromLngLat(lng, lat)

    /** 地图点击等拿到的屏幕坐标 → WGS84（存库前）。 */
    private fun screenToWgs(latLng: LatLng): LatLng {
        if (!gcjOn()) return latLng
        val g = gcj2wgs(latLng.longitude, latLng.latitude)
        return LatLng(g[1], g[0])
    }

    private fun gcjLocation(loc: Location): Location {
        if (!gcjOn()) return loc
        val g = wgs2gcj(loc.longitude, loc.latitude)
        return Location(loc).apply { latitude = g[1]; longitude = g[0] }
    }

    private fun outOfChina(lng: Double, lat: Double) =
        lng < 72.004 || lng > 137.834 || lat < 0.8293 || lat > 55.8271

    private fun gcjTransformLat(x: Double, y: Double): Double {
        var r = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y +
            0.2 * kotlin.math.sqrt(abs(x))
        r += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(8.0 * x * PI)) * 2.0 / 3.0
        r += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        r += (160.0 * sin(x / 12.0 * PI) + 320.0 * sin(x * PI / 30.0)) * 2.0 / 3.0
        return r
    }

    private fun gcjTransformLng(x: Double, y: Double): Double {
        var r = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y +
            0.1 * kotlin.math.sqrt(abs(x))
        r += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(8.0 * x * PI)) * 2.0 / 3.0
        r += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        r += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return r
    }

    /** WGS84 → GCJ-02，返回 [lng, lat]。 */
    private fun wgs2gcj(lng: Double, lat: Double): DoubleArray {
        if (outOfChina(lng, lat)) return doubleArrayOf(lng, lat)
        val a = 6378245.0
        val ee = 0.00669342162296594323
        var dLat = gcjTransformLat(lng - 105.0, lat - 35.0)
        var dLng = gcjTransformLng(lng - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - ee * magic * magic
        val sqrtMagic = kotlin.math.sqrt(magic)
        dLat = dLat * 180.0 / ((a * (1 - ee)) / (magic * sqrtMagic) * PI)
        dLng = dLng * 180.0 / (a / sqrtMagic * cos(radLat) * PI)
        return doubleArrayOf(lng + dLng, lat + dLat)
    }

    /** GCJ-02 → WGS84（迭代逼近），返回 [lng, lat]。 */
    private fun gcj2wgs(lng: Double, lat: Double): DoubleArray {
        if (outOfChina(lng, lat)) return doubleArrayOf(lng, lat)
        var wLng = lng
        var wLat = lat
        repeat(5) {
            val g = wgs2gcj(wLng, wLat)
            wLng += lng - g[0]
            wLat += lat - g[1]
        }
        return doubleArrayOf(wLng, wLat)
    }

    // ---------- 样式装载后：点/轨迹重绘 ----------
    private fun onStyle(style: Style) {
        val m = map ?: return
        if (basemap == "osm") addHillshadeLayer(style)
        setupLocationLayer(style)
        Log.d("GTRACK", "style loaded, basemap=$basemap")
        labelImageIds.clear()
        try {
            style.addImage("gtrack_pin", drawableToBitmap(R.drawable.map_pin, 120))
            style.addImage("gtrack_start", drawableToBitmap(R.drawable.map_start, 96))
            style.addImage("gtrack_end", drawableToBitmap(R.drawable.map_end, 96))
        } catch (e: Exception) {
            android.util.Log.e("GtrackIcons", "addImage failed", e)
        }
        // 历史数据（针/轨迹/高亮）全部压在定位图层之下：定位球永远最上层，
        // 旧数据再多也不遮挡“我现在在哪”。层序自下而上：影像 → 轨迹线 → 搜索高亮
        // → 针与起终点 → 定位球。定位层未创建时退回默认顶层。
        val locAnchor = locationStackAnchor(style)

        var src = style.getSourceAs<GeoJsonSource>("trackline")
        if (src == null) {
            src = GeoJsonSource("trackline",
                Feature.fromGeometry(LineString.fromLngLats(emptyList())))
            style.addSource(src)
            val tracklineLayer = LineLayer("trackline_l", "trackline").withProperties(
                PropertyFactory.lineColor("#C64037"),
                PropertyFactory.lineWidth(3.5f))
            if (locAnchor != null) style.addLayerBelow(tracklineLayer, locAnchor)
            else style.addLayer(tracklineLayer)
        }
        trackSource = src

        var highlight = style.getSourceAs<GeoJsonSource>("search-highlight")
        if (highlight == null) {
            highlight = GeoJsonSource("search-highlight", FeatureCollection.fromFeatures(emptyList()))
            style.addSource(highlight)
            val highlightLayer = CircleLayer("search-highlight-circle", "search-highlight").withProperties(
                PropertyFactory.circleRadius(11f),
                PropertyFactory.circleColor("#F2B137"),
                PropertyFactory.circleOpacity(0.94f),
                PropertyFactory.circleStrokeColor("#FFFEFA"),
                PropertyFactory.circleStrokeWidth(3f),
            )
            if (locAnchor != null) style.addLayerBelow(highlightLayer, locAnchor)
            else style.addLayer(highlightLayer)
        }
        searchHighlightSource = highlight
        currentSearchResult?.let(::setSearchHighlight)

        // SymbolManager 全生命周期只建一次：插件内部注册了 DidFinishLoadingStyle
        // 监听且永不注销，每次切底图新建一对 manager 会让旧 manager 把旧坐标系
        // （如 ArcGIS 期的 WGS84）数据重新塞回新样式——高德底图上表现为打点/起点
        // 标记重复出现且偏移一个 GCJ 量。插件会在样式重载时自行恢复自己的图层，
        // 下面 redrawPoints/redrawTrack 会用当前底图的坐标系重推一遍数据。
        if (symbolManager == null) {
            symbolManager = SymbolManager(mapView!!, m, style, locAnchor, null).apply {
                iconAllowOverlap = true; textAllowOverlap = true
            }
            trackEndsManager = SymbolManager(mapView!!, m, style, locAnchor, null).apply {
                iconAllowOverlap = true
            }
            m.addOnMapLongClickListener { latLng -> openPointSheet(screenToWgs(latLng)); true }
        }

        redrawPoints()
        redrawTrack()
        applyViewingTrack()
        Log.d("GTRACK", "layer z-order: " + style.layers.joinToString(" > ") { it.id })
        val activeTrack = session?.userId?.let(Db::activeTrack)
        val pendingCamera = pendingCameraAction
        this.pendingCameraAction = null
        if (activeTrack != null && Db.trackPoints(activeTrack.id).size > 1) {
            showTrackOverview()
        } else if (pendingCamera != null) {
            // setStyle 回调内立即 animateCamera 会被样式装载吞掉，延一拍
            binding.root.postDelayed({ if (!isFinishing) pendingCamera() }, 350)
        } else {
            centerOnDeviceLocation()
        }
    }

    private fun redrawPoints() {
        val sm = symbolManager ?: return
        val uid = session?.userId ?: return
        sm.deleteAll()
        val style = map?.style
        Db.pointsOf(uid).forEach { p ->
            sm.create(SymbolOptions()
                .withLatLng(mapLatLng(p.lat, p.lng))
                .withIconImage("gtrack_pin")
                .withIconSize(1.1f)
                .withIconAnchor("bottom"))
            val title = p.title?.takeIf { it.isNotBlank() } ?: return@forEach
            val imgId = style?.let { labelTextImage(it, title) } ?: return@forEach
            sm.create(SymbolOptions()
                .withLatLng(mapLatLng(p.lat, p.lng))
                .withIconImage(imgId)
                .withIconSize(1.0f)
                .withIconAnchor("top")
                .withIconOffset(arrayOf(0f, 2f)))
        }
    }

    /** 标题渲染成图片（不依赖 glyph 服务器，中文必显示）。按标题缓存 image id。 */
    private val labelImageIds = HashMap<String, String>()

    private fun labelTextImage(style: Style, title: String): String {
        labelImageIds[title]?.let { id -> if (style.getImage(id) != null) return id }
        val density = resources.displayMetrics.density
        val text = if (title.length > 14) title.take(14) + "…" else title
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12.5f * density
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val pad = (3 * density).toInt()
        val w = kotlin.math.ceil(paint.measureText(text)).toInt() + pad * 2
        val h = (textSizePx(paint) ).toInt() + pad * 2
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val x = pad.toFloat()
        val y = pad - paint.ascent()
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeJoin = android.graphics.Paint.Join.ROUND
        paint.strokeWidth = 3.2f * density
        paint.color = android.graphics.Color.parseColor("#FFFEFA")
        c.drawText(text, x, y, paint)
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = android.graphics.Color.parseColor("#173524")
        c.drawText(text, x, y, paint)
        val id = "lbl_" + kotlin.math.abs(title.hashCode())
        try {
            if (style.getImage(id) == null) style.addImage(id, bmp)
        } catch (_: Exception) { }
        labelImageIds[title] = id
        return id
    }

    private fun textSizePx(paint: android.graphics.Paint): Float =
        paint.descent() - paint.ascent()

    private fun drawableToBitmap(res: Int, size: Int): android.graphics.Bitmap {
        val d = ContextCompat.getDrawable(this, res)!!
        val out = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c0 = android.graphics.Canvas(out)
        d.setBounds(0, 0, size, size)
        d.draw(c0)
        return out
    }

    private fun redrawTrack() {
        val uid = session?.userId ?: return
        val track = Db.activeTrack(uid) ?: Db.latestTrack(uid)
        if (track == null) {
            trackSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(emptyList())))
            redrawTrackEnds()
            return
        }
        val pairs = Db.trackPoints(track.id)
        val pts = pairs.map { mapPoint(it.first, it.second) }
        trackSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(pts)))
        redrawTrackEnds(pairs)
    }

    /** 轨迹起点（绿圆）/终点（红方块）图标。不传 pts 时取当前展示的那条。 */
    private fun redrawTrackEnds(pts: List<Pair<Double, Double>>? = null) {
        val sm = trackEndsManager ?: return
        sm.deleteAll()
        val points = pts ?: run {
            val uid = session?.userId ?: return
            val viewing = viewingTrackId
            val trackId = viewing ?: (Db.activeTrack(uid) ?: Db.latestTrack(uid))?.id
            trackId?.let { Db.trackPoints(it) }
        } ?: return
        if (points.isEmpty()) return
        sm.create(SymbolOptions()
            .withLatLng(mapLatLng(points.first().first, points.first().second))
            .withIconImage("gtrack_start")
            .withIconSize(1.0f))
        if (points.size > 1) {
            sm.create(SymbolOptions()
                .withLatLng(mapLatLng(points.last().first, points.last().second))
                .withIconImage("gtrack_end")
                .withIconSize(1.0f))
        }
    }

    private fun showTrackOverview() {
        val uid = session?.userId ?: return
        val track = Db.activeTrack(uid) ?: Db.latestTrack(uid)
        val coordinates = track?.let { Db.trackPoints(it.id) }.orEmpty()
        val m = map ?: return
        if (coordinates.isEmpty()) {
            binding.root.showGtrackMessage("当前轨迹还没有可显示的点")
            return
        }
        val points = coordinates.map { mapLatLng(it.first, it.second) }
        val minLat = coordinates.minOf { it.first }
        val maxLat = coordinates.maxOf { it.first }
        val minLng = coordinates.minOf { it.second }
        val maxLng = coordinates.maxOf { it.second }
        if (points.size < 2 || (minLat == maxLat && minLng == maxLng)) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(points.last(), 15.0), 500)
            return
        }
        val bounds = LatLngBounds.Builder().includes(points).build()
        val density = resources.displayMetrics.density
        val topPaddingDp = if (TrackService.recordingTrackId != null) 320 else 178
        m.animateCamera(
            CameraUpdateFactory.newLatLngBounds(
                bounds,
                (32 * density).toInt(),
                (topPaddingDp * density).toInt(),
                (32 * density).toInt(),
                (300 * density).toInt(),
            ),
            600,
        )
    }

    private fun openTrackPage() {
        startActivity(Intent(this, com.gtrack.map.ui.TrackActivity::class.java))
    }

    private fun openSettings() {
        startActivityForResult(Intent(this, SettingsActivity::class.java), REQ_SETTINGS)
    }

    private fun showPlaceSearch() {
        if (tdtKey().isBlank()) {
            binding.root.showGtrackMessage("请先在设置里配置天地图密钥")
            return
        }
        searchExpanded = true
        binding.headerBrand.visibility = View.GONE
        binding.headerSpacer.visibility = View.GONE
        binding.gpsPill.visibility = View.GONE
        binding.etHeaderSearch.visibility = View.VISIBLE
        binding.etHeaderSearch.text.clear()
        binding.etHeaderSearch.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.showSoftInput(binding.etHeaderSearch, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onBackPressed() {
        android.util.Log.d("GtrackBack", "onBackPressed viewer=$viewerMode")
        if (viewerMode) {
            finish()
            return
        }
        if (searchExpanded) {
            collapsePlaceSearch()
            return
        }
        super.onBackPressed()
    }

    private fun collapsePlaceSearch() {
        if (!searchExpanded) return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(binding.etHeaderSearch.windowToken, 0)
        binding.etHeaderSearch.clearFocus()
        binding.etHeaderSearch.visibility = View.GONE
        binding.headerBrand.visibility = View.VISIBLE
        binding.headerSpacer.visibility = View.VISIBLE
        binding.gpsPill.visibility = View.VISIBLE
        searchExpanded = false
    }

    private fun submitPlaceSearch() {
        val keyword = binding.etHeaderSearch.text.toString().trim()
        if (keyword.isBlank()) {
            binding.root.showGtrackMessage("请输入地点名称")
            return
        }
        val key = tdtKey()
        if (key.isBlank()) {
            collapsePlaceSearch()
            binding.root.showGtrackMessage("请先在设置里配置天地图密钥")
            return
        }
        val mapBound = searchMapBound()
        binding.btnSearch.isEnabled = false
        val originalHint = binding.etHeaderSearch.hint
        binding.etHeaderSearch.hint = "正在搜索…"
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(binding.etHeaderSearch.windowToken, 0)
        Thread({
            try {
                val found = TiandituSearchClient.search(keyword, mapBound, key)
                runOnUiThread {
                    binding.btnSearch.isEnabled = true
                    binding.etHeaderSearch.hint = originalHint
                    if (found.isEmpty()) {
                        binding.root.showGtrackMessage("没有找到附近地点，试试更具体的名称")
                    } else {
                        collapsePlaceSearch()
                        showPlaceSearchResults(found)
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    binding.btnSearch.isEnabled = true
                    binding.etHeaderSearch.hint = originalHint
                    binding.root.showGtrackMessage("地点搜索失败，请检查网络后重试")
                }
            }
        }, "gtrack-place-search").start()
    }

    private fun showPlaceSearchResults(found: List<PlaceSearchResult>) {
        val density = resources.displayMetrics.density
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), 0, (20 * density).toInt(), (8 * density).toInt())
        }
        content.addView(TextView(this).apply {
            text = "找到 ${found.size} 个地点 · 点击名称查看"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.muted))
            textSize = 12f
            setPadding(0, 0, 0, (10 * density).toInt())
        })
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(rows)
        }
        content.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (360 * density).toInt(),
        ))
        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("附近地点")
            .setView(content)
            .setNegativeButton("关闭", null)
            .create()
        found.forEach { place -> rows.addView(createSearchResultRow(place, dialog)) }
        dialog.setOnDismissListener { collapsePlaceSearch() }
        dialog.show()
    }

    private fun searchMapBound(): String {
        val bounds = map?.projection?.visibleRegion?.latLngBounds
        if (bounds != null) {
            return "${bounds.longitudeWest},${bounds.latitudeSouth},${bounds.longitudeEast},${bounds.latitudeNorth}"
        }
        val center = map?.cameraPosition?.target ?: lastKnownLatLng()
        return center?.let {
            "${it.longitude - 0.25},${it.latitude - 0.25},${it.longitude + 0.25},${it.latitude + 0.25}"
        } ?: "-180,-85,180,85"
    }

    private fun createSearchResultRow(place: PlaceSearchResult, dialog: androidx.appcompat.app.AlertDialog): View {
        val density = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((14 * density).toInt(), (12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt())
            setBackgroundResource(R.drawable.bg_settings_card)
            isClickable = true
            isFocusable = true
            foreground = ContextCompat.getDrawable(this@MainActivity, R.drawable.ripple_touch_target)
        }
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        details.addView(TextView(this).apply {
            text = place.name
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.ink))
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
        })
        val subtitle = listOf(place.address, place.category).filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { "%.5f, %.5f".format(Locale.US, place.latitude, place.longitude) }
        details.addView(TextView(this).apply {
            text = subtitle
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.muted))
            textSize = 11f
            maxLines = 2
            setPadding(0, (4 * density).toInt(), 0, 0)
        })
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val markButton = TextView(this).apply {
            text = "到此打点"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.ink_soft))
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding((10 * density).toInt(), (9 * density).toInt(), (10 * density).toInt(), (9 * density).toInt())
            setBackgroundResource(R.drawable.bg_action_secondary)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                selectSearchResult(place, openPointEntry = true)
            }
        }
        row.addView(markButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (8 * density).toInt() })
        row.setOnClickListener {
            dialog.dismiss()
            selectSearchResult(place, openPointEntry = false)
        }
        return row.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (8 * density).toInt() }
        }
    }

    private fun selectSearchResult(place: PlaceSearchResult, openPointEntry: Boolean) {
        currentSearchResult = place
        setSearchHighlight(place)
        val target = LatLng(place.latitude, place.longitude)
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(mapLatLng(place.latitude, place.longitude), 16.0), 600)
        if (openPointEntry) openPointSheet(target, place.name)
    }

    private fun setSearchHighlight(place: PlaceSearchResult) {
        searchHighlightSource?.setGeoJson(Feature.fromGeometry(mapPoint(place.latitude, place.longitude)))
    }

    private fun updateCompass(bearing: Double) {
        if (!::binding.isInitialized) return
        val normalized = ((bearing % 360.0) + 360.0) % 360.0
        val distanceFromNorth = minOf(normalized, 360.0 - normalized)
        binding.btnCompass.visibility = if (distanceFromNorth > 3.0) View.VISIBLE else View.GONE
        binding.ivCompass.rotation = -bearing.toFloat()
    }

    private fun resetMapOrientation() {
        val current = map?.cameraPosition ?: return
        map?.animateCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder()
                .target(current.target)
                .zoom(current.zoom)
                .bearing(0.0)
                .tilt(0.0)
                .build(),
        ), 300)
    }

    @Deprecated("Settings returns the map export action through this callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (ExportShare.onActivityResult(this, requestCode, resultCode, data)) return
        if (requestCode == REQ_DATA && resultCode == RESULT_OK && data != null) {
            when {
                data.hasExtra(DataActivity.EXTRA_POINT_ID) ->
                    showPointDetail(data.getLongExtra(DataActivity.EXTRA_POINT_ID, -1L))
                data.hasExtra(DataActivity.EXTRA_TRACK_ID) ->
                    showTrackDetail(data.getLongExtra(DataActivity.EXTRA_TRACK_ID, -1L))
                data.hasExtra(DataActivity.EXTRA_FIT_IDS) ->
                    fitPoints(data.getLongArrayExtra(DataActivity.EXTRA_FIT_IDS) ?: LongArray(0))
            }
            return
        }
        if (requestCode != REQ_SETTINGS || resultCode != RESULT_OK || data == null) return
        if (data.hasExtra(DataActivity.EXTRA_POINT_ID)) {
            showPointDetail(data.getLongExtra(DataActivity.EXTRA_POINT_ID, -1L))
            return
        }
        if (data.getBooleanExtra(SettingsActivity.EXTRA_EXPORT_MAP, false)) {
        val currentMap = map
        val currentMapView = mapView
        if (currentMap == null || currentMapView == null) {
            binding.root.showGtrackMessage("地图还未准备好，请稍后再试")
            return
        }
        currentMapView.postDelayed({
            currentMap.snapshot { bitmap ->
                try {
                    val file = MapSnapshotExporter.save(this, bitmap, currentMap.cameraPosition)
                    ExportShare.showActions(this, file, "image/png")
                } catch (error: Exception) {
                    binding.root.showGtrackMessage("地图图片导出失败：${error.message ?: "请重试"}")
                }
            }
        }, 700L)
        }
    }

    // ---------- 打点 ----------
    private fun openPointSheet(latLng: LatLng, title: String? = null) {
        PointSheetFragment.of(latLng, title).show(supportFragmentManager, "point")
    }

    override fun onSavePoint(latLng: LatLng, title: String, note: String) {
        val uid = session?.userId ?: return
        Db.insertPoint(uid, title, note, latLng.latitude, latLng.longitude)
        redrawPoints()
        binding.root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        binding.root.showGtrackMessage("已保存「$title」")
        refreshRecentRow()
    }

    override fun onUpdatePoint(pointId: Long, title: String, note: String) {
        Db.updatePoint(pointId, title, note)
        redrawPoints()
        refreshRecentRow()
        binding.root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        binding.root.showGtrackMessage("已更新「$title」")
    }

    // ---------- 我的数据 / 详情 ----------
    private fun openDataPage() {
        startActivityForResult(Intent(this, DataActivity::class.java), REQ_DATA)
    }

    private fun showPointDetail(id: Long) {
        val p = Db.pointById(id) ?: return
        flyToPoint(mapLatLng(p.lat, p.lng), 17.0)
        showViewerCard()
        val vb = SheetPointDetailBinding.inflate(layoutInflater, binding.viewerCard, true)
        vb.tvPdTitle.text = p.title
        val note = p.note?.takeIf { it.isNotBlank() }
        if (note == null) vb.tvPdNote.visibility = android.view.View.GONE
        else { vb.tvPdNote.visibility = android.view.View.VISIBLE; vb.tvPdNote.text = "备注：$note" }
        vb.tvPdMeta.text = buildString {
            append("%.6f, %.6f · WGS84".format(Locale.US, p.lat, p.lng)).append('\n')
            append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(p.createdAt)))
            p.accuracyM?.let { append(" · 精度 ±%.0fm".format(Locale.US, it)) }
        }
        vb.btnPdClose.setOnClickListener { hideViewerCard() }
        vb.btnPdEdit.setOnClickListener { onEditPoint(p) }
        vb.btnPdLocate.setOnClickListener { flyToPoint(mapLatLng(p.lat, p.lng), 17.0) }
        vb.btnPdDelete.setOnClickListener { onDeletePoint(p) }
    }

    private fun renameTrack(trackId: Long) {
        val t = Db.trackById(trackId) ?: return
        val def = t.title?.takeIf { it.isNotBlank() }
            ?: "轨迹 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(t.startAt))}"
        val edit = android.widget.EditText(this).apply {
            setText(def)
            setSelection(def.length)
            setSingleLine()
            setPadding((24 * resources.displayMetrics.density).toInt(),
                (16 * resources.displayMetrics.density).toInt(),
                (24 * resources.displayMetrics.density).toInt(),
                (8 * resources.displayMetrics.density).toInt())
        }
        val box = android.widget.FrameLayout(this).apply {
            addView(edit, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
            setPadding((20 * resources.displayMetrics.density).toInt(), 0,
                (20 * resources.displayMetrics.density).toInt(), 0)
        }
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("重命名轨迹")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val title = edit.text.toString().trim()
                if (title.isNotEmpty() && Db.updateTrackTitle(trackId, title)) {
                    showTrackDetail(trackId)
                    refreshRecentRow()
                    binding.root.showGtrackMessage("已重命名为「$title」")
                }
            }
            .setNegativeButton("取消", null)
            .showGtrackDialog()
    }

    private fun showViewerCard() {
        binding.viewerCard.removeAllViews()
        binding.viewerCard.visibility = android.view.View.VISIBLE
        binding.dock.visibility = android.view.View.GONE
    }

    private fun hideViewerCard() {
        binding.viewerCard.removeAllViews()
        binding.viewerCard.visibility = android.view.View.GONE
        binding.dock.visibility = android.view.View.VISIBLE
    }

    private fun showTrackDetail(id: Long) {
        val t = Db.trackById(id) ?: return
        viewingTrackId = id
        applyViewingTrack()
        showTrackOverviewFor(id)
        showViewerCard()
        val vb = SheetTrackDetailBinding.inflate(layoutInflater, binding.viewerCard, true)
        val trackTitle = t.title?.takeIf { it.isNotBlank() }
            ?: "轨迹 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(t.startAt))}"
        vb.tvTdTitle.text = "$trackTitle  ✎"
        vb.tvTdTitle.isClickable = true
        vb.tvTdTitle.setOnClickListener { renameTrack(id) }
        val mins = (((t.endAt ?: System.currentTimeMillis()) - t.startAt) / 60_000L).coerceAtLeast(0)
        vb.tvTdMeta.text = buildString {
            append("里程 %.2f km · %d 点".format(Locale.US, t.distanceM / 1000.0, t.pointCount))
            append('\n')
            append(if (mins >= 60) "时长 ${mins / 60} 时 ${mins % 60} 分" else "时长 ${mins % 60} 分")
            append('\n')
            append("开始 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(t.startAt))}")
            t.endAt?.let { append(" · 结束 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(it))}") }
                ?: append(" · 未闭合")
        }
        vb.btnTdClose.setOnClickListener { hideViewerCard() }
        vb.btnTdExport.setOnClickListener { onExportTrack(id) }
        vb.btnTdDelete.setOnClickListener { onDeleteTrack(id) }
    }

    /** 列表里查看的轨迹：地图画这条，而不是只画最新一条；单点轨迹用高亮圆点。 */
    private var viewingTrackId: Long? = null

    private fun applyViewingTrack() {
        val id = viewingTrackId ?: return
        val pts = Db.trackPoints(id)
        if (pts.isEmpty()) return
        trackSource?.setGeoJson(
            Feature.fromGeometry(LineString.fromLngLats(pts.map { mapPoint(it.first, it.second) })),
        )
        if (pts.size == 1) {
            searchHighlightSource?.setGeoJson(
                Feature.fromGeometry(mapPoint(pts[0].first, pts[0].second)),
            )
        }
        redrawTrackEnds(pts)
    }

    private fun flyToPoint(target: LatLng, zoom: Double) {
        val action: () -> Unit = {
            map?.animateCamera(CameraUpdateFactory.newLatLngZoom(target, zoom), 600)
            Unit
        }
        pendingCameraAction = action
        action()
    }

    private var pendingCameraAction: (() -> Unit)? = null

    private fun fitBounds(coordinates: List<Pair<Double, Double>>) {
        val action: () -> Unit = { fitBoundsNow(coordinates) }
        pendingCameraAction = action
        action()
    }

    private fun fitBoundsNow(coordinates: List<Pair<Double, Double>>) {
        val m = map ?: return
        if (coordinates.isEmpty()) return
        val points = coordinates.map { mapLatLng(it.first, it.second) }
        val minLat = coordinates.minOf { it.first }
        val maxLat = coordinates.maxOf { it.first }
        val minLng = coordinates.minOf { it.second }
        val maxLng = coordinates.maxOf { it.second }
        if (points.size < 2 || (minLat == maxLat && minLng == maxLng)) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(points.last(), 15.0), 500)
            return
        }
        val bounds = LatLngBounds.Builder().includes(points).build()
        val density = resources.displayMetrics.density
        m.animateCamera(
            CameraUpdateFactory.newLatLngBounds(
                bounds,
                (32 * density).toInt(),
                (178 * density).toInt(),
                (32 * density).toInt(),
                (300 * density).toInt(),
            ),
            600,
        )
    }

    private fun showTrackOverviewFor(trackId: Long) {
        fitBounds(Db.trackPoints(trackId))
    }

    private fun fitPoints(ids: LongArray) {
        val coordinates: List<Pair<Double, Double>> = ids.toList().mapNotNull { id: Long ->
            val p = Db.pointById(id) ?: return@mapNotNull null
            Pair(p.lat, p.lng)
        }
        if (coordinates.isEmpty()) {
            binding.root.showGtrackMessage("这些点位已被删除")
            return
        }
        fitBounds(coordinates)
    }

    private fun exportTrackFlow(trackId: Long) {
        val track = Db.exportTrackById(trackId) ?: return
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("导出轨迹")
            .setItems(arrayOf("CSV", "GPX", "KML")) { _, which ->
                val file = when (which) {
                    0 -> CsvExporter.tracks(this, listOf(track))
                    1 -> GpxExporter.tracks(this, listOf(track))
                    else -> KmlExporter.tracks(this, listOf(track))
                }
                ExportShare.showActions(this, file, when (which) {
                    0 -> "text/csv"
                    1 -> "application/gpx+xml"
                    else -> "application/vnd.google-earth.kml+xml"
                })
            }
            .setNegativeButton("取消", null)
            .showGtrackDialog()
    }

    override fun onEditPoint(point: com.gtrack.map.model.Point) {
        PointSheetFragment.ofEdit(point.id, LatLng(point.lat, point.lng), point.title, point.note)
            .show(supportFragmentManager, "point")
    }

    override fun onLocatePoint(point: com.gtrack.map.model.Point) {
        flyToPoint(mapLatLng(point.lat, point.lng), 17.0)
    }

    override fun onDeletePoint(point: com.gtrack.map.model.Point) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("删除点位")
            .setMessage("确定删除「${point.title}」吗？删除后不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                Db.deletePoint(point.id)
                hideViewerCard()
                redrawPoints()
                refreshRecentRow()
                binding.root.showGtrackMessage("已删除「${point.title}」")
            }
            .setNegativeButton("取消", null)
            .showGtrackDialog()
    }

    override fun onExportTrack(trackId: Long) {
        exportTrackFlow(trackId)
    }

    override fun onDeleteTrack(trackId: Long) {
        if (TrackService.recordingTrackId == trackId) {
            binding.root.showGtrackMessage("该轨迹正在录制，请先停止后再删除")
            return
        }
        val track = Db.trackById(trackId) ?: return
        val title = track.title?.takeIf { it.isNotBlank() }
            ?: "轨迹 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(track.startAt))}"
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("删除轨迹")
            .setMessage("确定删除「$title」及其 ${track.pointCount} 个轨迹点吗？删除后不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                if (Db.deleteTrack(trackId)) {
                    hideViewerCard()
                    if (viewingTrackId == trackId) {
                        viewingTrackId = null
                        searchHighlightSource?.setGeoJson(
                            org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList()))
                    }
                    redrawTrack()
                    refreshRecentRow()
                    binding.root.showGtrackMessage("已删除「$title」")
                } else {
                    binding.root.showGtrackMessage("该轨迹正在录制，请先停止后再删除")
                }
            }
            .setNegativeButton("取消", null)
            .showGtrackDialog()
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

    // ---------- 轨迹状态 ----------
    /** 录制态：红色顶栏 + 数据卡 + 停止按钮；空闲态：双主操作。 */
    private fun updateRecordingUi() {
        val recording = TrackService.recordingTrackId != null
        binding.recordBar.visibility = if (recording) View.VISIBLE else View.GONE
        binding.header.visibility = if (recording) View.GONE else View.VISIBLE
        binding.recordCard.visibility = if (recording) View.VISIBLE else View.GONE
        binding.actionRow.visibility = if (recording) View.GONE else View.VISIBLE
        binding.btnTrack.visibility = if (recording) View.GONE else View.VISIBLE
        binding.btnStop.visibility = if (recording) View.VISIBLE else View.GONE
        updateGpsQuality(lastKnown)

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

    private fun updateGpsQuality(location: Location?) {
        val freshAccuracy = location
            ?.takeIf { it.hasAccuracy() && System.currentTimeMillis() - it.time <= 20_000L }
            ?.accuracy
        val ui = when {
            freshAccuracy == null -> GpsQualityUi(
                "GPS 信号待更新", R.drawable.dot_muted, R.drawable.bg_gps_mini_neutral,
                R.color.muted,
            )
            freshAccuracy <= 10f -> GpsQualityUi(
                "GPS 精度良好 · 可采集", R.drawable.dot_green, R.drawable.bg_gps_mini,
                R.color.ink,
            )
            freshAccuracy <= 30f -> GpsQualityUi(
                "GPS 精度一般 · 可采集", R.drawable.dot_amber, R.drawable.bg_gps_mini_amber,
                R.color.ink_soft,
            )
            else -> GpsQualityUi(
                "GPS 精度较弱", R.drawable.dot_record, R.drawable.bg_gps_mini_record,
                R.color.record,
            )
        }
        if (ui != lastGpsQualityUi) {
            lastGpsQualityUi = ui
            binding.gpsMiniText.text = ui.label
            binding.gpsMiniText.setTextColor(ContextCompat.getColor(this, ui.textColor))
            binding.gpsMiniDot.setBackgroundResource(ui.dot)
            binding.gpsDot.setBackgroundResource(ui.dot)
            binding.gpsMini.setBackgroundResource(ui.background)
        }
        binding.gpsMiniAcc.text = freshAccuracy?.let { "±%.0f m".format(it) } ?: "±— m"
        val satSuffix = if (satellitesUsed > 0) " · ${satellitesUsed}星" else ""
        binding.gpsPillText.text = freshAccuracy?.let { "GPS ±%.0f m$satSuffix".format(it) }
            ?: if (satellitesUsed > 0) "GPS 搜星中 · ${satellitesUsed}星" else "GPS 搜星中"
    }

    /** 包装系统定位引擎：高德底图（GCJ-02）下把 GPS 坐标在源头纠偏，puck 与路网对齐。 */
    private inner class GcjLocationEngine(
        private val base: org.maplibre.android.location.engine.LocationEngine,
    ) : org.maplibre.android.location.engine.LocationEngine {
        private val wrapped = HashMap<
            org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult>,
            org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult>>()

        private fun wrap(
            cb: org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult>,
        ): org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult> =
            wrapped.getOrPut(cb) {
                object : org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult> {
                    override fun onSuccess(result: org.maplibre.android.location.engine.LocationEngineResult) {
                        if (!gcjOn()) { cb.onSuccess(result); return }
                        cb.onSuccess(
                            org.maplibre.android.location.engine.LocationEngineResult
                                .create(result.locations.map { gcjLocation(it) }),
                        )
                    }
                    override fun onFailure(error: Exception) = cb.onFailure(error)
                }
            }

        @Throws(SecurityException::class)
        override fun getLastLocation(
            cb: org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult>,
        ) = base.getLastLocation(wrap(cb))

        @Throws(SecurityException::class)
        override fun requestLocationUpdates(
            req: org.maplibre.android.location.engine.LocationEngineRequest,
            cb: org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult>,
            looper: android.os.Looper?,
        ) = base.requestLocationUpdates(req, wrap(cb), looper)

        @Throws(SecurityException::class)
        override fun requestLocationUpdates(
            req: org.maplibre.android.location.engine.LocationEngineRequest,
            pi: android.app.PendingIntent,
        ) = base.requestLocationUpdates(req, pi)

        override fun removeLocationUpdates(
            cb: org.maplibre.android.location.engine.LocationEngineCallback<org.maplibre.android.location.engine.LocationEngineResult>,
        ) = base.removeLocationUpdates(wrapped.remove(cb) ?: cb)

        override fun removeLocationUpdates(pi: android.app.PendingIntent) =
            base.removeLocationUpdates(pi)
    }

    private fun setupLocationLayer(style: Style) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        val m = map ?: return
        m.locationComponent.apply {
            activateLocationComponent(
                LocationComponentActivationOptions.builder(this@MainActivity, style)
                    .locationEngine(GcjLocationEngine(gpsEngine()))
                    .useDefaultLocationEngine(false)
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
        lastKnown?.let { mapLatLng(it.latitude, it.longitude) }

    private fun gpsEngine(): GpsFirstLocationEngine =
        gpsEngine ?: GpsFirstLocationEngine(this).also { gpsEngine = it }

    @SuppressLint("MissingPermission")
    private fun startGpsMonitor() {
        if (gpsMonitorCallback != null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        val callback = object :
            org.maplibre.android.location.engine.LocationEngineCallback<
                org.maplibre.android.location.engine.LocationEngineResult> {
            override fun onSuccess(result: org.maplibre.android.location.engine.LocationEngineResult) {
                result.lastLocation?.let { loc ->
                    lastKnown = loc
                    updateGpsQuality(loc)
                }
            }
            override fun onFailure(error: Exception) {
                Log.d("GTRACK", "gps monitor engine failure: ${error.message}")
            }
        }
        gpsMonitorCallback = callback
        try {
            gpsEngine().requestLocationUpdates(
                org.maplibre.android.location.engine.LocationEngineRequest
                    .Builder(1_000L)
                    .setPriority(org.maplibre.android.location.engine.LocationEngineRequest
                        .PRIORITY_HIGH_ACCURACY)
                    .build(),
                callback, android.os.Looper.getMainLooper(),
            )
            registerGnssCount()
        } catch (_: SecurityException) {
            gpsMonitorCallback = null
        }
    }

    /** 参与定位的卫星数（GPS+北斗+…多星座），让野外用户直观看到信号质量。 */
    private fun registerGnssCount() {
        if (gnssCallback != null) return
        val lm = getSystemService(LOCATION_SERVICE) as? LocationManager ?: return
        val callback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) {
                    if (status.usedInFix(i)) used++
                }
                satellitesUsed = used
                updateGpsQuality(lastKnown)
            }
        }
        gnssCallback = callback
        try {
            lm.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
        } catch (_: SecurityException) {
            gnssCallback = null
        }
    }

    private fun startMapLoadingFeedbackWatchdog() {
        mapLoadWatchdog?.let(mapFeedbackHandler::removeCallbacks)
        binding.mapStatus.visibility = View.GONE
        val watchdog = Runnable {
            if (basemap == "tdt" || basemap == "ter" || basemap == "vec") {
                probeTdtTiles()
            } else {
                showMapLoadingFeedback("底图加载较慢或离线 · 点位仍会本机保存")
            }
        }
        mapLoadWatchdog = watchdog
        mapFeedbackHandler.postDelayed(watchdog, 8_000L)
    }

    private fun probeTdtTiles() {
        val key = tdtKey()
        val target = map?.cameraPosition?.target ?: lastKnownLatLng()
        if (key.isEmpty()) {
            showMapLoadingFeedback("尚未设置天地图密钥 · 请在设置中配置后重试")
            return
        }
        if (target == null) {
            showMapLoadingFeedback("天地图加载较慢 · 定位后可重试")
            return
        }
        val checkedBasemap = basemap
        val baseLayer = if (checkedBasemap == "ter") "ter" else "img"
        val maxZoom = if (checkedBasemap == "ter") 14 else 18
        val zoom = (map?.cameraPosition?.zoom?.toInt() ?: 12).coerceIn(1, maxZoom)
        val matrixSize = 1 shl zoom
        val x = (((target.longitude + 180.0) / 360.0) * matrixSize).toInt().coerceIn(0, matrixSize - 1)
        val latitude = Math.toRadians(target.latitude.coerceIn(-85.0511, 85.0511))
        val y = ((1.0 - kotlin.math.ln(kotlin.math.tan(latitude) + 1.0 / kotlin.math.cos(latitude)) / Math.PI) /
            2.0 * matrixSize).toInt().coerceIn(0, matrixSize - 1)

        Thread({
            val checkedLayers = listOf(baseLayer) + if (ciaEnabled) listOf("cia") else emptyList()
            val statuses = checkedLayers.map { layer ->
                try {
                    val connection = URL(tdtTileUrl(layer, key, zoom.toString(), y.toString(), x.toString()))
                        .openConnection() as HttpURLConnection
                    connection.connectTimeout = 5_000
                    connection.readTimeout = 5_000
                    connection.requestMethod = "GET"
                    try {
                        val status = connection.responseCode
                        Log.d("GTRACK", "TDT tile probe layer=$layer HTTP=$status")
                        if (status in 200..299) connection.inputStream.use { it.read() }
                        status
                    } finally {
                        connection.disconnect()
                    }
                } catch (error: Exception) {
                    Log.d("GTRACK", "TDT tile probe layer=$layer unavailable: ${error.javaClass.simpleName}")
                    -1
                }
            }
            runOnUiThread {
                if (basemap != checkedBasemap || isFinishing) return@runOnUiThread
                if (statuses.all { it in 200..299 }) {
                    clearMapLoadingFeedback()
                } else {
                    val failedStatus = statuses.firstOrNull { it !in 200..299 && it > 0 }
                    if (failedStatus != null) {
                        Log.w("GTRACK", "TDT tile probe returned HTTP $failedStatus")
                        showMapLoadingFeedback("天地图请求失败（HTTP $failedStatus）· 检查网络后重试")
                    } else {
                        Log.d("GTRACK", "TDT tile probe timed out or was unreachable")
                        showMapLoadingFeedback("天地图加载较慢 · 网络恢复后可重试")
                    }
                }
            }
        }, "gtrack-tdt-probe").start()
    }

    private fun showMapLoadingFeedback(message: String) {
        mapLoadWatchdog?.let(mapFeedbackHandler::removeCallbacks)
        mapLoadWatchdog = null
        binding.mapStatusText.text = message
        binding.mapStatus.visibility = View.VISIBLE
    }

    private fun clearMapLoadingFeedback() {
        mapLoadWatchdog?.let(mapFeedbackHandler::removeCallbacks)
        mapLoadWatchdog = null
        if (::binding.isInitialized) binding.mapStatus.visibility = View.GONE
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
                .target(mapLatLng(loc.latitude, loc.longitude)).zoom(15.0).build()), 700, null)
    }

    // ---------- 生命周期 ----------
    override fun onStart() { super.onStart(); mapView?.onStart() }
    override fun onPause() { super.onPause(); mapView?.onPause() }
    override fun onStop() { super.onStop(); mapView?.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView?.onLowMemory() }
    override fun onDestroy() {
        poll.removeCallbacksAndMessages(null)
        gpsQualityHandler.removeCallbacksAndMessages(null)
        mapFeedbackHandler.removeCallbacksAndMessages(null)
        gpsMonitorCallback?.let { cb ->
            try { gpsEngine?.removeLocationUpdates(cb) } catch (_: Exception) {}
        }
        gpsMonitorCallback = null
        gnssCallback?.let { cb ->
            try { (getSystemService(LOCATION_SERVICE) as? LocationManager)?.unregisterGnssStatusCallback(cb) }
            catch (_: Exception) {}
        }
        gnssCallback = null
        symbolManager?.onDestroy(); symbolManager = null
        trackEndsManager?.onDestroy(); trackEndsManager = null
        super.onDestroy(); mapView?.onDestroy()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); mapView?.onSaveInstanceState(outState)
    }
}
