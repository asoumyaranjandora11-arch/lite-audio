package com.liteaudio.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val imageUrl: String,
    val audioUrl: String,
    val source: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationSec", durationSec)
        put("imageUrl", imageUrl)
        put("audioUrl", audioUrl)
        put("source", source)
    }

    companion object {
        fun fromJson(o: JSONObject): Track = Track(
            id = o.optString("id"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            album = o.optString("album"),
            durationSec = o.optInt("durationSec", 0),
            imageUrl = o.optString("imageUrl"),
            audioUrl = o.optString("audioUrl"),
            source = o.optString("source", "saavn")
        )
    }
}

class MainActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("lite_audio_prefs", Context.MODE_PRIVATE) }

    private var player: MediaPlayer? = null
    private val queue = mutableListOf<Track>()
    private var queueIndex = -1
    private var currentTrack: Track? = null
    private var activeTab = "history"
    private var showingSearch = false
    private val searchResults = mutableListOf<Track>()

    private lateinit var historyTab: TextView
    private lateinit var libraryTab: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var coverView: ImageView
    private lateinit var nowTitle: TextView
    private lateinit var nowMeta: TextView
    private lateinit var playBtn: Button
    private lateinit var likeBtn: Button

        private fun defaultSaavnBase(): String =
        "https://" + "jiosaavn-api." + "asoumyaranjandora47.workers.dev"


    private fun saavnBase(): String =
        prefs.getString("saavn_base", defaultSaavnBase())?.trim()?.trimEnd('/')
            .takeUnless { it.isNullOrEmpty() } ?: defaultSaavnBase()

    private fun ytAddonBase(): String =
        prefs.getString("yt_addon", "")?.trim()?.trimEnd('/') ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 36, 24, 24)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val searchInput = EditText(this).apply {
            hint = "Search song or artist..."
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val searchBtn = Button(this).apply { text = "Go" }
        val settingsBtn = Button(this).apply { text = "Set" }

        topBar.addView(searchInput)
        topBar.addView(searchBtn)
        topBar.addView(settingsBtn)
        root.addView(topBar)

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 12, 0, 12)
        }

        historyTab = TextView(this).apply {
            text = "History"
            textSize = 16f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        libraryTab = TextView(this).apply {
            text = "Library"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        tabs.addView(historyTab)
        tabs.addView(libraryTab)
        root.addView(tabs)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        val nowBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 16, 0, 8)
        }

        coverView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(128, 128).apply {
                rightMargin = 16
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }

        val metaCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        nowTitle = TextView(this).apply {
            text = "Nothing playing"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        nowMeta = TextView(this).apply {
            text = ""
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        metaCol.addView(nowTitle)
        metaCol.addView(nowMeta)

        likeBtn = Button(this).apply { text = "+" }
        playBtn = Button(this).apply { text = "Play" }
        val nextBtn = Button(this).apply { text = "Next" }

        nowBar.addView(coverView)
        nowBar.addView(metaCol)
        nowBar.addView(likeBtn)
        nowBar.addView(playBtn)
        nowBar.addView(nextBtn)
        root.addView(nowBar)

        setContentView(root)

        searchBtn.setOnClickListener {
            val q = searchInput.text.toString().trim()
            if (q.isNotEmpty()) runSearch(q)
        }

        settingsBtn.setOnClickListener { openSettingsDialog() }

        historyTab.setOnClickListener {
            showingSearch = false
            activeTab = "history"
            updateTabStyle()
            renderList()
        }

        libraryTab.setOnClickListener {
            showingSearch = false
            activeTab = "library"
            updateTabStyle()
            renderList()
        }

        likeBtn.setOnClickListener {
            currentTrack?.let { t ->
                toggleLike(t)
                if (!showingSearch && activeTab == "library") renderList()
            }
        }

        playBtn.setOnClickListener {
            val p = player ?: return@setOnClickListener
            if (p.isPlaying) {
                p.pause()
                playBtn.text = "Play"
            } else {
                p.start()
                playBtn.text = "Pause"
            }
        }

                nowTitle.setOnClickListener { openLyricsDialog() }
        coverView.setOnClickListener { openLyricsDialog() }


        renderList()
    }

    private fun updateTabStyle() {
        historyTab.setTypeface(null, if (activeTab == "history") Typeface.BOLD else Typeface.NORMAL)
        libraryTab.setTypeface(null, if (activeTab == "library") Typeface.BOLD else Typeface.NORMAL)
    }
    private fun httpGet(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000
        conn.readTimeout = 12000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) LiteAudio/0.1")
        conn.setRequestProperty("Accept", "application/json")
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw RuntimeException("HTTP $code: ${body.take(120)}")
        return body
    }

    private fun pickMediaUrl(o: JSONObject?): String =
        if (o == null) "" else o.optString("url").ifEmpty { o.optString("link") }

    private fun cleanHtml(s: String): String =
        android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString()

    private fun runSearch(query: String) {
        showingSearch = true
        listContainer.removeAllViews()
        listContainer.addView(TextView(this).apply {
            text = "Searching..."
            setPadding(0, 16, 0, 16)
        })

        io.execute {
            val found = mutableListOf<Track>()
            var lastError = ""
            try {
                val enc = URLEncoder.encode(query, "UTF-8")
                val raw = httpGet("${saavnBase()}/api/search/songs?query=$enc&limit=10")
                val root = JSONObject(raw)
                val arr = root.optJSONObject("data")?.optJSONArray("results")
                    ?: root.optJSONArray("results") ?: JSONArray()

                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val title = cleanHtml(item.optString("name").ifEmpty { item.optString("title") })
                    val album = cleanHtml(
                        item.optJSONObject("album")?.optString("name") ?: item.optString("album")
                    )
                    val pArr = item.optJSONObject("artists")?.optJSONArray("primary")
                    val names = mutableListOf<String>()
                    if (pArr != null) {
                        for (a in 0 until pArr.length()) {
                            val n = pArr.optJSONObject(a)?.optString("name").orEmpty()
                            if (n.isNotEmpty()) names.add(n)
                        }
                    }
                    val artist = if (names.isNotEmpty()) names.joinToString(", ") else item.optString("primaryArtists")
                    val imgs = item.optJSONArray("image")
                    val imgUrl = if (imgs != null && imgs.length() > 0) pickMediaUrl(imgs.optJSONObject(imgs.length() - 1)) else ""
                    val dls = item.optJSONArray("downloadUrl")
                    var audioUrl = ""
                    if (dls != null) {
                        for (d in 0 until dls.length()) {
                            val o = dls.optJSONObject(d) ?: continue
                            val u = pickMediaUrl(o)
                            if (o.optString("quality") == "320kbps" && u.isNotEmpty()) {
                                audioUrl = u
                                break
                            }
                            if (audioUrl.isEmpty() && u.isNotEmpty()) audioUrl = u
                        }
                    }
                    if (title.isNotEmpty() && audioUrl.isNotEmpty()) {
                        found.add(Track(item.optString("id"), title, artist, album, item.optInt("duration", 0), imgUrl, audioUrl, "saavn"))
                    }
                }
                if (found.isEmpty()) lastError = "Parsed 0 tracks (len=${raw.length})"
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
            }

            if (found.isEmpty() && ytAddonBase().isNotEmpty()) {
                try {
                    val enc = URLEncoder.encode(query, "UTF-8")
                    val arr = JSONArray(httpGet("${ytAddonBase()}/search?q=$enc"))
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val u = o.optString("audioUrl")
                        if (u.isNotEmpty()) {
                            found.add(Track(o.optString("id"), o.optString("title"), o.optString("artist"), o.optString("album"), o.optInt("duration", 0), o.optString("imageUrl"), u, "yt"))
                        }
                    }
                } catch (e: Exception) {
                    lastError += " | YT: ${e.message}"
                }
            }

            main.post {
                searchResults.clear()
                searchResults.addAll(found)
                renderList()
                if (found.isEmpty() && lastError.isNotEmpty()) {
                    listContainer.addView(TextView(this).apply {
                        text = lastError
                        textSize = 12f
                        setPadding(0, 8, 0, 8)
                    })
                }
            }
        }
    }
    private fun renderList() {
        listContainer.removeAllViews()

        if (showingSearch) {
            if (searchResults.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "No results found."
                    setPadding(0, 16, 0, 16)
                })
                return
            }
            addTrackRows(searchResults)
            return
        }

        if (activeTab == "history") {
            val hist = loadList("history_json")
            if (hist.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "History khali hai. Upar search karke gaana chalao."
                    setPadding(0, 16, 0, 16)
                })
                return
            }
            addTrackRows(hist)
        } else {
            val importBtn = Button(this).apply {
                text = "Import Playlist (Spotify / Apple CSV lines)"
            }
            importBtn.setOnClickListener { openImportDialog() }
            listContainer.addView(importBtn)

            val likes = loadList("likes_json")
            if (likes.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "Koi liked track nahi hai. Play karte waqt '+' dabao."
                    setPadding(0, 16, 0, 16)
                })
                return
            }
            addTrackRows(likes)
        }
    }

    private fun addTrackRows(items: List<Track>) {
        items.forEachIndexed { idx, track ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8, 18, 8, 18)
            }
            row.addView(TextView(this).apply {
                text = track.title
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val sub = buildString {
                append(track.artist)
                if (track.album.isNotEmpty()) append(" • ${track.album}")
                append(" [${track.source}]")
            }
            row.addView(TextView(this).apply {
                text = sub
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.setOnClickListener {
                queue.clear()
                queue.addAll(items)
                queueIndex = idx
                playTrack(track)
            }
            listContainer.addView(row)
        }
    }

    private fun playTrack(track: Track) {
        currentTrack = track
        nowTitle.text = track.title
        nowMeta.text = if (track.album.isNotEmpty()) "${track.artist} • ${track.album}" else track.artist
        playBtn.text = "..."
        saveHistory(track)

        if (track.imageUrl.isNotEmpty()) {
            io.execute {
                try {
                    val bmp = URL(track.imageUrl).openStream().use { BitmapFactory.decodeStream(it) }
                    main.post {
                        if (currentTrack?.id == track.id && bmp != null) {
                            coverView.setImageBitmap(bmp)
                            coverView.visibility = View.VISIBLE
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } else {
            coverView.visibility = View.GONE
        }

        player?.release()
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            setDataSource(track.audioUrl)
            setOnPreparedListener {
                it.start()
                playBtn.text = "Pause"
            }
            setOnCompletionListener { playNext() }
            setOnErrorListener { _, _, _ ->
                Toast.makeText(this@MainActivity, "Stream error, next track...", Toast.LENGTH_SHORT).show()
                playNext()
                true
            }
            prepareAsync()
        }
    }

    private fun playNext() {
        if (queue.isEmpty()) return
        queueIndex = (queueIndex + 1) % queue.size
        playTrack(queue[queueIndex])
    }

    private fun loadList(key: String): MutableList<Track> {
        val raw = prefs.getString(key, "") ?: ""
        val out = mutableListOf<Track>()
        if (raw.isBlank()) return out
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Track.fromJson(o))
        }
        return out
    }

    private fun saveList(key: String, list: List<Track>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun saveHistory(track: Track) {
        val list = loadList("history_json").filterNot { it.id == track.id && it.source == track.source }.toMutableList()
        list.add(0, track)
        saveList("history_json", list.take(100))
    }

    private fun toggleLike(track: Track) {
        val list = loadList("likes_json")
        val exists = list.any { it.id == track.id && it.source == track.source }
        val updated = if (exists) {
            list.filterNot { it.id == track.id && it.source == track.source }
        } else {
            listOf(track) + list
        }
        saveList("likes_json", updated)
        Toast.makeText(this, if (exists) "Removed from Library" else "Saved to Library", Toast.LENGTH_SHORT).show()
    }

    private fun openSettingsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 8)
        }
        val saavnField = EditText(this).apply {
            hint = "Saavn API Base URL"
            setText(saavnBase())
        }
        val ytField = EditText(this).apply {
            hint = "YT Fallback Add-on URL (optional)"
            setText(ytAddonBase())
        }
        box.addView(saavnField)
        box.addView(ytField)

        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("saavn_base", saavnField.text.toString().trim())
                    .putString("yt_addon", ytField.text.toString().trim())
                    .apply()
                Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

        private fun openLyricsDialog() {
        val track = currentTrack ?: return
        val textView = TextView(this).apply {
            text = "Loading lyrics..."
            textSize = 15f
            setPadding(32, 24, 32, 24)
        }
        val scroll = ScrollView(this).apply { addView(textView) }
        AlertDialog.Builder(this)
            .setTitle(track.title)
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()

        io.execute {
            val result = try {
                val q = URLEncoder.encode("${track.title} ${track.artist}", "UTF-8")
                val lrclibHost = "https://" + "lrclib.net"
                val raw = httpGet("$lrclibHost/api/search?q=$q")
                val arr = JSONArray(raw)
                if (arr.length() == 0) {
                    "Lyrics nahi mile."
                } else {
                    val best = arr.optJSONObject(0)
                    val synced = best?.optString("syncedLyrics").orEmpty()
                    val plain = best?.optString("plainLyrics").orEmpty()
                    synced.ifBlank { plain.ifBlank { "Lyrics nahi mile." } }
                }
            } catch (e: Exception) {
                "Lyrics error: ${e.message}"
            }
            main.post { textView.text = result }
        }
    }

    private fun openImportDialog() {
        val input = EditText(this).apply {
            hint = "Har line par: Song - Artist"
            minLines = 5
        }
        AlertDialog.Builder(this)
            .setTitle("Import Playlist Lines")
            .setView(input)
            .setPositiveButton("Import All") { _, _ ->
                val lines = input.text.toString()
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (lines.isNotEmpty()) importLinesBatch(lines)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun importLinesBatch(lines: List<String>) {
        Toast.makeText(this, "Importing ${lines.size} tracks...", Toast.LENGTH_SHORT).show()
        io.execute {
            val matched = mutableListOf<Track>()
            for (line in lines) {
                try {
                    val enc = URLEncoder.encode(line, "UTF-8")
                    val raw = httpGet("${saavnBase()}/api/search/songs?query=$enc&limit=1")
                    val root = JSONObject(raw)
                    val arr = root.optJSONObject("data")?.optJSONArray("results")
                        ?: root.optJSONArray("results") ?: JSONArray()
                    val item = arr.optJSONObject(0) ?: continue
                    val title = cleanHtml(item.optString("name").ifEmpty { item.optString("title") })
                    val album = cleanHtml(
                        item.optJSONObject("album")?.optString("name") ?: item.optString("album")
                    )
                    val pArr = item.optJSONObject("artists")?.optJSONArray("primary")
                    val names = mutableListOf<String>()
                    if (pArr != null) {
                        for (a in 0 until pArr.length()) {
                            val n = pArr.optJSONObject(a)?.optString("name").orEmpty()
                            if (n.isNotEmpty()) names.add(n)
                        }
                    }
                    val artist = if (names.isNotEmpty()) names.joinToString(", ") else item.optString("primaryArtists")
                    val imgs = item.optJSONArray("image")
                    val imgUrl = if (imgs != null && imgs.length() > 0) pickMediaUrl(imgs.optJSONObject(imgs.length() - 1)) else ""
                    val dls = item.optJSONArray("downloadUrl")
                    var audioUrl = ""
                    if (dls != null) {
                        for (d in 0 until dls.length()) {
                            val o = dls.optJSONObject(d) ?: continue
                            val u = pickMediaUrl(o)
                            if (o.optString("quality") == "320kbps" && u.isNotEmpty()) {
                                audioUrl = u
                                break
                            }
                            if (audioUrl.isEmpty() && u.isNotEmpty()) audioUrl = u
                        }
                    }
                    if (title.isNotEmpty() && audioUrl.isNotEmpty()) {
                        matched.add(Track(item.optString("id"), title, artist, album, item.optInt("duration", 0), imgUrl, audioUrl, "saavn"))
                    }
                } catch (_: Exception) {
                }
            }
            main.post {
                if (matched.isNotEmpty()) {
                    val existing = loadList("likes_json")
                    val merged = (matched + existing).distinctBy { "${it.source}:${it.id}" }
                    saveList("likes_json", merged)
                    queue.clear()
                    queue.addAll(matched)
                    queueIndex = 0
                    showingSearch = false
                    activeTab = "library"
                    updateTabStyle()
                    renderList()
                }
                Toast.makeText(this, "Imported ${matched.size}/${lines.size}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroy() {
        player?.release()
        io.shutdownNow()
        super.onDestroy()
    }
}
