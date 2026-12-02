package com.gtrack.map.export

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object ExportFiles {
    fun create(context: Context, prefix: String, extension: String): File {
        val directory = File(context.cacheDir, "export")
        check(directory.exists() || directory.mkdirs()) { "无法创建导出目录" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return File(directory, "gtrack_${prefix}_${stamp}.$extension")
    }
}

internal fun xmlEscape(value: String?): String = (value ?: "")
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")

internal fun gpxTime(epochMillis: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(Date(epochMillis))
