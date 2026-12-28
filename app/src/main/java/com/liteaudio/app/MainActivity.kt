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

    private fun defaultSaavnBase(): String = "https://" + "saavn.sumit.co"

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

        nextBtn.setOnClickListener { playNext() }

        renderList()
    }

    private fun updateTabStyle() {
        historyTab.setTypeface(null, if (activeTab == "history") Typeface.BOLD else Typeface.NORMAL)
        libraryTab.setTypeface(null, if (activeTab == "library") Typeface.BOLD else Typeface.NORMAL)
    }

    private fun httpGet(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.requestMethod = "GET"
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun runSearch(query: String) {
        showingSearch = true
        listContainer.removeAllViews()
        listContainer.addView(TextView(this).apply {
            text = "Searching..."
            setPadding(0, 16, 0, 16)
        })

        io.execute {
            val found = mutableListOf<Track>()
            try {
                val enc = URLEncoder.encode(query, "UTF-8")
                val raw = httpGet("${saavnBase()}/api/search/songs?query=$enc&limit=10")
                val results = JSONObject(raw)
                    .optJSONObject("data")
                    ?.optJSONArray("results") ?: JSONArray()

                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    val title = item.optString("name")
                    val album = item.optJSONObject("album")?.optString("name") ?: ""
                    val duration = item.optInt("duration", 0)

                    val artistsArr = item.optJSONObject("artists")?.optJSONArray("primary")
                    val artistNames = mutableListOf<String>()
                    if (artistsArr != null) {
                        for (a in 0 until artistsArr.length()) {
                            val n = artistsArr.optJSONObject(a)?.optString("name").orEmpty()
                            if (n.isNotEmpty()) artistNames.add(n)
                        }
                    }

                    val images = item.optJSONArray("image")
                    var imgUrl = ""
