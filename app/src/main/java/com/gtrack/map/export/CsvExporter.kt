package com.gtrack.map.export

import android.content.Context
import com.gtrack.map.db.ExportTrack
import com.gtrack.map.model.Point
import java.io.File
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets

object CsvExporter {
    fun points(context: Context, points: List<Point>): File =
        ExportFiles.create(context, "points", "csv").also { file ->
            OutputStreamWriter(file.outputStream(), StandardCharsets.UTF_8).use { writer ->
                writer.write("\uFEFF")
                writer.appendLine("名称,备注,纬度,经度,精度m,创建时间")
                points.forEach { point ->
                    writer.appendLine(listOf(
                        point.title,
                        point.note.orEmpty(),
                        point.lat.toString(),
                        point.lng.toString(),
                        point.accuracyM?.toString().orEmpty(),
                        gpxTime(point.createdAt),
                    ).joinToString(",") { csvCell(it) })
                }
            }
        }

    fun tracks(context: Context, tracks: List<ExportTrack>): File =
        ExportFiles.create(context, "tracks", "csv").also { file ->
            OutputStreamWriter(file.outputStream(), StandardCharsets.UTF_8).use { writer ->
                writer.write("\uFEFF")
                writer.appendLine("轨迹名,序号,纬度,经度,精度m,时间")
                tracks.forEach { exportTrack ->
                    exportTrack.points.forEach { point ->
                        writer.appendLine(listOf(
                            exportTrack.track.title.orEmpty(),
                            point.sequence.toString(),
                            point.lat.toString(),
                            point.lng.toString(),
                            point.accuracyM?.toString().orEmpty(),
                            gpxTime(point.timestamp),
                        ).joinToString(",") { csvCell(it) })
                    }
                }
            }
        }

    private fun csvCell(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"$escaped\""
        } else escaped
    }
}
