package com.example.webedge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import android.util.Log
import com.google.mlkit.nl.languageid.LanguageIdentification
import java.util.Locale

/** Native media session for local TTS; no Activity/WebView reference or persistent article data. */
class ReaderSpeechService : Service() {
    internal data class Request(val url: String, val title: String, val text: String, val languageHint: String = "")
    internal data class Status(val url: String, val playing: Boolean, val speed: Float)
    companion object {
        private const val TAG = "SummitReaderSpeech"
        private const val GOOGLE_TTS = "com.google.android.tts"

        /** Only tests whether the Google service is visible/enabled, not whether it can speak. */
        internal fun googleEngineAvailable(context: Context): Boolean =
            context.packageManager.queryIntentServices(
                Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).setPackage(GOOGLE_TTS),
                PackageManager.ResolveInfoFlags.of(0L)
            ).any { it.serviceInfo?.enabled == true && it.serviceInfo?.applicationInfo?.enabled == true }

        internal fun googleEngineIssue(context: Context): String? = runCatching {
            if (googleEngineAvailable(context)) null
            else "Google TTS chưa cài hoặc bị tắt. Kiểm tra cài đặt (RS10)."
        }.getOrElse { "Không kiểm tra được Google TTS (RS10)." }
        private const val START = "reader.speech.START"
        private const val PLAY = "reader.speech.PLAY"
        private const val PAUSE = "reader.speech.PAUSE"
        private const val NEXT = "reader.speech.NEXT"
        private const val PREVIOUS = "reader.speech.PREVIOUS"
        private const val STOP = "reader.speech.STOP"
        private const val SPEED = "reader.speech.SPEED"
        private const val CHANNEL = "summit_reader_speech"
        private const val ID = 0x5EAE
        private var pending: Request? = null
        internal var status: Status? = null
            private set
        internal fun start(context: Context, request: Request): Boolean {
            pending = request
            return runCatching {
                context.startForegroundService(Intent(context, ReaderSpeechService::class.java).setAction(START))
                true
            }.getOrElse { pending = null; Log.w(TAG, "RS01 start: ${it.javaClass.simpleName}"); false }
        }
        internal fun toggle(context: Context) = send(context, if (status?.playing == true) PAUSE else PLAY)
        internal fun speed(context: Context) = send(context, SPEED)
        internal fun stop(context: Context) {
            pending = null
            context.stopService(Intent(context, ReaderSpeechService::class.java))
        }
        private fun send(context: Context, action: String) {
            if (status != null) runCatching { context.startService(Intent(context, ReaderSpeechService::class.java).setAction(action)) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val audio by lazy { requireNotNull(getSystemService(AudioManager::class.java)) }
    private val manager by lazy { requireNotNull(getSystemService(NotificationManager::class.java)) }
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
            .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener({ change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS) finish()
                else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) pause()
            }, main).build()
    }
    private var hasFocus = false
    private lateinit var session: MediaSession
    private var tts: TextToSpeech? = null
    private var request: Request? = null
    private var queue: ReaderSpeechQueue? = null
    private var playing = false
    private var ready = false
    private var foreground = false
    private var speed = 1f
    private var generation = 0L
    private var serial = 0L
    private var utterance: String? = null
    private var rangeBase = 0
    private var dead = false
    private val pauseTimeout = Runnable { finish() }
    private var initializingGoogle = false
    private val startupTimeout = Runnable {
        fail(if (initializingGoogle) "Google TTS không phản hồi. Kiểm tra cài đặt (RS12)."
            else "Quá thời gian chuẩn bị giọng đọc (RS02)")
    }
    private val utteranceTimeout = Runnable { fail("Giọng đọc không phản hồi (RS07)") }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { pause() }
    }

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Đọc bài viết", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        session = MediaSession(this, "SummitReader").apply {
            setSessionActivity(openApp())
            setPlaybackToLocal(attrs)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onStop() = finish()
                override fun onSkipToNext() = skip(true)
                override fun onSkipToPrevious() = skip(false)
                override fun onSetPlaybackSpeed(value: Float) { changeSpeed(value) }
            }, main)
        }
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED)
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> {
                Log.i(TAG, "RS_SERVICE: start received")
                val next = pending.also { pending = null }
                if (next == null) { if (request == null) finish() }
                else begin(next)
            }
            PLAY -> play()
            PAUSE -> pause()
            NEXT -> skip(true)
            PREVIOUS -> skip(false)
            STOP -> finish()
            SPEED -> {
                val speeds = listOf(.75f, 1f, 1.25f, 1.5f, 2f)
                changeSpeed(speeds[(speeds.indexOf(speed) + 1) % speeds.size])
            }
            else -> if (request == null) finish()
        }
        return START_NOT_STICKY
    }

    private fun begin(value: Request) {
        generation++
        val token = generation
        main.removeCallbacks(pauseTimeout)
        main.removeCallbacks(startupTimeout)
        cancelUtterance()
        tts?.shutdown(); tts = null
        releaseFocus()
        request = value; queue = null; ready = false; playing = true; speed = 1f
        initializingGoogle = false
        ReaderLiveUpdate.cancel(this)
        session.isActive = true
        if (!publish(true)) return
        googleEngineIssue(this)?.let { fail(it); return }
        main.postDelayed(startupTimeout, 25000L)
        Log.d(TAG, "Preparing local language identification")
        // The unbundled language model may not have been downloaded yet. Only use an explicit
        // language hint from Reader/HTML when ML Kit cannot return a usable language.
        val identifier = runCatching { LanguageIdentification.getClient() }.getOrElse {
            prepareVoice(value, token, null); return
        }
        val task = runCatching { identifier.identifyLanguage(value.text.take(4000)) }.getOrElse {
            identifier.close(); prepareVoice(value, token, null); return
        }
        task.addOnCompleteListener { result ->
            identifier.close()
            main.post {
                if (!dead && token == generation && request != null) {
                    prepareVoice(value, token, if (result.isSuccessful) result.result else null)
                }
            }
        }
    }

    private fun prepareVoice(value: Request, token: Long, detected: String?) {
        fun validLocale(tag: String?): Locale? = tag?.takeIf { it.isNotBlank() }
            ?.let { Locale.forLanguageTag(it.replace('_', '-')) }
            ?.takeIf { it.language.isNotBlank() && it.language != "und" }
        val locale = validLocale(detected) ?: validLocale(value.languageHint)
        if (locale == null) { fail("Chưa nhận diện được ngôn ngữ bài viết. Kiểm tra model ML Kit (RS03)"); return }
        queue = ReaderSpeechQueue(value.text, locale)
        if (queue?.finished != false) { fail("Bài viết không có văn bản để đọc (RS03)"); return }
        Log.d(TAG, "Initializing Google TTS")
        initializingGoogle = true
        main.removeCallbacks(startupTimeout)
        main.postDelayed(startupTimeout, 25000L)
        try {
            tts = TextToSpeech(applicationContext, TextToSpeech.OnInitListener { result ->
                main.post {
                    if (!dead && token == generation && request != null) initVoice(result, locale)
                }
            }, GOOGLE_TTS)
        } catch (e: Exception) { fail("Không khởi tạo được Google TTS (RS12).") }
    }

    private fun initVoice(result: Int, locale: Locale) {
        val engine = tts ?: run { fail("Google TTS chưa sẵn sàng (RS12)."); return }
        main.removeCallbacks(startupTimeout)
        initializingGoogle = false
        // getDefaultEngine is public; it does not identify the actually bound engine.
        // Android may fall back from the requested engine. Require the known working
        // default configuration rather than silently reading through an OEM engine.
        val defaultEngine = runCatching { engine.defaultEngine }.getOrNull()
        if (defaultEngine.isNullOrBlank()) {
            fail("Không xác định được TTS mặc định (RS12)."); return
        }
        if (defaultEngine != GOOGLE_TTS) {
            fail("Hãy chọn Google làm TTS mặc định (RS11)."); return
        }
        if (result != TextToSpeech.SUCCESS) { fail("Không kết nối được Google TTS (RS12)."); return }
        googleEngineIssue(this)?.let { fail(it); return }
        val voices = runCatching { engine.voices.orEmpty() }.getOrElse {
            fail("Không lấy được danh sách giọng Google TTS (RS12)."); return
        }
        val voice = voices.filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language &&
            !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale == locale }.thenByDescending { it.quality })
            .firstOrNull { candidate -> runCatching { engine.setVoice(candidate) == TextToSpeech.SUCCESS }.getOrDefault(false) }
        if (voice == null) {
            fail("Chưa có giọng offline ${locale.displayLanguage}. Tải giọng Google TTS (RS05)."); return
        }
        engine.setAudioAttributes(attrs)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { main.post {
                if (id != null && id == utterance) {
                    main.removeCallbacks(utteranceTimeout)
                    Log.d(TAG, "TTS playback started")
                }
            } }
            override fun onDone(id: String?) { main.post {
                if (id != utterance || id == null || !playing) return@post
                main.removeCallbacks(utteranceTimeout); queue?.next(); speak()
            } }
            @Deprecated("Android callback")
            override fun onError(id: String?) { main.post { if (id != null && id == utterance) fail("Không phát được giọng đọc (RS07)") } }
            override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) { main.post {
                if (id != null && id == utterance && playing) queue?.range(rangeBase, start)
            } }
        })
        ready = true
        if (playing) play() else publish(false)
    }

    private fun play() {
        if (request == null || dead) return
        if (ready && playing && utterance != null) return
        main.removeCallbacks(pauseTimeout)
        playing = true
        if (!publish(true)) return
        if (!ready) return
        if (!hasFocus) {
            hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) { fail("Không lấy được quyền phát âm thanh (RS06)"); return }
        }
        // Stop existing WebView media to avoid concurrent playback in the same app.
        runCatching { WebMediaHub.jsRunner?.invoke(mediaJs("pause()")) }
        speak()
    }

    private fun speak() {
        val q = queue ?: return
        if (q.finished) { finish(); return }
        if (!playing || !ready) return
        val engine = tts ?: return
        val id = "reader-${++serial}"
        rangeBase = q.offset
        utterance = id
        main.removeCallbacks(utteranceTimeout)
        main.postDelayed(utteranceTimeout, 30000L)
        val started = runCatching {
            engine.setSpeechRate(speed)
            engine.speak(q.remaining, TextToSpeech.QUEUE_FLUSH, Bundle(), id) == TextToSpeech.SUCCESS
        }.getOrDefault(false)
        if (!started) {
            fail("Không phát được giọng đọc (RS07)"); return
        }
        publish(true)
    }

    private fun cancelUtterance() { main.removeCallbacks(utteranceTimeout); utterance = null; tts?.stop() }
    private fun releaseFocus() { if (hasFocus) { hasFocus = false; audio.abandonAudioFocusRequest(focus) } }
    private fun pause() {
        if (request == null || !playing) return
        playing = false; cancelUtterance(); releaseFocus()
        publish(false)
        main.removeCallbacks(pauseTimeout)
        main.postDelayed(pauseTimeout, 10 * 60 * 1000L)
    }
    private fun skip(forward: Boolean) {
        val q = queue ?: return
        cancelUtterance()
        if (forward) q.next() else q.previous()
        if (q.finished) finish() else if (playing) speak() else publish(false)
    }
    private fun changeSpeed(value: Float) {
        if (!value.isFinite() || request == null) return
        speed = value.coerceIn(.75f, 2f)
        cancelUtterance()
        if (playing && ready) speak() else publish(playing)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, ID,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun actionIntent(action: String): PendingIntent = PendingIntent.getService(this, action.hashCode(),
        Intent(this, ReaderSpeechService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun publish(wantsForeground: Boolean): Boolean {
        val item = request ?: return false
        val q = queue
        status = Status(item.url, playing, speed)
        val subtitle = if (!ready) "Đang chuẩn bị" else "${q?.percent ?: 0}% · ${speed}×"
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, item.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Summit Reader · $subtitle").build())
        val state = if (!playing) PlaybackState.STATE_PAUSED else if (!ready) PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PLAYING
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SET_PLAYBACK_SPEED)
            .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing && ready) speed else 0f).build())
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_reader)
            .setContentTitle(item.title).setContentText(subtitle).setContentIntent(openApp())
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setShowWhen(false)
            .setOngoing(playing).setDeleteIntent(actionIntent(STOP))
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Câu trước", actionIntent(PREVIOUS)).build())
            .addAction(Notification.Action.Builder(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Tạm dừng" else "Tiếp tục", actionIntent(if (playing) PAUSE else PLAY)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Câu sau", actionIntent(NEXT)).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2)).build()
        return runCatching {
            if (wantsForeground && !foreground) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); foreground = true
            } else {
                if (!wantsForeground && foreground) { stopForeground(STOP_FOREGROUND_DETACH); foreground = false }
                manager.notify(ID, n)
            }
            true
        }.getOrElse { Log.w(TAG, "RS08 media: ${it.javaClass.simpleName}"); fail("Không thể hiển thị phiên phát media (RS08)"); false }
    }
    private fun fail(message: String) {
        Log.w(TAG, message)
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        finish()
    }
    private fun finish() {
        generation++; playing = false; ready = false; request = null; queue = null; status = null
        main.removeCallbacks(pauseTimeout); main.removeCallbacks(startupTimeout)
        cancelUtterance(); releaseFocus(); tts?.shutdown(); tts = null
        session.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; manager.cancel(ID); stopSelf()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { if (!playing) finish() }
    override fun onDestroy() {
        dead = true; generation++; status = null; request = null; queue = null
        main.removeCallbacksAndMessages(null); cancelUtterance(); releaseFocus(); tts?.shutdown(); tts = null
        unregisterReceiver(noisy); session.isActive = false; session.release(); manager.cancel(ID)
        super.onDestroy()
    }
}
