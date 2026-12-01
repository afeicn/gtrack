package com.gtrack.map.model

data class Point(
    val id: Long,
    val title: String,
    val note: String?,
    val lat: Double,
    val lng: Double,
    val createdAt: Long,
)

data class Track(
    val id: Long,
    val title: String?,
    val startAt: Long,
)
