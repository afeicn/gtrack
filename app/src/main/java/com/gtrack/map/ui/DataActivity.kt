package com.gtrack.map.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.gtrack.map.R
import com.gtrack.map.auth.Auth
import com.gtrack.map.auth.Session
import com.gtrack.map.databinding.ActivityDataBinding
import com.gtrack.map.databinding.ItemDataGroupBinding
import com.gtrack.map.databinding.ItemDataRowBinding
import com.gtrack.map.db.Db
import com.gtrack.map.db.ExportTrack
import com.gtrack.map.export.CsvExporter
import com.gtrack.map.export.ExportShare
import com.gtrack.map.export.GpxExporter
import com.gtrack.map.export.KmlExporter
import com.gtrack.map.model.Point
import com.gtrack.map.search.TiandituGeocoder
import com.gtrack.map.track.TrackService
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.maplibre.android.geometry.LatLng
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 我的数据：点位/轨迹按天分组浏览、导出；点条目回地图查看详情。 */
class DataActivity : AppCompatActivity(), PointDetailSheet.Listener,
    TrackDetailSheet.Listener, PointSheetFragment.OnSave {

    companion object {
        const val EXTRA_POINT_ID = "point_id"
        const val EXTRA_TRACK_ID = "track_id"
        const val EXTRA_FIT_IDS = "fit_ids"
        const val EXTRA_TAB = "tab"
        const val EXTRA_FROM_SETTINGS = "from_settings"
    }

    private sealed interface Row
    private data class GroupRow(
        val groupId: String,
        val label: String,
        var place: String?,
        val count: Int,
        val overviewLabel: String?,
    ) : Row
    private data class ItemRow(
        val isTrack: Boolean,
        val id: Long,
        val title: String,
        val sub: String,
    ) : Row

    private lateinit var binding: ActivityDataBinding
    private var session: Session? = null
    private var fromSettings = false
    private var tab = "points"
    private var rangeDays = 0
    private var query = ""
    private var rows: List<Row> = emptyList()
    private var groupPoints: Map<String, List<Point>> = emptyMap()
    private var groupTracks: Map<String, List<ExportTrack>> = emptyMap()
    private val placeCache = HashMap<String, String>()

    private val prefs by lazy { getSharedPreferences("gtrack_settings", MODE_PRIVATE) }
    private val tdtKey get() = prefs.getString("tdt_key", "") ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Auth.currentUser(this)
        if (s == null) { finish(); return }
        session = s
        fromSettings = intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityDataBinding.inflate(layoutInflater)
        setContentView(binding.root)
        WindowCompat.getInsetsController(window, binding.root).isAppearanceLightStatusBars = true

        val density = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(binding.dataColumn) { v, insets ->
            val status = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.setPadding(v.paddingLeft, status.top, v.paddingRight, nav.bottom)
            insets
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.tabPoints.setOnClickListener { selectTab("points") }
        binding.tabTracks.setOnClickListener { selectTab("tracks") }
        binding.chipAll.setOnClickListener { selectRange(0) }
        binding.chip7.setOnClickListener { selectRange(7) }
        binding.chip30.setOnClickListener { selectRange(30) }
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                rebuild()
            }
        })

        binding.dataList.layoutManager = LinearLayoutManager(this)
        binding.dataList.adapter = RowAdapter()

        selectRange(0)
        selectTab(if (intent.getStringExtra(EXTRA_TAB) == "tracks") "tracks" else "points")
    }

    private fun selectTab(next: String) {
        tab = next
        binding.tabPoints.isSelected = next == "points"
        binding.tabTracks.isSelected = next == "tracks"
        binding.tabPoints.setTextColor(ContextCompat.getColor(this,
            if (next == "points") R.color.cream else R.color.muted))
        binding.tabTracks.setTextColor(ContextCompat.getColor(this,
            if (next == "tracks") R.color.cream else R.color.muted))
        rebuild()
    }

    private fun selectRange(days: Int) {
        rangeDays = days
        binding.chipAll.isSelected = days == 0
        binding.chip7.isSelected = days == 7
        binding.chip30.isSelected = days == 30
        binding.chipAll.setTextColor(ContextCompat.getColor(this,
            if (days == 0) R.color.green else R.color.muted))
        binding.chip7.setTextColor(ContextCompat.getColor(this,
            if (days == 7) R.color.green else R.color.muted))
        binding.chip30.setTextColor(ContextCompat.getColor(this,
            if (days == 30) R.color.green else R.color.muted))
        rebuild()
    }

    private fun cutoffMillis(): Long {
        if (rangeDays == 0) return Long.MIN_VALUE
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -rangeDays)
        return cal.timeInMillis
    }

    private fun dayKey(millis: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        .format(Date(millis))

    private fun dayLabel(millis: Long): String {
        val today = dayKey(System.currentTimeMillis())
        val key = dayKey(millis)
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -1)
        return when (key) {
            today -> "今天"
            dayKey(cal.timeInMillis) -> "昨天"
            else -> SimpleDateFormat("M月d日", Locale.CHINA).format(Date(millis))
        }
    }

    private fun durationLabel(startAt: Long, endAt: Long?): String {
        val end = endAt ?: System.currentTimeMillis()
        val mins = ((end - startAt) / 60_000L).coerceAtLeast(0)
        val h = mins / 60
        val m = mins % 60
        return if (h > 0) "${h} 时 ${m} 分" else "$m 分"
    }

    private fun rebuild() {
        val uid = session?.userId ?: return
        val cutoff = cutoffMillis()
        val newRows = mutableListOf<Row>()
        groupPoints = emptyMap()
        groupTracks = emptyMap()

        if (tab == "points") {
            val pts = Db.pointsOf(uid)
                .filter { it.createdAt >= cutoff }
                .filter { query.isEmpty() ||
                    it.title.contains(query, true) ||
                    (it.note ?: "").contains(query, true) }
                .sortedByDescending { it.createdAt }
            val byDay = pts.groupBy { dayKey(it.createdAt) }
            val map = HashMap<String, List<Point>>()
            for ((key, list) in byDay.entries.sortedByDescending { it.key }) {
                val label = dayLabel(list.first().createdAt)
                val row = GroupRow(key, label, null, list.size, "全览")
                newRows.add(row)
                list.forEach { p ->
                    val sub = buildString {
                        val note = p.note?.takeIf { it.isNotBlank() }
                        if (note != null) append(note.take(20)).append(" · ")
                        append(SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(p.createdAt)))
                        p.accuracyM?.let { append(" · ±%.0fm".format(Locale.US, it)) }
                    }
                    newRows.add(ItemRow(false, p.id, p.title, sub))
                }
                map[key] = list
            }
            groupPoints = map
            newRows.filterIsInstance<GroupRow>().forEach { row ->
                cachedPlace(row.groupId, groupPoints[row.groupId].orEmpty())?.let { row.place = it }
            }
        } else {
            val tracks = Db.tracksOf(uid)
                .filter { it.startAt >= cutoff }
                .filter { query.isEmpty() || (it.title ?: "").contains(query, true) }
            val byDay = tracks.groupBy { dayKey(it.startAt) }
            for ((key, list) in byDay.entries.sortedByDescending { it.key }) {
                val label = dayLabel(list.first().startAt)
                newRows.add(GroupRow(key, label, null, list.size, null))
                list.forEach { t ->
                    val sub = "%.2f km · %s · %d 点".format(
                        Locale.US, t.distanceM / 1000.0,
                        durationLabel(t.startAt, t.endAt), t.pointCount,
                    )
                    val title = t.title?.takeIf { it.isNotBlank() }
                        ?: "轨迹 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(t.startAt))}"
                    newRows.add(ItemRow(true, t.id, title, sub))
                }
            }
        }

        rows = newRows
        (binding.dataList.adapter as RowAdapter).notifyDataSetChanged()
        binding.emptyText.visibility =
            if (newRows.isEmpty() && tab == "points" && query.isEmpty() && rangeDays == 0)
                android.view.View.VISIBLE else android.view.View.GONE
        startPlaceFetch()
    }

    private fun geoCacheKey(point: Point) = "%.2f,%.2f".format(point.lat, point.lng)

    private fun cachedPlace(groupId: String, points: List<Point>): String? {
        val point = points.firstOrNull() ?: return null
        val cacheKey = geoCacheKey(point)
        placeCache[cacheKey]?.let { return it }
        val prefsCache = getSharedPreferences("geo_cache", MODE_PRIVATE)
        return prefsCache.getString(cacheKey, null)?.takeIf { it.isNotEmpty() }?.also {
            placeCache[cacheKey] = it
        }
    }

    private fun startPlaceFetch() {
        if (tdtKey.isEmpty() || tab != "points") return
        val pending = rows.filterIsInstance<GroupRow>()
            .filter { it.place == null }
            .mapNotNull { row -> groupPoints[row.groupId]?.firstOrNull()?.let { row to it } }
            .distinctBy { geoCacheKey(it.second) }
        if (pending.isEmpty()) return
        Thread({
            for ((row, point) in pending) {
                if (isFinishing || isDestroyed) return@Thread
                val cacheKey = geoCacheKey(point)
                val place = placeCache[cacheKey]
                    ?: TiandituGeocoder.reverse(this, point.lat, point.lng, tdtKey)
                    ?: "—"
                placeCache[cacheKey] = place
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    row.place = place
                    (binding.dataList.adapter as RowAdapter).notifyDataSetChanged()
                }
            }
        }, "gtrack-geo").start()
    }

    private fun exportPoints(points: List<Point>) {
        if (points.isEmpty()) return
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("导出 ${points.size} 个点位")
            .setItems(arrayOf("CSV（Excel 可开）", "GPX", "KML")) { _, which ->
                val file = when (which) {
                    0 -> CsvExporter.points(this, points)
                    1 -> GpxExporter.points(this, points)
                    else -> KmlExporter.points(this, points)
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

    private fun exportTracks(trackIds: List<Long>) {
        val tracks = trackIds.mapNotNull(Db::exportTrackById)
        if (tracks.isEmpty()) return
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("导出 ${tracks.size} 条轨迹")
            .setItems(arrayOf("CSV", "GPX", "KML")) { _, which ->
                val file = when (which) {
                    0 -> CsvExporter.tracks(this, tracks)
                    1 -> GpxExporter.tracks(this, tracks)
                    else -> KmlExporter.tracks(this, tracks)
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

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        ExportShare.onActivityResult(this, requestCode, resultCode, data)
    }

    // ---------- 从设置进入时的详情卡动作 ----------
    override fun onEditPoint(point: Point) {
        PointSheetFragment.ofEdit(point.id, LatLng(point.lat, point.lng), point.title, point.note)
            .show(supportFragmentManager, "point-edit")
    }

    override fun onLocatePoint(point: Point) {
        if (fromSettings) {
            startActivity(Intent(this, com.gtrack.map.MainActivity::class.java)
                .putExtra(EXTRA_POINT_ID, point.id))
        } else {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_POINT_ID, point.id))
            finish()
        }
    }

    override fun onDeletePoint(point: Point) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("删除点位")
            .setMessage("确定删除「${point.title}」吗？删除后不可恢复。")
            .setPositiveButton("删除") { _, _ ->
                Db.deletePoint(point.id)
                (supportFragmentManager.findFragmentByTag("point-detail")
                    as? androidx.fragment.app.DialogFragment)?.dismiss()
                rebuild()
                binding.dataList.showGtrackMessage("已删除「${point.title}」")
            }
            .setNegativeButton("取消", null)
            .showGtrackDialog()
    }

    override fun onExportTrack(trackId: Long) {
        exportTracks(listOf(trackId))
    }

    override fun onDeleteTrack(trackId: Long) {
        if (TrackService.recordingTrackId == trackId) {
            binding.dataList.showGtrackMessage("该轨迹正在录制，请先停止后再删除")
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
                    (supportFragmentManager.findFragmentByTag("track-detail")
                        as? androidx.fragment.app.DialogFragment)?.dismiss()
                    rebuild()
                    binding.dataList.showGtrackMessage("已删除「$title」")
                } else {
                    binding.dataList.showGtrackMessage("该轨迹正在录制，请先停止后再删除")
                }
            }
            .setNegativeButton("取消", null)
            .showGtrackDialog()
    }

    override fun onSavePoint(latLng: LatLng, title: String, note: String) {
        val uid = session?.userId ?: return
        Db.insertPoint(uid, title, note, latLng.latitude, latLng.longitude)
        rebuild()
        binding.dataList.showGtrackMessage("已保存「$title」")
    }

    override fun onUpdatePoint(pointId: Long, title: String, note: String) {
        Db.updatePoint(pointId, title, note)
        rebuild()
        binding.dataList.showGtrackMessage("已更新「$title」")
    }

    /** 轨迹缩略图：把轨迹形状画成小图（红线 + 绿起点 + 红终点）。 */
    private val thumbCache = HashMap<Long, android.graphics.Bitmap?>()

    private fun trackThumb(trackId: Long): android.graphics.Bitmap? {
        thumbCache[trackId]?.let { return it }
        val pts = Db.trackPoints(trackId)
        if (pts.isEmpty()) {
            thumbCache[trackId] = null
            return null
        }
        val step = maxOf(1, pts.size / 60)
        val sel = pts.filterIndexed { i, _ -> i % step == 0 || i == pts.size - 1 }
        var minLat = 90.0; var maxLat = -90.0; var minLng = 180.0; var maxLng = -180.0
        sel.forEach {
            minLat = minOf(minLat, it.first); maxLat = maxOf(maxLat, it.first)
            minLng = minOf(minLng, it.second); maxLng = maxOf(maxLng, it.second)
        }
        val w = 132; val h = 108; val pad = 12
        val spanLat = maxOf(maxLat - minLat, 1e-6)
        val spanLng = maxOf(maxLng - minLng, 1e-6)
        val scale = minOf((w - 2 * pad) / spanLng, (h - 2 * pad) / spanLat)
        val offX = pad + ((w - 2 * pad) - spanLng * scale) / 2
        val offY = pad + ((h - 2 * pad) - spanLat * scale) / 2
        fun px(lng: Double) = (offX + (lng - minLng) * scale).toFloat()
        fun py(lat: Double) = (h - pad - ((lat - minLat) * scale + offY - pad)).toFloat()

        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        if (sel.size > 1) {
            val path = android.graphics.Path()
            sel.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(px(p.second), py(p.first))
                else path.lineTo(px(p.second), py(p.first))
            }
            val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 4f
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
                color = android.graphics.Color.parseColor("#C64037")
            }
            c.drawPath(path, line)
        }
        val start = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#2E6B32")
        }
        c.drawCircle(px(sel.first().second), py(sel.first().first), 7f, start)
        if (sel.size > 1) {
            val end = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.parseColor("#C64037")
            }
            c.drawRect(px(sel.last().second) - 6f, py(sel.last().first) - 6f,
                px(sel.last().second) + 6f, py(sel.last().first) + 6f, end)
        }
        thumbCache[trackId] = bmp
        return bmp
    }

    private inner class RowAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemViewType(position: Int) =
            if (rows[position] is GroupRow) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == 0) {
                GroupHolder(ItemDataGroupBinding.inflate(inflater, parent, false))
            } else {
                ItemHolder(ItemDataRowBinding.inflate(inflater, parent, false))
            }
        }

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is GroupRow -> {
                    val h = holder as GroupHolder
                    h.b.tvGroupDate.text = row.label
                    val place = row.place
                    if (place.isNullOrEmpty()) {
                        h.b.tvGroupPlace.visibility = android.view.View.GONE
                    } else {
                        h.b.tvGroupPlace.visibility = android.view.View.VISIBLE
                        h.b.tvGroupPlace.text = place
                    }
                    if (row.overviewLabel == null) {
                        h.b.btnGroupOverview.visibility = android.view.View.GONE
                    } else {
                        h.b.btnGroupOverview.visibility = android.view.View.VISIBLE
                        h.b.btnGroupOverview.text = "${row.count} 个 · ${row.overviewLabel}"
                    }
                    h.b.btnGroupOverview.setOnClickListener {
                        val ids = groupPoints[row.groupId]?.map { it.id }?.toLongArray()
                            ?: return@setOnClickListener
                        // 全览也保留列表：返回时回到列表
                        startActivity(Intent(this@DataActivity, com.gtrack.map.MainActivity::class.java)
                            .putExtra(EXTRA_FIT_IDS, ids))
                    }
                    h.b.btnGroupExport.setOnClickListener {
                        if (tab == "points") exportPoints(groupPoints[row.groupId].orEmpty())
                        else {
                            val trackIds = Db.tracksOf(session?.userId ?: return@setOnClickListener)
                                .filter { dayKey(it.startAt) == row.groupId }
                                .map { it.id }
                            exportTracks(trackIds)
                        }
                    }
                }
                is ItemRow -> {
                    val h = holder as ItemHolder
                    h.b.tvItemTitle.text = row.title
                    h.b.tvItemSub.text = row.sub
                    if (row.isTrack) {
                        h.b.itemDot.visibility = android.view.View.GONE
                        h.b.itemThumb.visibility = android.view.View.VISIBLE
                        h.b.itemThumb.setImageBitmap(trackThumb(row.id))
                    } else {
                        h.b.itemDot.visibility = android.view.View.VISIBLE
                        h.b.itemThumb.visibility = android.view.View.GONE
                        h.b.itemDot.setBackgroundResource(R.drawable.dot_green)
                    }
                    h.b.root.setOnClickListener {
                        // 点位/轨迹统一：点击进地图查看（底部卡片），系统返回回列表
                        startActivity(Intent(this@DataActivity, com.gtrack.map.MainActivity::class.java)
                            .putExtra(if (row.isTrack) EXTRA_TRACK_ID else EXTRA_POINT_ID, row.id))
                    }
                }
            }
        }

        private inner class GroupHolder(val b: ItemDataGroupBinding) :
            RecyclerView.ViewHolder(b.root)
        private inner class ItemHolder(val b: ItemDataRowBinding) :
            RecyclerView.ViewHolder(b.root)
    }
}
