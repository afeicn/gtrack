package com.gtrack.map.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.gtrack.map.model.Point
import com.gtrack.map.model.Track
import java.util.concurrent.TimeUnit

data class ExportTrackPoint(
    val sequence: Int,
    val lat: Double,
    val lng: Double,
    val accuracyM: Double?,
    val timestamp: Long,
)

data class ExportTrack(
    val track: Track,
    val points: List<ExportTrackPoint>,
)

/**
 * MVP 本地库：用户 / 点 / 轨迹 / 轨迹点。
 * 公共版上线后用户与对象同步走服务端，这里保持同构 schema 便于迁移。
 */
object Db {
    private lateinit var openHelper: SQLiteOpenHelper

    fun init(ctx: Context) {
        openHelper = object : SQLiteOpenHelper(ctx, "gtrack.db", null, 2) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE users(
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        username TEXT UNIQUE NOT NULL,
                        pass_hash TEXT NOT NULL,
                        salt TEXT NOT NULL,
                        created_at INTEGER NOT NULL)"""
                )
                db.execSQL(
                    """CREATE TABLE points(
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        user_id INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        note TEXT,
                        lat REAL NOT NULL,
                        lng REAL NOT NULL,
                        accuracy_m REAL,
                        created_at INTEGER NOT NULL)"""
                )
                db.execSQL(
                    """CREATE TABLE tracks(
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        user_id INTEGER NOT NULL,
                        title TEXT,
                        start_at INTEGER NOT NULL,
                        end_at INTEGER,
                        distance_m REAL DEFAULT 0)"""
                )
                db.execSQL(
                    """CREATE TABLE track_points(
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        track_id INTEGER NOT NULL,
                        lat REAL NOT NULL, lng REAL NOT NULL,
                        alt REAL, speed REAL, acc REAL,
                        ts INTEGER NOT NULL)"""
                )
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                if (oldVersion < 2) db.execSQL("ALTER TABLE points ADD COLUMN accuracy_m REAL")
            }
        }
    }

    private val w get() = openHelper.writableDatabase
    private val r get() = openHelper.readableDatabase

    // ---------- users ----------
    fun insertUser(username: String, passHash: String, salt: String): Long =
        ContentValues().apply {
            put("username", username); put("pass_hash", passHash)
            put("salt", salt); put("created_at", System.currentTimeMillis())
        }.let { w.insert("users", null, it) }

    fun findUser(username: String): Map<String, String>? =
        r.rawQuery("SELECT id,pass_hash,salt FROM users WHERE username=?", arrayOf(username))
            .use { c -> if (c.moveToFirst()) mapOf(
                "id" to c.getString(0), "pass_hash" to c.getString(1), "salt" to c.getString(2))
            else null }

    // ---------- points ----------
    fun insertPoint(
        userId: Long,
        title: String,
        note: String,
        lat: Double,
        lng: Double,
        accuracyM: Double? = null,
    ): Long =
        ContentValues().apply {
            put("user_id", userId); put("title", title); put("note", note)
            put("lat", lat); put("lng", lng); put("created_at", System.currentTimeMillis())
            if (accuracyM == null) putNull("accuracy_m") else put("accuracy_m", accuracyM)
        }.let { w.insert("points", null, it) }

    fun pointById(id: Long): Point? =
        r.rawQuery("SELECT id,title,note,lat,lng,created_at,accuracy_m FROM points WHERE id=?",
            arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) Point(c.getLong(0), c.getString(1), c.getString(2),
                c.getDouble(3), c.getDouble(4), c.getLong(5),
                if (c.isNull(6)) null else c.getDouble(6)) else null
        }

    fun updatePoint(id: Long, title: String, note: String) {
        ContentValues().apply { put("title", title); put("note", note) }
            .let { w.update("points", it, "id=?", arrayOf(id.toString())) }
    }

    fun updateTrackTitle(id: Long, title: String): Boolean =
        ContentValues().apply { put("title", title) }
            .let { w.update("tracks", it, "id=?", arrayOf(id.toString())) } > 0

    fun deletePoint(id: Long) {
        w.delete("points", "id=?", arrayOf(id.toString()))
    }

    fun pointsOf(userId: Long): List<Point> =
        r.rawQuery("SELECT id,title,note,lat,lng,created_at,accuracy_m FROM points WHERE user_id=? ORDER BY id",
            arrayOf(userId.toString())).use { c ->
            buildList {
                while (c.moveToNext()) add(Point(c.getLong(0), c.getString(1), c.getString(2),
                    c.getDouble(3), c.getDouble(4), c.getLong(5),
                    if (c.isNull(6)) null else c.getDouble(6)))
            }
        }

    fun exportTracksOf(userId: Long): List<ExportTrack> =
        r.rawQuery("SELECT id,title,start_at FROM tracks WHERE user_id=? ORDER BY id",
            arrayOf(userId.toString())).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val track = Track(c.getLong(0), c.getString(1), c.getLong(2))
                    val points = r.rawQuery(
                        "SELECT lat,lng,acc,ts FROM track_points WHERE track_id=? ORDER BY id",
                        arrayOf(track.id.toString()),
                    ).use { pointCursor ->
                        buildList {
                            var sequence = 1
                            while (pointCursor.moveToNext()) {
                                add(ExportTrackPoint(
                                    sequence++, pointCursor.getDouble(0), pointCursor.getDouble(1),
                                    if (pointCursor.isNull(2)) null else pointCursor.getDouble(2),
                                    pointCursor.getLong(3),
                                ))
                            }
                        }
                    }
                    add(ExportTrack(track, points))
                }
            }
        }

    // ---------- tracks ----------
    fun startTrack(userId: Long, title: String): Long =
        ContentValues().apply {
            put("user_id", userId); put("title", title); put("start_at", System.currentTimeMillis())
        }.let { w.insert("tracks", null, it) }

    fun addTrackPoint(trackId: Long, lat: Double, lng: Double, alt: Double?,
                      speed: Float?, acc: Float?) {
        ContentValues().apply {
            put("track_id", trackId); put("lat", lat); put("lng", lng)
            alt?.let { put("alt", it) }
            speed?.let { put("speed", it) }; acc?.let { put("acc", it) }
            put("ts", System.currentTimeMillis())
        }.let { w.insert("track_points", null, it) }
    }

    fun endTrack(trackId: Long, distanceM: Double) {
        ContentValues().apply {
            put("end_at", System.currentTimeMillis()); put("distance_m", distanceM)
        }.let { w.update("tracks", it, "id=?", arrayOf(trackId.toString())) }
    }

    data class TrackRow(
        val id: Long,
        val title: String?,
        val startAt: Long,
        val endAt: Long?,
        val distanceM: Double,
        val pointCount: Int,
    )

    fun tracksOf(userId: Long): List<TrackRow> =
        r.rawQuery(
            """SELECT t.id,t.title,t.start_at,t.end_at,t.distance_m,
                      (SELECT COUNT(*) FROM track_points p WHERE p.track_id=t.id)
               FROM tracks t WHERE t.user_id=? ORDER BY t.id DESC""",
            arrayOf(userId.toString())).use { c ->
            buildList {
                while (c.moveToNext()) add(TrackRow(c.getLong(0), c.getString(1), c.getLong(2),
                    if (c.isNull(3)) null else c.getLong(3), c.getDouble(4), c.getInt(5)))
            }
        }

    fun trackById(id: Long): TrackRow? =
        r.rawQuery(
            """SELECT t.id,t.title,t.start_at,t.end_at,t.distance_m,
                      (SELECT COUNT(*) FROM track_points p WHERE p.track_id=t.id)
               FROM tracks t WHERE t.id=?""",
            arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) TrackRow(c.getLong(0), c.getString(1), c.getLong(2),
                if (c.isNull(3)) null else c.getLong(3), c.getDouble(4), c.getInt(5)) else null
        }

    fun exportTrackById(trackId: Long): ExportTrack? {
        val track = r.rawQuery("SELECT id,title,start_at FROM tracks WHERE id=?",
            arrayOf(trackId.toString())).use { c ->
            if (c.moveToFirst()) Track(c.getLong(0), c.getString(1), c.getLong(2)) else null
        } ?: return null
        val points = r.rawQuery(
            "SELECT lat,lng,acc,ts FROM track_points WHERE track_id=? ORDER BY id",
            arrayOf(trackId.toString()),
        ).use { pointCursor ->
            buildList {
                var sequence = 1
                while (pointCursor.moveToNext()) add(ExportTrackPoint(
                    sequence++, pointCursor.getDouble(0), pointCursor.getDouble(1),
                    if (pointCursor.isNull(2)) null else pointCursor.getDouble(2),
                    pointCursor.getLong(3),
                ))
            }
        }
        return ExportTrack(track, points)
    }

    /** 删除已闭合轨迹并级联删轨迹点；录制中的轨迹拒绝删除。 */
    fun deleteTrack(trackId: Long): Boolean {
        if (!isTrackClosed(trackId)) return false
        w.beginTransaction()
        try {
            w.delete("track_points", "track_id=?", arrayOf(trackId.toString()))
            w.delete("tracks", "id=?", arrayOf(trackId.toString()))
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        return true
    }

    fun trackPoints(trackId: Long): List<Pair<Double, Double>> =
        r.rawQuery("SELECT lat,lng FROM track_points WHERE track_id=? ORDER BY id",
            arrayOf(trackId.toString())).use { c ->
            buildList { while (c.moveToNext()) add(c.getDouble(0) to c.getDouble(1)) }
        }

    /** 球面距离累加（米） */
    fun trackDistanceM(trackId: Long): Double {
        val pts = trackPoints(trackId)
        var d = 0.0
        for (i in 1 until pts.size) {
            val (a1, o1) = pts[i - 1]; val (a2, o2) = pts[i]
            val r = 6371000.0
            val p1 = Math.toRadians(a1); val p2 = Math.toRadians(a2)
            val dp = p2 - p1; val dl = Math.toRadians(o2 - o1)
            val h = Math.sin(dp / 2) * Math.sin(dp / 2) +
                Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
            d += 2 * r * Math.asin(Math.sqrt(h))
        }
        return d
    }

    fun activeTrack(userId: Long): Track? =
        r.rawQuery("SELECT id,title,start_at FROM tracks WHERE user_id=? AND end_at IS NULL ORDER BY id DESC LIMIT 1",
            arrayOf(userId.toString())).use { c ->
            if (c.moveToFirst()) Track(c.getLong(0), c.getString(1), c.getLong(2)) else null
        }

    fun latestTrack(userId: Long): Track? =
        r.rawQuery("SELECT id,title,start_at FROM tracks WHERE user_id=? ORDER BY id DESC LIMIT 1",
            arrayOf(userId.toString())).use { c ->
            if (c.moveToFirst()) Track(c.getLong(0), c.getString(1), c.getLong(2)) else null
        }

    fun trackCount(userId: Long): Int =
        r.rawQuery("SELECT COUNT(*) FROM tracks WHERE user_id=?", arrayOf(userId.toString()))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun isTrackClosed(trackId: Long): Boolean =
        r.rawQuery("SELECT end_at FROM tracks WHERE id=?", arrayOf(trackId.toString()))
            .use { c -> c.moveToFirst() && !c.isNull(0) }

    fun pointCount(userId: Long): Int =
        r.rawQuery("SELECT COUNT(*) FROM points WHERE user_id=?", arrayOf(userId.toString()))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
}
