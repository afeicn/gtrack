package com.gtrack.map

import android.annotation.SuppressLint
import android.location.LocationManager
import android.os.Bundle
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.plugins.annotation.SymbolManager
import org.maplibre.android.plugins.annotation.SymbolOptions
import com.gtrack.map.databinding.ActivityMainBinding

/**
 * 骨架版：公共版底图（开发期 OpenFreeMap 开源矢量瓦片，上线切自托管 tileserver-gl）。
 * 交互：长按地图 → 输入「标题 + 备注」→ 打点（对象模型最简形态，见 PLAN.md）。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private var symbolManager: SymbolManager? = null

    // 公共版底图样式：开发期用 OpenFreeMap；上线后替换为自托管
    // https://tiles.openfreemap.org/styles/liberty → 我们的 tileserver-gl 同名样式
    private val styleUri = "https://tiles.openfreemap.org/styles/liberty"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        mapView = binding.mapView
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { readyMap ->
            map = readyMap
            Log.d("GTRACK", "map ready")
            readyMap.setStyle(Style.Builder().fromUri(styleUri)) { loaded ->
                Log.d("GTRACK", "style loaded")
                val sm = SymbolManager(mapView, readyMap, loaded, null, null)
                sm.iconAllowOverlap = true
                sm.textAllowOverlap = true
                symbolManager = sm
                readyMap.addOnMapLongClickListener { latLng ->
                    Log.d("GTRACK", "longclick $latLng")
                    promptAndAddPoint(latLng)
                    true
                }
                centerOnDeviceLocation()
            }
        }
        binding.fabLocate.setOnClickListener { centerOnDeviceLocation() }
    }

    private fun centerOnDeviceLocation() {
        val m = map ?: return
        try {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (loc != null) {
                m.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(loc.latitude, loc.longitude)).zoom(14.0).build()
            }
        } catch (_: SecurityException) { /* 骨架期未申请权限，忽略 */ }
    }

    @SuppressLint("InflateParams")
    private fun promptAndAddPoint(latLng: LatLng) {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val etTitle = EditText(this).apply { hint = "标题" }
        val etNote = EditText(this).apply { hint = "备注" }
        layout.addView(etTitle)
        layout.addView(etNote)
        AlertDialog.Builder(this)
            .setTitle("新增点位")
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                symbolManager?.create(
                    SymbolOptions()
                        .withLatLng(latLng)
                        .withTextField(etTitle.text.toString().ifEmpty { "未命名" })
                        .withTextOffset(arrayOf(0f, -1.5f))
                )
                binding.coordPanel.text =
                    "已打点 %.6f, %.6f\n长按继续打点".format(latLng.latitude, latLng.longitude)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // MapView 生命周期转发
    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { super.onPause(); mapView.onPause() }
    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() { super.onDestroy(); mapView.onDestroy() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); mapView.onSaveInstanceState(outState)
    }
}
