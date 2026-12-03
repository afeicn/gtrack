package com.gtrack.map.search

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 天地图逆地理：坐标 → "南昌市 青云谱区"。结果按 0.01° 网格缓存。 */
object TiandituGeocoder {
    private const val CACHE_PREFS = "geo_cache"

    fun reverse(context: Context, lat: Double, lng: Double, key: String): String? {
        if (key.isEmpty()) return null
        val cacheKey = "%.2f,%.2f".format(lat, lng)
        val prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
        prefs.getString(cacheKey, null)?.let { return it.ifEmpty { null } }

        var connection: HttpURLConnection? = null
        return try {
            val post = URLEncoder.encode("""{"lon":$lng,"lat":$lat,"ver":1}""", "UTF-8")
            val url = "https://api.tianditu.gov.cn/geocoder?postStr=$post" +
                "&type=geocode&tk=$key"
            connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            if (connection.responseCode !in 200..299) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            if (root.optString("status") != "0") return null
            val result = root.optJSONObject("result") ?: return null
            val short = result.optJSONObject("addressComponent")?.let { comp ->
                listOf(comp.optString("province"),
                    comp.optString("city").ifEmpty { comp.optString("county") })
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
            }.orEmpty().ifEmpty { result.optString("formatted_address").trim() }
            if (short.isEmpty()) return null
            prefs.edit().putString(cacheKey, short).apply()
            short
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
