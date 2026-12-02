package com.gtrack.map.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import org.maplibre.android.camera.CameraPosition
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MapSnapshotExporter {
    fun save(context: Context, snapshot: Bitmap, camera: CameraPosition): File {
        val bitmap = Bitmap.createBitmap(snapshot.width, snapshot.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawBitmap(snapshot, 0f, 0f, null)

        val density = context.resources.displayMetrics.density
        val barHeight = 38f * density
        val padding = 12f * density
        val text = "Gtrack · ${SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())} · 中心 " +
            camera.target?.let { "%.5f, %.5f".format(Locale.US, it.latitude, it.longitude) }.orEmpty()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDD17201D.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, bitmap.height - barHeight, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
        paint.color = 0xFFFFFEFA.toInt()
        paint.textSize = 12f * density
        paint.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        val availableWidth = bitmap.width - padding * 2
        var shownText = text
        while (paint.measureText(shownText) > availableWidth && shownText.length > 12) {
            shownText = shownText.dropLast(1)
        }
        canvas.drawText(shownText, padding, bitmap.height - (barHeight - paint.textSize) / 2f - 2f * density, paint)

        return ExportFiles.create(context, "map", "png").also { file ->
            file.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
            bitmap.recycle()
        }
    }
}
