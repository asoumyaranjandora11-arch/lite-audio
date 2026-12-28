package com.liteaudio.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.Executors

object PlayerState {
    const val LOOP_OFF = 0
    const val LOOP_ALL = 1
    const val LOOP_ONE = 2

    var queue: MutableList<Track> = mutableListOf()
    var index: Int = -1
    var current: Track? = null
    var isPlaying: Boolean = false
    var isPreparing: Boolean = false
    var loopMode: Int = LOOP_ALL
    var onStateChanged: (() -> Unit)? = null
    var onTrackStarted: ((Track) -> Unit)? = null

    fun cycleLoopMode(): Int {
        loopMode = (loopMode + 1) % 3
        onStateChanged?.invoke()
        return loopMode
    }
}

class PlaybackService : Service() {

    private var player: MediaPlayer? = null
    private val resolver = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var requestToken = 0

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "LiteAudio Playback",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_INDEX -> {
                val idx = intent.getIntExtra("index", 0)
                if (idx in PlayerState.queue.indices) {
                    PlayerState.index = idx
                    startTrack(PlayerState.queue[idx])
                }
            }
            ACTION_TOGGLE -> togglePlayPause()
            ACTION_NEXT -> stepTrack(1, wrap = true)
            ACTION_PREV -> stepTrack(-1, wrap = true)
            ACTION_STOP -> {
                requestToken++
                player?.release()
                player = null
                PlayerState.isPlaying = false
                PlayerState.isPreparing = false
                PlayerState.onStateChanged?.invoke()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun markUnavailable(track: Track) {
        player?.release()
        player = null
        val failedTrack = track.copy(source = "Unavailable")
        PlayerState.current = failedTrack
        PlayerState.isPreparing = false
        PlayerState.isPlaying = false
        PlayerState.onStateChanged?.invoke()
        showNotification(failedTrack, false)
    }

    private fun startTrack(track: Track) {
        val token = ++requestToken
        player?.release()
        player = null
        PlayerState.current = track
        PlayerState.isPlaying = false
        PlayerState.isPreparing = true
        PlayerState.onTrackStarted?.invoke(track)
        PlayerState.onStateChanged?.invoke()
        showNotification(track, false)

        val prefs = getSharedPreferences("lite_audio_prefs", Context.MODE_PRIVATE)
        val defaultSaavn = "https://" + "jiosaavn-api." + "asoumyaranjandora47.workers.dev"
        val saavnBase = prefs.getString("saavn_base", defaultSaavn)?.trim()?.trimEnd('/')
            .takeUnless { it.isNullOrEmpty() } ?: defaultSaavn
        val ytBase = prefs.getString("yt_addon", "")?.trim()?.trimEnd('/') ?: ""

        resolver.execute {
            val resolved = YtmHelper.resolvePlayableUrl(track, saavnBase, ytBase)
            main.post {
                if (token != requestToken) return@post
                if (resolved == null || resolved.first.isBlank()) {
                    markUnavailable(track)
                    return@post
                }
                val (url, usedSource) = resolved
                val activeTrack = track.copy(source = usedSource)
                PlayerState.current = activeTrack
                PlayerState.onStateChanged?.invoke()

                try {
                    player = MediaPlayer().apply {
                        setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .build()
                        )
                        setDataSource(url)
                        setOnPreparedListener {
                            if (token != requestToken) return@setOnPreparedListener
                            it.start()
                            PlayerState.isPreparing = false
                            PlayerState.isPlaying = true
                            PlayerState.onStateChanged?.invoke()
                            showNotification(activeTrack, true)
                        }
                        setOnCompletionListener {
                            if (token != requestToken) return@setOnCompletionListener
                            onTrackCompleted()
                        }
                        setOnErrorListener { _, _, _ ->
                            if (token == requestToken) {
                                markUnavailable(activeTrack)
                            }
                            true
                        }
                        prepareAsync()
                    }
                } catch (_: Exception) {
                    markUnavailable(activeTrack)
                }
            }
        }
    }

    private fun onTrackCompleted() {
        if (PlayerState.queue.isEmpty()) return
        when (PlayerState.loopMode) {
            PlayerState.LOOP_ONE -> {
                val idx = PlayerState.index
                if (idx in PlayerState.queue.indices) {
                    startTrack(PlayerState.queue[idx])
                }
            }
            PlayerState.LOOP_ALL -> stepTrack(1, wrap = true)
            else -> {
                if (PlayerState.index + 1 < PlayerState.queue.size) {
                    stepTrack(1, wrap = false)
                } else {
                    PlayerState.isPlaying = false
                    PlayerState.onStateChanged?.invoke()
                    PlayerState.current?.let { showNotification(it, false) }
                }
            }
        }
    }

    private fun togglePlayPause() {
        val p = player ?: return
        val t = PlayerState.current ?: return
        if (PlayerState.isPreparing) return
        if (p.isPlaying) {
            p.pause()
            PlayerState.isPlaying = false
        } else {
            p.start()
            PlayerState.isPlaying = true
        }
        PlayerState.onStateChanged?.invoke()
        showNotification(t, PlayerState.isPlaying)
    }

    private fun stepTrack(delta: Int, wrap: Boolean) {
        if (PlayerState.queue.isEmpty()) return
        val size = PlayerState.queue.size
        val next = PlayerState.index + delta
        if (!wrap && next !in 0 until size) return
        PlayerState.index = (next + size) % size
        startTrack(PlayerState.queue[PlayerState.index])
    }

    private fun actionPending(action: String, reqCode: Int): PendingIntent {
        val i = Intent(this, PlaybackService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            reqCode,
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showNotification(track: Track, playing: Boolean) {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val sub = if (track.album.isNotEmpty()) "${track.artist} • ${track.album}" else track.artist
        val notif = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(track.title)
            .setContentText(sub)
            .setContentIntent(openApp)
            .setOngoing(playing)
            .addAction(android.R.drawable.ic_media_previous, "Prev", actionPending(ACTION_PREV, 1))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play",
                actionPending(ACTION_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Next", actionPending(ACTION_NEXT, 3))
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onDestroy() {
        requestToken++
        player?.release()
        player = null
        resolver.shutdownNow()
        PlayerState.isPlaying = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "liteaudio_channel"
        const val NOTIF_ID = 101
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val sub = if (track.album.isNotEmpty()) "${track.artist} • ${track.album}" else track.artist
        val notif = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(track.title)
            .setContentText(sub)
            .setContentIntent(openApp)
            .setOngoing(playing)
            .addAction(android.R.drawable.ic_media_previous, "Prev", actionPending(ACTION_PREV, 1))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play",
                actionPending(ACTION_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Next", actionPending(ACTION_NEXT, 3))
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onDestroy() {
        requestToken++
        player?.release()
        player = null
        resolver.shutdownNow()
        PlayerState.isPlaying = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "liteaudio_channel"
        const val NOTIF_ID = 101

            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val sub = if (track.album.isNotEmpty()) "${track.artist} • ${track.album}" else track.artist
        val notif = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(track.title)
            .setContentText(sub)
            .setContentIntent(openApp)
            .setOngoing(playing)
            .addAction(android.R.drawable.ic_media_previous, "Prev", actionPending(ACTION_PREV, 1))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play",
                actionPending(ACTION_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Next", actionPending(ACTION_NEXT, 3))
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onDestroy() {
        requestToken++
        player?.release()
        player = null
        resolver.shutdownNow()
        PlayerState.isPlaying = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "liteaudio_channel"
        const val NOTIF_ID = 101
        const val ACTION_PLAY_INDEX = "com.liteaudio.PLAY_INDEX"
        const val ACTION_TOGGLE = "com.liteaudio.TOGGLE"
        const val ACTION_NEXT = "com.liteaudio.NEXT"
        const val ACTION_PREV = "com.liteaudio.PREV"
        const val ACTION_STOP = "com.liteaudio.STOP"
    }
}

