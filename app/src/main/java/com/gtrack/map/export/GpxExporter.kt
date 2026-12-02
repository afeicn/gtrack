package com.gtrack.map.export

import android.content.Context
import com.gtrack.map.db.ExportTrack
import com.gtrack.map.model.Point
import java.io.File
import java.nio.charset.StandardCharsets

object GpxExporter {
    fun points(context: Context, points: List<Point>): File =
        ExportFiles.create(context, "points", "gpx").also { file ->
            file.outputStream().bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.appendLine(header())
                points.forEach { point ->
                    writer.append("  <wpt lat=\"${point.lat}\" lon=\"${point.lng}\">\n")
                    writer.appendLine("    <name>${xmlEscape(point.title)}</name>")
                    writer.appendLine("    <desc>${xmlEscape(point.note)}</desc>")
                    writer.appendLine("    <time>${gpxTime(point.createdAt)}</time>")
                    accuracyExtension(point.accuracyM)?.let { writer.appendLine("    <extensions>$it</extensions>") }
                    writer.appendLine("  </wpt>")
                }
                writer.appendLine("</gpx>")
            }
        }

    fun tracks(context: Context, tracks: List<ExportTrack>): File =
        ExportFiles.create(context, "tracks", "gpx").also { file ->
            file.outputStream().bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.appendLine(header())
                tracks.forEach { exportTrack ->
                    writer.appendLine("  <trk>")
                    writer.appendLine("    <name>${xmlEscape(exportTrack.track.title ?: "未命名轨迹")}</name>")
                    writer.appendLine("    <time>${gpxTime(exportTrack.track.startAt)}</time>")
                    writer.appendLine("    <trkseg>")
                    exportTrack.points.forEach { point ->
                        writer.append("      <trkpt lat=\"${point.lat}\" lon=\"${point.lng}\">\n")
                        writer.appendLine("        <time>${gpxTime(point.timestamp)}</time>")
                        accuracyExtension(point.accuracyM)?.let { writer.appendLine("        <extensions>$it</extensions>") }
                        writer.appendLine("      </trkpt>")
                    }
                    writer.appendLine("    </trkseg>")
                    writer.appendLine("  </trk>")
                }
                writer.appendLine("</gpx>")
            }
        }

    private fun header() = """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Gtrack" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gtrack="https://gtrack.app/xmlns/gpx/1">"""

    private fun accuracyExtension(accuracyM: Double?) = if (accuracyM == null) null else
        "<gtrack:accuracy unit=\"m\">$accuracyM</gtrack:accuracy>"
}
