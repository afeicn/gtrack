package com.gtrack.map.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.gtrack.map.R
import com.gtrack.map.databinding.SheetTrackDetailBinding
import com.gtrack.map.db.Db
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 轨迹详情底部卡：导出分享 / 删除。 */
class TrackDetailSheet : BottomSheetDialogFragment() {

    override fun getTheme(): Int = R.style.ThemeOverlay_Gtrack_PointSheet

    interface Listener {
        fun onExportTrack(trackId: Long)
        fun onDeleteTrack(trackId: Long)
    }

    private var _b: SheetTrackDetailBinding? = null
    private val b get() = _b!!

    companion object {
        private const val ARG_ID = "track_id"
        fun of(trackId: Long) = TrackDetailSheet().apply {
            arguments = Bundle().apply { putLong(ARG_ID, trackId) }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _b = SheetTrackDetailBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val trackId = arguments?.getLong(ARG_ID) ?: -1L
        val track = Db.trackById(trackId)
        if (track == null) { dismiss(); return }

        b.tvTdTitle.text = track.title?.takeIf { it.isNotBlank() }
            ?: "轨迹 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(track.startAt))}"
        val mins = (((track.endAt ?: System.currentTimeMillis()) - track.startAt) / 60_000L)
            .coerceAtLeast(0)
        b.tvTdMeta.text = buildString {
            append("里程 %.2f km · %d 点".format(Locale.US, track.distanceM / 1000.0, track.pointCount))
            append('\n')
            append("时长 ${mins / 60} 时 ${mins % 60} 分".let {
                if (mins >= 60) it else "时长 ${mins % 60} 分"
            })
            append('\n')
            append("开始 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(track.startAt))}")
            track.endAt?.let {
                append(" · 结束 ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(it))}")
            } ?: append(" · 未闭合")
        }

        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }

        b.btnTdClose.setOnClickListener { dismiss() }
        b.btnTdExport.setOnClickListener { (activity as? Listener)?.onExportTrack(trackId) }
        b.btnTdDelete.setOnClickListener { (activity as? Listener)?.onDeleteTrack(trackId) }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
