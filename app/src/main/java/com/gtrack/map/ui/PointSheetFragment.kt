package com.gtrack.map.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.gtrack.map.databinding.SheetPointBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import org.maplibre.android.geometry.LatLng

/** 打点底部 sheet：保存按钮随键盘上移，永不被顶起遮挡。 */
class PointSheetFragment : BottomSheetDialogFragment() {

    override fun getTheme(): Int = com.gtrack.map.R.style.ThemeOverlay_Gtrack_PointSheet

    interface OnSave {
        fun onSavePoint(latLng: LatLng, title: String, note: String)
        fun onUpdatePoint(pointId: Long, title: String, note: String)
    }

    private var _b: SheetPointBinding? = null
    private val b get() = _b!!

    private var lat = 0.0
    private var lng = 0.0
    private var editPointId = -1L

    companion object {
        private const val ARG_LAT = "lat"
        private const val ARG_LNG = "lng"
        private const val ARG_TITLE = "title"
        private const val ARG_NOTE = "note"
        private const val ARG_ID = "point_id"

        fun of(latLng: LatLng, title: String? = null) = PointSheetFragment().apply {
            arguments = Bundle().apply {
                putDouble(ARG_LAT, latLng.latitude)
                putDouble(ARG_LNG, latLng.longitude)
                title?.let { putString(ARG_TITLE, it) }
            }
        }

        fun ofEdit(pointId: Long, latLng: LatLng, title: String, note: String?) =
            PointSheetFragment().apply {
                arguments = Bundle().apply {
                    putLong(ARG_ID, pointId)
                    putDouble(ARG_LAT, latLng.latitude)
                    putDouble(ARG_LNG, latLng.longitude)
                    putString(ARG_TITLE, title)
                    putString(ARG_NOTE, note)
                }
            }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _b = SheetPointBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        lat = arguments?.getDouble(ARG_LAT) ?: 0.0
        lng = arguments?.getDouble(ARG_LNG) ?: 0.0
        editPointId = arguments?.getLong(ARG_ID) ?: -1L
        b.etTitle.setText(arguments?.getString(ARG_TITLE).orEmpty())
        b.etNote.setText(arguments?.getString(ARG_NOTE).orEmpty())
        b.tvSheetCoord.text = "当前位置 · %.6f, %.6f".format(lat, lng)

        // 键盘弹出时把整张 sheet 内容顶起，保存按钮固定在键盘上沿
        view.setOnApplyWindowInsetsListener { v, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.updatePadding(bottom = (16 * resources.displayMetrics.density).toInt() +
                maxOf(ime.bottom, nav.bottom))
            insets
        }
        dialog?.window?.let {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(it, false)
            it.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
            )
        }
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }

        b.btnSave.setOnClickListener {
            val title = b.etTitle.text.toString().ifEmpty { "未命名" }
            val note = b.etNote.text.toString()
            val host = activity as? OnSave
            if (editPointId > 0) host?.onUpdatePoint(editPointId, title, note)
            else host?.onSavePoint(LatLng(lat, lng), title, note)
            dismiss()
        }
        b.btnClose.setOnClickListener { dismiss() }
        b.etTitle.requestFocus()
        view.post {
            dialog?.window?.let { window ->
                androidx.core.view.WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.ime())
            }
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
