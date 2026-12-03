package com.gtrack.map.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.gtrack.map.R
import com.gtrack.map.databinding.SheetPointDetailBinding
import com.gtrack.map.db.Db
import com.gtrack.map.model.Point
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 点位详情底部卡：编辑 / 在地图定位 / 删除。 */
class PointDetailSheet : BottomSheetDialogFragment() {

    override fun getTheme(): Int = R.style.ThemeOverlay_Gtrack_PointSheet

    interface Listener {
        fun onEditPoint(point: Point)
        fun onLocatePoint(point: Point)
        fun onDeletePoint(point: Point)
    }

    private var _b: SheetPointDetailBinding? = null
    private val b get() = _b!!
    private var point: Point? = null

    companion object {
        private const val ARG_ID = "point_id"
        fun of(pointId: Long) = PointDetailSheet().apply {
            arguments = Bundle().apply { putLong(ARG_ID, pointId) }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _b = SheetPointDetailBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val p = Db.pointById(arguments?.getLong(ARG_ID) ?: -1L)
        if (p == null) { dismiss(); return }
        point = p

        b.tvPdTitle.text = p.title
        val note = p.note?.takeIf { it.isNotBlank() }
        if (note == null) b.tvPdNote.visibility = View.GONE
        else { b.tvPdNote.visibility = View.VISIBLE; b.tvPdNote.text = "备注：$note" }
        b.tvPdMeta.text = buildString {
            append("%.6f, %.6f · WGS84".format(Locale.US, p.lat, p.lng)).append('\n')
            append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(p.createdAt)))
            p.accuracyM?.let { append(" · 精度 ±%.0fm".format(Locale.US, it)) }
        }

        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }

        b.btnPdClose.setOnClickListener { dismiss() }
        b.btnPdEdit.setOnClickListener {
            (activity as? Listener)?.onEditPoint(p)
            dismiss()
        }
        b.btnPdLocate.setOnClickListener { (activity as? Listener)?.onLocatePoint(p) }
        b.btnPdDelete.setOnClickListener { (activity as? Listener)?.onDeletePoint(p) }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
