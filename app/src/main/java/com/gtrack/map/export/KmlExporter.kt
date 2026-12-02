package com.gtrack.map.export

import android.content.Context
import com.gtrack.map.db.ExportTrack
import com.gtrack.map.model.Point
import java.io.File
import java.nio.charset.StandardCharsets

object KmlExporter {
    fun points(context: Context, points: List<Point>): File =
        ExportFiles.create(context, "points", "kml").also { file ->
            file.outputStream().bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.appendLine(header())
                points.forEach { point ->
                    writer.appendLine("    <Placemark>")
                    writer.appendLine("      <name>${xmlEscape(point.title)}</name>")
                    writer.appendLine("      <description>${xmlEscape(point.note)}</description>")
                    writer.appendLine("      <ExtendedData>")
                    writer.appendLine("        <Data name=\"accuracy_m\"><value>${point.accuracyM ?: ""}</value></Data>")
                    writer.appendLine("        <Data name=\"created_at\"><value>${gpxTime(point.createdAt)}</value></Data>")
                    writer.appendLine("      </ExtendedData>")
                    writer.appendLine("      <Point><coordinates>${point.lng},${point.lat},0</coordinates></Point>")
                    writer.appendLine("    </Placemark>")
                }
                writer.appendLine("  </Folder>\n</Document>\n</kml>")
            }
        }

    fun tracks(context: Context, tracks: List<ExportTrack>): File =
        ExportFiles.create(context, "tracks", "kml").also { file ->
            file.outputStream().bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.appendLine(header())
                tracks.forEach { exportTrack ->
                    writer.appendLine("    <Placemark>")
                    writer.appendLine("      <name>${xmlEscape(exportTrack.track.title ?: "未命名轨迹")}</name>")
                    writer.appendLine("      <description>开始时间：${gpxTime(exportTrack.track.startAt)}</description>")
                    writer.appendLine("      <LineString><tessellate>1</tessellate><coordinates>")
                    exportTrack.points.forEach { point ->
                        writer.appendLine("        ${point.lng},${point.lat},0")
                    }
                    writer.appendLine("      </coordinates></LineString>")
                    writer.appendLine("    </Placemark>")
                }
                writer.appendLine("  </Folder>\n</Document>\n</kml>")
            }
        }

    private fun header() = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Gtrack</name><Folder><name>导出数据</name>"""
}
