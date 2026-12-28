package com.liteaudio.app

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Html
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
            sendServiceAction(PlaybackService.ACTION_TOGGLE)
        }

        nextBtn.setOnClickListener {
            sendServiceAction(PlaybackService.ACTION_NEXT)
        }

        nowTitle.setOnClickListener { openFullPlayer() }
        coverView.setOnClickListener { openFullPlayer() }

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }

        PlayerState.onTrackStarted = { t ->
            main.post {
                currentTrack = t
                saveHistory(t)
                syncNowBar()
            }
        }
        PlayerState.onStateChanged = {
            main.post { syncNowBar() }
        }

        syncNowBar()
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
        Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString()

    private fun parseSaavnTracks(raw: String): List<Track> {
        val out = mutableListOf<Track>()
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
                out.add(Track(item.optString("id"), title, artist, album, item.optInt("duration", 0), imgUrl, audioUrl, "saavn"))
            }
        }
        return out
    }
        private fun runSearch(query: String) {
        showingSearch = true
        listContainer.removeAllViews()
        listContainer.addView(TextView(this).apply {
            text = "Searching YTM..."
            setPadding(0, 16, 0, 16)
        })

        io.execute {
            val found = mutableListOf<Track>()
            var lastError = ""
            try {
                val cookie = prefs.getString("ytm_cookie", "") ?: ""
                found.addAll(YtmHelper.searchYtm(query, cookie))
                if (found.isEmpty()) lastError = "YTM returned 0 songs"
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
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
                        addTrackRows(hist)
        } else {
            val ytmRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val loginBtn = Button(this).apply {
                text = "YTM Login"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val syncBtn = Button(this).apply {
                text = "YTM Playlists"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            loginBtn.setOnClickListener { openYtmLoginDialog() }
            syncBtn.setOnClickListener { loadYtmPlaylists() }
            ytmRow.addView(loginBtn)
            ytmRow.addView(syncBtn)
            listContainer.addView(ytmRow)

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
                PlayerState.queue = queue.toMutableList()
                sendServiceAction(PlaybackService.ACTION_PLAY_INDEX, idx)
            }
            listContainer.addView(row)
        }
    }

    private fun sendServiceAction(action: String, index: Int = -1) {
        val i = Intent(this, PlaybackService::class.java).apply {
            this.action = action
            if (index >= 0) putExtra("index", index)
        }
        if (Build.VERSION.SDK_INT >= 26 && action == PlaybackService.ACTION_PLAY_INDEX) {
            startForegroundService(i)
        } else {
            startService(i)
        }
    }

    private fun syncNowBar() {
        val t = PlayerState.current ?: return
        currentTrack = t
        nowTitle.text = t.title
        nowMeta.text = if (t.album.isNotEmpty()) "${t.artist} • ${t.album}" else t.artist
        playBtn.text = when {
            PlayerState.isPreparing -> "..."
            PlayerState.isPlaying -> "Pause"
            else -> "Play"
        }
        if (t.imageUrl.isNotEmpty()) {
            io.execute {
                try {
                    val bmp = URL(t.imageUrl).openStream().use { BitmapFactory.decodeStream(it) }
                    main.post {
                        if (PlayerState.current?.id == t.id && bmp != null) {
                            coverView.setImageBitmap(bmp)
                            coverView.visibility = View.VISIBLE
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun openFullPlayer() {
        val track = PlayerState.current ?: return
        val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(40, 56, 40, 40)
        }
        val bigCover = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(420, 420)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val titleTv = TextView(this).apply {
            text = track.title
            textSize = 20f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 24, 0, 6)
        }
        val metaTv = TextView(this).apply {
            text = if (track.album.isNotEmpty()) "${track.artist} • ${track.album}" else track.artist
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 20)
        }
        val lyricsTv = TextView(this).apply {
            text = "Loading lyrics..."
            textSize = 14f
            setPadding(8, 12, 8, 12)
        }
        val lyrScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(lyricsTv)
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        }
        val prevB = Button(this).apply { text = "Prev" }
        val togB = Button(this).apply { text = if (PlayerState.isPlaying) "Pause" else "Play" }
        val nextB = Button(this).apply { text = "Next" }
        val closeB = Button(this).apply { text = "Close" }

        prevB.setOnClickListener { sendServiceAction(PlaybackService.ACTION_PREV) }
        togB.setOnClickListener {
            sendServiceAction(PlaybackService.ACTION_TOGGLE)
            togB.text = if (PlayerState.isPlaying) "Play" else "Pause"
        }
        nextB.setOnClickListener { sendServiceAction(PlaybackService.ACTION_NEXT) }
        closeB.setOnClickListener { dialog.dismiss() }

        controls.addView(prevB)
        controls.addView(togB)
        controls.addView(nextB)
        controls.addView(closeB)
        box.addView(bigCover)
        box.addView(titleTv)
        box.addView(metaTv)
        box.addView(lyrScroll)
        box.addView(controls)
        dialog.setContentView(box)
        dialog.show()

        io.execute {
            if (track.imageUrl.isNotEmpty()) {
                try {
                    val bmp = URL(track.imageUrl).openStream().use { BitmapFactory.decodeStream(it) }
                    main.post { if (bmp != null) bigCover.setImageBitmap(bmp) }
                } catch (_: Exception) {
                }
            }
            val lyr = try {
                val q = URLEncoder.encode("${track.title} ${track.artist}", "UTF-8")
                val raw = httpGet("https://" + "lrclib.net/api/search?q=$q")
                val arr = JSONArray(raw)
                val first = arr.optJSONObject(0)
                first?.optString("syncedLyrics").orEmpty()
                    .ifBlank { first?.optString("plainLyrics").orEmpty() }
                    .ifBlank { "Lyrics nahi mile." }
            } catch (e: Exception) {
                "Lyrics error: ${e.message}"
            }
            main.post { lyricsTv.text = lyr }
        }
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
        val list = loadList("history_json")
            .filterNot { it.id == track.id && it.source == track.source }
            .toMutableList()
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
                    parseSaavnTracks(raw).firstOrNull()?.let { matched.add(it) }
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
    private fun openYtmLoginDialog() {
        val origin = "https://" + "music." + "youtube.com"
        val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val saveBar = Button(this).apply { text = "Save Login & Close" }
        val web = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            webViewClient = android.webkit.WebViewClient()
            loadUrl(origin)
        }
        saveBar.setOnClickListener {
            val cookie = android.webkit.CookieManager.getInstance().getCookie(origin).orEmpty()
            if (cookie.isNotBlank()) {
                prefs.edit().putString("ytm_cookie", cookie).apply()
                Toast.makeText(this, "YTM login saved locally", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Pehle sign in complete karo", Toast.LENGTH_SHORT).show()
            }
            dialog.dismiss()
        }
        root.addView(saveBar)
        root.addView(web)
        dialog.setContentView(root)
        dialog.show()
    }

    private fun loadYtmPlaylists() {
        val cookie = prefs.getString("ytm_cookie", "") ?: ""
        if (cookie.isBlank()) {
            Toast.makeText(this, "Pehle YTM Login dabao", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Loading YTM playlists...", Toast.LENGTH_SHORT).show()
        io.execute {
            try {
                val lists = YtmHelper.fetchPlaylists(cookie)
                main.post {
                    if (lists.isEmpty()) {
                        Toast.makeText(this, "Koi playlist nahi mili", Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    val names = lists.map { it.second }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("YTM Playlists")
                        .setItems(names) { _, which ->
                            val (bid, title) = lists[which]
                            Toast.makeText(this, "Loading $title...", Toast.LENGTH_SHORT).show()
                            io.execute {
                                try {
                                    val tracks = YtmHelper.fetchPlaylistTracks(bid, cookie)
                                    main.post {
                                        if (tracks.isEmpty()) {
                                            Toast.makeText(this, "Playlist khali hai", Toast.LENGTH_SHORT).show()
                                            return@post
                                        }
                                        searchResults.clear()
                                        searchResults.addAll(tracks)
                                        showingSearch = true
                                        renderList()
                                    }
                                } catch (e: Exception) {
                                    main.post {
                                        Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                        .setNegativeButton("Close", null)
                        .show()
                }
            } catch (e: Exception) {
                main.post {
                    Toast.makeText(this, "Playlist error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        PlayerState.onTrackStarted = null
        PlayerState.onStateChanged = null
        io.shutdownNow()
        super.onDestroy()
    }
}
