package com.liteaudio.app

import android.text.Html
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.abs

object YtmHelper {

    private val YTM_ORIGIN = "https://" + "music." + "youtube.com"
    private val YTM_API = "$YTM_ORIGIN/youtubei/v1"
    private val YT_PLAYER_API = "https://" + "www." + "https://youtube.com"


    fun clean(s: String): String =
        Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    fun getText(urlStr: String): String {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.connectTimeout = 12000
        c.readTimeout = 12000
        c.requestMethod = "GET"
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) LiteAudio/0.2")
        c.setRequestProperty("Accept", "application/json")
        val code = c.responseCode
        val st = if (code in 200..299) c.inputStream else c.errorStream
        val body = st?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        return body
    }

    private fun postYtm(endpoint: String, payload: JSONObject, cookie: String): String {
        val c = URL("$YTM_API/$endpoint?prettyPrint=false").openConnection() as HttpURLConnection
        c.connectTimeout = 12000
        c.readTimeout = 12000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Origin", YTM_ORIGIN)
        c.setRequestProperty("Referer", "$YTM_ORIGIN/")
        c.setRequestProperty("X-YouTube-Client-Name", "67")
        c.setRequestProperty("X-YouTube-Client-Version", "1.20241201.01.00")
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
        if (cookie.isNotBlank()) {
            c.setRequestProperty("Cookie", cookie)
            sapiAuth(cookie)?.let { c.setRequestProperty("Authorization", it) }
        }
        c.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val st = if (code in 200..299) c.inputStream else c.errorStream
        val body = st?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw RuntimeException("YTM HTTP $code")
        return body
    }

    private fun webRemixContext(): JSONObject = JSONObject().put(
        "client",
        JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", "1.20241201.01.00")
            .put("hl", "en")
            .put("gl", "IN")
    )

    private fun sapiAuth(cookie: String): String? {
        val parts = cookie.split(";").map { it.trim() }
        val sapisid = parts.firstOrNull { it.startsWith("SAPISID=") }?.substringAfter("=")
            ?: parts.firstOrNull { it.startsWith("__Secure-3PAPISID=") }?.substringAfter("=")
            ?: return null
        val ts = System.currentTimeMillis() / 1000L
        val raw = "$ts $sapisid $YTM_ORIGIN"
        val hash = MessageDigest.getInstance("SHA-1")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$hash"
    }

    private fun parseDuration(text: String): Int {
        val nums = text.trim().split(":").mapNotNull { it.toIntOrNull() }
        return when (nums.size) {
            2 -> nums[0] * 60 + nums[1]
            3 -> nums[0] * 3600 + nums[1] * 60 + nums[2]
            else -> 0
        }
    }

    private fun runsText(obj: JSONObject?): String {
        val arr = obj?.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until arr.length()) sb.append(arr.optJSONObject(i)?.optString("text").orEmpty())
        return sb.toString()
    }

    fun searchYtm(query: String, cookie: String): List<Track> {
        val body = JSONObject()
            .put("context", webRemixContext())
            .put("query", query)
            .put("params", "EgWKAQIIAWoMEAMQBBAJEAoQBRAREBA%3D")
        val raw = postYtm("search", body, cookie)
        val out = mutableListOf<Track>()
        collectSongs(JSONObject(raw), out)
        return out.distinctBy { it.id }.take(15)
    }

    fun fetchPlaylists(cookie: String): List<Pair<String, String>> {
        val body = JSONObject()
            .put("context", webRemixContext())
            .put("browseId", "FEmusic_liked_playlists")
        val raw = postYtm("browse", body, cookie)
        val out = mutableListOf<Pair<String, String>>()
        collectPlaylists(JSONObject(raw), out)
        return out.distinctBy { it.first }
    }

    fun fetchPlaylistTracks(browseId: String, cookie: String): List<Track> {
        val id = if (browseId.startsWith("VL")) browseId else "VL$browseId"
        val body = JSONObject()
            .put("context", webRemixContext())
            .put("browseId", id)
        val raw = postYtm("browse", body, cookie)
        val out = mutableListOf<Track>()
        collectSongs(JSONObject(raw), out)
        return out.distinctBy { it.id }
    }

    private fun collectSongs(node: Any?, out: MutableList<Track>) {
        when (node) {
            is JSONObject -> {
                val r = node.optJSONObject("musicResponsiveListItemRenderer")
                if (r != null) {
                    val vid = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
                        .ifEmpty {
                            r.optJSONObject("overlay")
                                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                                ?.optJSONObject("content")
                                ?.optJSONObject("musicPlayButtonRenderer")
                                ?.optJSONObject("playNavigationEndpoint")
                                ?.optJSONObject("watchEndpoint")
                                ?.optString("videoId").orEmpty()
                        }
                    val cols = r.optJSONArray("flexColumns")
                    val title = if (cols != null && cols.length() > 0) {
                        runsText(cols.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                    } else ""
                    val meta = if (cols != null && cols.length() > 1) {
                        runsText(cols.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                    } else ""
                    val parts = meta.split("•").map { it.trim() }.filter { it.isNotEmpty() }
                    val artist = parts.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) }.orEmpty()
                    val durText = parts.lastOrNull { it.contains(":") }.orEmpty()
                    val album = parts.firstOrNull {
                        it != artist && it != durText && !it.equals("Song", true) && !it.equals("Video", true)
                    }.orEmpty()
                    val thumbs = r.optJSONObject("thumbnail")
                        ?.optJSONObject("musicThumbnailRenderer")
                        ?.optJSONObject("thumbnail")
                        ?.optJSONArray("thumbnails")
                    val img = if (thumbs != null && thumbs.length() > 0) {
                        thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                    } else ""
                    if (vid.isNotEmpty() && title.isNotEmpty()) {
                        out.add(Track(vid, title, artist, album, parseDuration(durText), img, "", "ytm"))
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectSongs(node.opt(keys.next()), out)
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectSongs(node.opt(i), out)
            }
        }
    }

    private fun collectPlaylists(node: Any?, out: MutableList<Pair<String, String>>) {
        when (node) {
            is JSONObject -> {
                val two = node.optJSONObject("musicTwoRowItemRenderer")
                if (two != null) {
                    val bid = two.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId").orEmpty()
                    val name = runsText(two.optJSONObject("title"))
                    if (bid.startsWith("VL") && name.isNotEmpty()) out.add(bid to name)
                }
                val keys = node.keys()
                while (keys.hasNext()) collectPlaylists(node.opt(keys.next()), out)
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectPlaylists(node.opt(i), out)
            }
        }
    }

    private fun normStrict(s: String): String =
        clean(s).lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun titleMatches(ytmTitle: String, saavnTitle: String): Boolean {
        val a = normStrict(ytmTitle)
        val b = normStrict(saavnTitle)
        return a.isNotEmpty() && a == b
    }

    private fun fetchDirectYtAudio(videoId: String): String? {
        return try {
            val payload = JSONObject()
                .put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", "ANDROID")
                            .put("clientVersion", "19.29.37")
                            .put("androidSdkVersion", 34)
                            .put("hl", "en")
                            .put("gl", "IN")
                    )
                )
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)
            val c = URL(YT_PLAYER_API).openConnection() as HttpURLConnection
            c.connectTimeout = 12000
            c.readTimeout = 12000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip")
            c.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (c.responseCode !in 200..299) return null
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val formats = JSONObject(body)
                .optJSONObject("streamingData")
                ?.optJSONArray("adaptiveFormats") ?: return null
            var bestUrl = ""
            var bestBitrate = -1
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val mime = f.optString("mimeType")
                if (!mime.startsWith("audio/mp4")) continue
                val u = f.optString("url")
                val br = f.optInt("bitrate", 0)
                if (u.isNotEmpty() && br > bestBitrate) {
                    bestBitrate = br
                    bestUrl = u
                }
            }
            bestUrl.ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    fun resolvePlayableUrl(track: Track, saavnBase: String, ytAddonBase: String): Pair<String, String>? {
        if (track.audioUrl.startsWith("http")) return track.audioUrl to track.source
        try {
            val q = URLEncoder.encode("${track.title} ${track.artist}".trim(), "UTF-8")
            val raw = getText("$saavnBase/api/search/songs?query=$q&limit=8")
            val root = JSONObject(raw)
            val arr = root.optJSONObject("data")?.optJSONArray("results")
                ?: root.optJSONArray("results") ?: JSONArray()

            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val sTitle = item.optString("name").ifEmpty { item.optString("title") }
                if (!titleMatches(track.title, sTitle)) continue

                val dur = item.optString("duration").toIntOrNull() ?: item.optInt("duration", 0)
                if (track.durationSec > 0 && dur > 0 && abs(dur - track.durationSec) > 3) continue

                val dls = item.optJSONArray("downloadUrl") ?: continue
                var best = ""
                for (d in 0 until dls.length()) {
                    val o = dls.optJSONObject(d) ?: continue
                    val u = o.optString("url").ifEmpty { o.optString("link") }
                    if (o.optString("quality") == "320kbps" && u.isNotEmpty()) {
                        best = u
                        break
                    }
                    if (best.isEmpty() && u.isNotEmpty()) best = u
                }
                if (best.isNotEmpty()) return best to "saavn"
            }
        } catch (_: Exception) {
        }

        if (ytAddonBase.isNotBlank() && track.id.isNotEmpty()) {
            try {
                val idEnc = URLEncoder.encode(track.id, "UTF-8")
                val raw = getText("$ytAddonBase/resolve?id=$idEnc")
                val u = JSONObject(raw).optString("audioUrl")
                if (u.isNotEmpty()) return u to "yt"
            } catch (_: Exception) {
            }
        }

        if (track.id.isNotEmpty()) {
            fetchDirectYtAudio(track.id)?.let { return it to "yt" }
        }
        return null
    }
}
