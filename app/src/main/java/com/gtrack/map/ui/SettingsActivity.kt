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
import com.gtrack.map.databinding.ActivitySettingsBinding

/** 低频项收纳：账号/退出、天地图 key、底图选择、关于。 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { getSharedPreferences("gtrack_settings", MODE_PRIVATE) }

    companion object {
        private const val PREFS = "gtrack_settings"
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

    private fun render() {
        binding.valBasemap.text =
            if (prefs.getString("basemap", "osm") == "osm") "OSM 矢量" else "天地图影像"
        binding.valKey.text = if (key().isEmpty()) "未设置" else "已设置"
    }
}
