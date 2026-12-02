package com.gtrack.map.search

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class PlaceSearchResult(
    val name: String,
    val address: String,
    val category: String,
    val longitude: Double,
    val latitude: Double,
)

object TiandituSearchClient {
    fun search(keyword: String, mapBound: String, key: String): List<PlaceSearchResult> {
        val postStr = JSONObject()
            .put("keyWord", keyword)
            .put("level", 13)
            .put("mapBound", mapBound)
            .put("queryType", "1")
            .put("start", 0)
            .put("count", 10)
            .toString()
        val address = "https://api.tianditu.gov.cn/v2/search?postStr=${encode(postStr)}" +
            "&type=query&tk=${encode(key)}"
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
        }
        val body = try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) error("HTTP $status")
            response
        } finally {
            connection.disconnect()
        }

        val root = JSONObject(body)
        val status = root.opt("status")
        when (status) {
            is JSONObject -> {
                val infoCode = status.optString("infocode")
                if (infoCode.isNotEmpty() && infoCode != "1000" && infoCode != "0") {
                    error(status.optString("cndesc").ifBlank { "天地图返回状态 $infoCode" })
                }
            }
            is Number, is String -> {
                val code = status.toString()
                if (code.isNotEmpty() && code != "0" && code != "1000" && code != "success") {
                    error(root.optString("msg").takeIf { it.isNotBlank() } ?: "天地图返回状态 $code")
                }
            }
        }
        val results = mutableListOf<PlaceSearchResult>()
        collect(root, results)
        return results.distinctBy { "${it.name}:${it.longitude}:${it.latitude}" }.take(10)
    }

    private fun collect(value: Any?, output: MutableList<PlaceSearchResult>) {
        when (value) {
            is JSONArray -> for (index in 0 until value.length()) collect(value.opt(index), output)
            is JSONObject -> {
                val name = value.optString("name").takeIf { it.isNotBlank() }
                val coordinates = coordinates(value)
                if (name != null && coordinates != null) {
                    output += PlaceSearchResult(
                        name = name,
                        address = firstText(value, "address", "addr", "address_detail", "addressDetail"),
                        category = firstText(value, "poiType", "type", "category", "poi_type"),
                        longitude = coordinates.first,
                        latitude = coordinates.second,
                    )
                }
                val keys = value.keys()
                while (keys.hasNext()) collect(value.opt(keys.next()), output)
            }
        }
    }

    private fun coordinates(item: JSONObject): Pair<Double, Double>? {
        val point = item.opt("point")
            ?: item.opt("lonlat")
            ?: item.opt("location")
            ?: item.opt("coordinate")
        val parsed = parseCoordinate(point)
        if (parsed != null) return parsed
        val longitude = firstNumber(item, "lon", "lng", "longitude", "x") ?: return null
        val latitude = firstNumber(item, "lat", "latitude", "y") ?: return null
        return validCoordinate(longitude, latitude)
    }

    private fun parseCoordinate(value: Any?): Pair<Double, Double>? = when (value) {
        is JSONArray -> if (value.length() >= 2) {
            validCoordinate(value.optDouble(0, Double.NaN), value.optDouble(1, Double.NaN))
        } else null
        is JSONObject -> {
            val longitude = firstNumber(value, "lon", "lng", "longitude", "x")
            val latitude = firstNumber(value, "lat", "latitude", "y")
            if (longitude != null && latitude != null) validCoordinate(longitude, latitude) else null
        }
        is String -> {
            val parts = value.trim().removePrefix("[").removeSuffix("]")
                .split(',', ' ', ';').filter { it.isNotBlank() }
            if (parts.size >= 2) {
                validCoordinate(parts[0].toDoubleOrNull() ?: Double.NaN,
                    parts[1].toDoubleOrNull() ?: Double.NaN)
            } else null
        }
        else -> null
    }

    private fun firstText(item: JSONObject, vararg keys: String): String =
        keys.firstNotNullOfOrNull { key ->
            item.optString(key).takeIf { it.isNotBlank() && it != "null" }
        }.orEmpty()

    private fun firstNumber(item: JSONObject, vararg keys: String): Double? =
        keys.firstNotNullOfOrNull { key ->
            val value = item.opt(key)
            when (value) {
                is Number -> value.toDouble()
                is String -> value.toDoubleOrNull()
                else -> null
            }
        }

    private fun validCoordinate(longitude: Double, latitude: Double): Pair<Double, Double>? =
        if (longitude.isFinite() && latitude.isFinite() && longitude in -180.0..180.0 &&
            latitude in -90.0..90.0) longitude to latitude else null

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
}
