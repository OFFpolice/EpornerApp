package com.offpolice.eporner.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class EpornerResponse(
    @param:Json(name = "vld") val isValid: Int? = null,
    @param:Json(name = "total_results") val totalResults: Int? = null,
    @param:Json(name = "total_pages") val totalPages: Int? = null,
    @param:Json(name = "videos") val videos: List<Video>? = null
)

@JsonClass(generateAdapter = true)
data class Video(
    @param:Json(name = "title") val title: String? = null,
    @param:Json(name = "embed") val embed: String? = null,
    @param:Json(name = "url") val url: String? = null,
    @param:Json(name = "length_min") val lengthMin: String? = null,
    @param:Json(name = "length_sec") val lengthSec: Int? = null,
    @param:Json(name = "default_thumb") val defaultThumb: Thumb? = null,
    @param:Json(name = "thumbs") val thumbs: List<Thumb>? = null
) {
    fun getFormattedTitle(): String {
        val raw = title
        if (raw.isNullOrEmpty()) return "Untitled"
        var currentText: String = raw

        // 1. Decode URL percent encoding if present (%20, %D0%B0, etc.)
        if (currentText.contains("%")) {
            try {
                val decoded = java.net.URLDecoder.decode(currentText, "UTF-8")
                if (decoded.isNotEmpty()) {
                    currentText = decoded
                }
            } catch (_: Exception) {}
        }

        // 2. Unescape Unicode escape sequences (\uXXXX) including surrogate pairs for emojis
        currentText = unescapeUnicode(currentText)

        // 3. Multi-pass HTML entity decoding (up to 3 passes for double-encoded entities like &amp;#39;)
        for (pass in 0..2) {
            if (!currentText.contains("&") && !currentText.contains("&#")) break

            var step: String = currentText
                .replace("&apos;", "'")
                .replace("&#039;", "'")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&#X27;", "'")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replace("&hellip;", "…")
                .replace("&mdash;", "—")
                .replace("&ndash;", "–")
                .replace("&rsquo;", "’")
                .replace("&lsquo;", "‘")
                .replace("&rdquo;", "”")
                .replace("&ldquo;", "“")

            try {
                step = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    android.text.Html.fromHtml(step, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
                } else {
                    @Suppress("DEPRECATION")
                    android.text.Html.fromHtml(step).toString()
                }
            } catch (_: Exception) {}

            if (step == currentText) break
            currentText = step
        }

        // 4. Replace non-breaking space \u00A0 with standard space
        currentText = currentText.replace('\u00A0', ' ')

        // 5. Normalize spaces
        currentText = currentText.replace(Regex("\\s+"), " ").trim()

        return if (currentText.isNotEmpty()) currentText else "Untitled"
    }

    private fun unescapeUnicode(input: String): String {
        if (!input.contains("\\u", ignoreCase = true)) return input
        val regex = Regex("\\\\u([0-9a-fA-F]{4})")
        val matches = regex.findAll(input).toList()
        if (matches.isEmpty()) return input

        val sb = StringBuilder()
        var lastEnd = 0
        var i = 0
        while (i < matches.size) {
            val match = matches[i]
            sb.append(input.substring(lastEnd, match.range.first))
            val code1 = match.groupValues[1].toInt(16)

            // Check if code1 is high surrogate (\uD800..\uDBFF) and next is low surrogate (\uDC00..\uDFFF)
            if (code1 in 0xD800..0xDBFF && i + 1 < matches.size) {
                val nextMatch = matches[i + 1]
                if (nextMatch.range.first == match.range.last + 1) {
                    val code2 = nextMatch.groupValues[1].toInt(16)
                    if (code2 in 0xDC00..0xDFFF) {
                        val codePoint = Character.toCodePoint(code1.toChar(), code2.toChar())
                        sb.appendCodePoint(codePoint)
                        lastEnd = nextMatch.range.last + 1
                        i += 2
                        continue
                    }
                }
            }

            sb.append(code1.toChar())
            lastEnd = match.range.last + 1
            i++
        }
        if (lastEnd < input.length) {
            sb.append(input.substring(lastEnd))
        }
        return sb.toString()
    }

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
    @param:Json(name = "size") val size: String? = null,
    @param:Json(name = "src") val src: String? = null
)
