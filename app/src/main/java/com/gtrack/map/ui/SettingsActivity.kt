package com.gtrack.map.ui

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.text.InputType
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updatePadding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.gtrack.map.MainActivity
import com.gtrack.map.auth.Auth
import com.gtrack.map.db.Db
import com.gtrack.map.databinding.ActivitySettingsBinding
import com.gtrack.map.export.CsvExporter
import com.gtrack.map.export.ExportShare
import com.gtrack.map.export.GpxExporter
import com.gtrack.map.export.KmlExporter

/** 低频项收纳：账号/退出、天地图 key、底图选择、关于。 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { getSharedPreferences("gtrack_settings", MODE_PRIVATE) }

    companion object {
        private const val PREFS = "gtrack_settings"
        const val EXTRA_EXPORT_MAP = "com.gtrack.map.export.CURRENT_MAP_PNG"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val density = resources.displayMetrics.density
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val status = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            (binding.settingsHeader.layoutParams as android.widget.LinearLayout.LayoutParams)
                .topMargin = (8 * density).toInt() + status.top
            binding.settingsHeader.requestLayout()
            binding.settingsScroll.updatePadding(bottom = nav.bottom)
            insets
        }

        Auth.currentUser(this)?.let { binding.tvUsername.text = it.username }
        binding.valVersion.text = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Exception) { "0.1" }

        render()

        binding.btnBack.setOnClickListener { finish() }

        binding.rowBasemap.setOnClickListener {
            val next = if (prefs.getString("basemap", "osm") == "osm") "tdt" else "osm"
            if (next == "tdt" && key().isEmpty()) {
                binding.root.showGtrackMessage("请先设置天地图密钥")
                return@setOnClickListener
            }
            prefs.edit().putString("basemap", next).apply()
            render()
            binding.root.showGtrackMessage(
                if (next == "tdt") "已切换：天地图影像" else "已切换：OSM 矢量",
            )
        }

        binding.rowKey.setOnClickListener {
            val et = EditText(this).apply {
                hint = "天地图浏览器端 key"
                setText(key())
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            MaterialAlertDialogBuilder(this, com.gtrack.map.R.style.ThemeOverlay_Gtrack_AlertDialog)
                .setGtrackSurface()
                .setTitle("天地图密钥")
                .setView(et)
                .setPositiveButton("保存") { _, _ ->
                    prefs.edit().putString("tdt_key", et.text.toString().trim()).apply()
                    render()
                    binding.root.showGtrackMessage("已保存")
                }
                .setNegativeButton("取消", null).showGtrackDialog()
        }

        binding.rowExportPoints.setOnClickListener { chooseExportFormat(isPoints = true) }
        binding.rowExportTracks.setOnClickListener { chooseExportFormat(isPoints = false) }
        binding.rowExportMap.setOnClickListener {
            MaterialAlertDialogBuilder(this, com.gtrack.map.R.style.ThemeOverlay_Gtrack_AlertDialog)
                .setGtrackSurface()
                .setTitle("导出当前地图")
                .setMessage("生成包含点位、轨迹和中心坐标的 PNG 图片。")
                .setPositiveButton("导出 PNG") { _, _ ->
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_EXPORT_MAP, true))
                    finish()
                }
                .setNegativeButton("取消", null).showGtrackDialog()
        }

        binding.btnLogout.setOnClickListener {
            MaterialAlertDialogBuilder(this, com.gtrack.map.R.style.ThemeOverlay_Gtrack_AlertDialog)
                .setGtrackSurface()
                .setTitle("退出登录")
                .setMessage("退出后本机数据保留，重新登录即可继续。")
                .setPositiveButton("退出") { _, _ ->
                    Auth.logout(this)
                    Intent(this, AuthActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }.also { startActivity(it) }
                    finishAffinity()
                }
                .setNegativeButton("取消", null).showGtrackDialog()
        }
    }

    private fun key() = prefs.getString("tdt_key", "") ?: ""

    private fun chooseExportFormat(isPoints: Boolean) {
        val userId = Auth.currentUser(this)?.userId ?: return
        if (isPoints && Db.pointsOf(userId).isEmpty()) {
            binding.root.showGtrackMessage("当前账号没有可导出的点位")
            return
        }
        if (!isPoints && Db.exportTracksOf(userId).isEmpty()) {
            binding.root.showGtrackMessage("当前账号没有可导出的轨迹")
            return
        }
        val formats = arrayOf("CSV", "GPX", "KML")
        MaterialAlertDialogBuilder(this, com.gtrack.map.R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle(if (isPoints) "点位导出格式" else "轨迹导出格式")
            .setItems(formats) { _, which ->
                try {
                    val file = if (isPoints) {
                        val points = Db.pointsOf(userId)
                        when (which) {
                            0 -> CsvExporter.points(this, points)
                            1 -> GpxExporter.points(this, points)
                            else -> KmlExporter.points(this, points)
                        }
                    } else {
                        val tracks = Db.exportTracksOf(userId)
                        when (which) {
                            0 -> CsvExporter.tracks(this, tracks)
                            1 -> GpxExporter.tracks(this, tracks)
                            else -> KmlExporter.tracks(this, tracks)
                        }
                    }
                    val mime = when (which) {
                        0 -> "text/csv"
                        1 -> "application/gpx+xml"
                        else -> "application/vnd.google-earth.kml+xml"
                    }
                    ExportShare.showActions(this, file, mime)
                } catch (error: Exception) {
                    binding.root.showGtrackMessage("导出失败：${error.message ?: "请重试"}")
                }
            }
            .setNegativeButton("取消", null).showGtrackDialog()
    }

    private fun render() {
        binding.valBasemap.text = when (prefs.getString("basemap", "osm")) {
            "tdt" -> "天地图影像"
            "ter" -> "天地图地形"
            else -> "OSM 矢量"
        }
        binding.valKey.text = if (key().isEmpty()) "未设置" else "已设置"
    }

    @Deprecated("Permissions are requested for legacy public Pictures storage")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        ExportShare.onRequestPermissionsResult(this, requestCode, grantResults)
    }

    @Deprecated("SAF returns the destination URI through this callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        ExportShare.onActivityResult(this, requestCode, resultCode, data)
    }
}
