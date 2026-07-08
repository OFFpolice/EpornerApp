package com.offpolice.eporner.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class EpornerResponse(
    @Json(name = "vld") val isValid: Int? = null,
    @Json(name = "total_results") val totalResults: Int? = null,
    @Json(name = "total_pages") val totalPages: Int? = null,
    @Json(name = "videos") val videos: List<Video>? = null
)

@JsonClass(generateAdapter = true)
data class Video(
    @Json(name = "title") val title: String? = null,
    @Json(name = "embed") val embed: String? = null,
    @Json(name = "url") val url: String? = null,
    @Json(name = "length_min") val lengthMin: String? = null,
    @Json(name = "length_sec") val lengthSec: Int? = null,
    @Json(name = "thumbs") val thumbs: List<Thumb>? = null
) {
    fun getFormattedDuration(): String {
        if (!lengthMin.isNullOrEmpty()) return lengthMin
        val sec = lengthSec ?: return ""
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) {
            String.format("%d:%02d:%02d", h, m, s)
        } else {
            String.format("%d:%02d", m, s)
        }
    }
}

@JsonClass(generateAdapter = true)
data class Thumb(
    @Json(name = "size") val size: String? = null,
    @Json(name = "src") val src: String? = null
)
