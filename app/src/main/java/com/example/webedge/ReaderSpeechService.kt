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
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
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
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Native media session for local TTS; no Activity/WebView reference or persistent article data. */
class ReaderSpeechService : Service() {
    internal data class Request(val url: String, val title: String, val text: String, val languageHint: String = "") {
        val sessionKey = "reader-audio:${UUID.randomUUID()}"
        val fingerprint = ReaderSpeechTimeline.fingerprint(text)
        val resumeKey = ReaderSpeechResume.key(url, fingerprint)
        val resumeEpoch = ReaderSpeechResume.epoch
    }
    internal data class Status(
        val sessionKey: String,
        val url: String,
        val playing: Boolean,
        val speed: Float,
        val preparing: Boolean,
        val progress: Int = 0,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val fingerprint: String = "",
        val sentence: ReaderSpeechTimeline.Range? = null,
        val timerDeadline: Long = 0L
    )
    companion object {
        private const val TAG = "SummitReaderSpeech"
        private const val START = "reader.speech.START"
        private const val PLAY = "reader.speech.PLAY"
        private const val PAUSE = "reader.speech.PAUSE"
        private const val NEXT = "reader.speech.NEXT"
        private const val PREVIOUS = "reader.speech.PREVIOUS"
        private const val STOP = "reader.speech.STOP"
        private const val SPEED = "reader.speech.SPEED"
        private const val SEEK = "reader.speech.SEEK"
        private const val TIMER = "reader.speech.TIMER"
        private const val EXTRA_VALUE = "reader.speech.value"
        private const val EXTRA_SPEED = "reader.speech.speed"
        private const val EXTRA_SESSION_KEY = "reader.speech.sessionKey"
        private const val CHANNEL = "summit_reader_speech"
        private const val ID = 0x5EAE
        private var pending: Request? = null
        private val disk = Executors.newSingleThreadExecutor()
        internal fun trace(stage: String) { Log.i(TAG, stage) }
        internal var status: Status? = null
            private set
        internal val speeds = listOf(.75f, 1f, 1.25f, 1.5f, 2f)
        internal fun speedLabel(speed: Float) = "${speed.toString().removeSuffix(".0")}×"

        internal fun start(context: Context, request: Request): Boolean {
            val previousPending = pending
            val previousStatus = status
            pending = request
            status = Status(request.sessionKey, request.url, false, 1f, preparing = true)
            trace("START_REQUEST")
            return runCatching {
                context.startForegroundService(Intent(context, ReaderSpeechService::class.java).setAction(START))
                trace("START_DISPATCHED")
                true
            }.getOrElse {
                pending = previousPending
                status = previousStatus
                trace("RS01: ${it.javaClass.simpleName}")
                false
            }
        }
        internal fun toggle(context: Context) = send(context, if (status?.playing == true) PAUSE else PLAY)
        internal fun toggle(context: Context, key: String) {
            val current = status?.takeIf { it.sessionKey == key && !it.preparing } ?: return
            send(context, if (current.playing) PAUSE else PLAY)
        }
        internal fun setSpeed(context: Context, value: Float) = send(context, SPEED, value)
        internal fun seekTo(context: Context, key: String, value: Long) {
            if (status?.sessionKey == key && status?.preparing == false) send(context, SEEK, value = value)
        }
        internal fun setTimer(context: Context, key: String, minutes: Int) {
            if (status?.sessionKey == key && status?.preparing == false) send(context, TIMER, value = minutes.toLong())
        }
        internal fun stop(context: Context) {
            LiveEventHub.removeWhere { it.kind == LiveKind.READER_AUDIO }
            pending = null
            status = null
            trace("STOP_REQUEST")
            context.stopService(Intent(context, ReaderSpeechService::class.java))
        }
        private fun send(context: Context, action: String, speed: Float? = null, value: Long? = null) {
            val current = status ?: return
            val intent = Intent(context, ReaderSpeechService::class.java).setAction(action)
                .putExtra(EXTRA_SESSION_KEY, current.sessionKey)
            if (speed != null) intent.putExtra(EXTRA_SPEED, speed)
            if (value != null) intent.putExtra(EXTRA_VALUE, value)
            runCatching { context.startService(intent) }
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
                trace("AUDIO_FOCUS_CHANGE: $change")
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
    private var player: MediaPlayer? = null
    private var directory: File? = null
    private var chunks = emptyList<String>()
    private var completed = 0
    private var duration = 0L
    private var seeking = false
    private var resumeAfterSeek = false
    private var queuedSeek: Long? = null
    private var sentenceRanges = emptyList<ReaderSpeechTimeline.Range>()
    private val sentenceEnds = mutableListOf<Long>()
    private var timerDeadline = 0L
    private var lastPublish = 0L
    private var lastSave = 0L
    private val timerTask = Runnable { checkTimer() }
    private val seekTimeout = Runnable { if (seeking) fail("Không nhận được phản hồi khi tua (RS15)") }

    private fun setTimer(minutes: Int) {
        main.removeCallbacks(timerTask)
        timerDeadline = if (minutes in 1..120) android.os.SystemClock.elapsedRealtime() + minutes * 60_000L else 0L
        if (timerDeadline > 0) main.postDelayed(timerTask, minutes * 60_000L)
        updateStatus(); publishLiveEvent()
    }
    private fun checkTimer() {
        if (timerDeadline == 0L) return
        val remaining = timerDeadline - android.os.SystemClock.elapsedRealtime()
        if (remaining > 0) { main.removeCallbacks(timerTask); main.postDelayed(timerTask, remaining); return }
        timerDeadline = 0L
        pause()
        updateStatus(); publishLiveEvent()
    }
    private fun updateStatus() {
        val item = request ?: return
        val old = status?.takeIf { it.sessionKey == item.sessionKey } ?: return
        val at = if (seeking) old.positionMs else position()
        val idx = if (ready) ReaderSpeechTimeline.indexAt(sentenceEnds, at) else -1
        status = old.copy(positionMs = at, durationMs = duration, fingerprint = item.fingerprint,
            sentence = sentenceRanges.getOrNull(idx), timerDeadline = timerDeadline)
    }
    private fun saveResume() {
        val item = request ?: return
        if (!ready || seeking || item.resumeEpoch != ReaderSpeechResume.epoch) return
        val pos = position()
        val idx = ReaderSpeechTimeline.indexAt(sentenceEnds, pos)
        if (idx < 0) return
        if (pos == 0L || pos >= duration) {
            runCatching { ReaderSpeechResume.remove(this, item.resumeKey) }
            runCatching { ListeningSpaceStore.completed(this, item.resumeKey) }
            return
        }
        val start = if (idx == 0) 0L else sentenceEnds[idx - 1]
        val fraction = ((pos - start).toDouble() / (sentenceEnds[idx] - start).coerceAtLeast(1L)).toFloat().coerceIn(0f, 1f)
        runCatching { ReaderSpeechResume.save(this, item.resumeKey, idx, fraction) }
        runCatching { ListeningSpaceStore.save(this, item.url, item.title, item.resumeKey, pos, duration) }
    }
    private val synthesisLimit = Runnable { fail("Quá thời gian tổng hợp bài đọc (RS13)") }
    private val positionTick = object : Runnable {
        override fun run() {
            if (playing && ready && request != null) {
                if (timerDeadline > 0 && android.os.SystemClock.elapsedRealtime() >= timerDeadline) { checkTimer(); return }
                updateStatus()
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastPublish >= 1000L) { lastPublish = now; publishPlaybackState(); publishLiveEvent() }
                if (now - lastSave >= 5000L) { lastSave = now; saveResume() }
                main.postDelayed(this, 200L)
            }
        }
    }
    private var dead = false
    private val pauseTimeout = Runnable { finish() }
    private val startupTimeout = Runnable { fail("Quá thời gian chuẩn bị giọng đọc (RS02)") }
    private val utteranceTimeout = Runnable { fail("Tổng hợp giọng đọc không phản hồi (RS07)") }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { pause() }
    }

    override fun onCreate() {
        super.onCreate()
        trace("SERVICE_CREATE")
        val cache = File(cacheDir, "reader-speech-v2")
        // All disk operations and cleanup share one executor across service instances.
        disk.execute { cache.listFiles()?.forEach { it.deleteRecursively() } }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Đọc bài viết", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        session = MediaSession(this, "SummitReader").apply {
            setSessionActivity(openApp())
            setPlaybackToLocal(attrs)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onStop() {
                    if (request?.sessionKey == status?.sessionKey) finish()
                }
                override fun onCustomAction(action: String, extras: Bundle?) {
                    if (action == STOP) onStop()
                }
                override fun onSkipToNext() = skip(true)
                override fun onSkipToPrevious() = skip(false)
                override fun onSetPlaybackSpeed(value: Float) { changeSpeed(value) }
                override fun onSeekTo(pos: Long) { seek(pos) }
                override fun onFastForward() { skip(true) }
                override fun onRewind() { skip(false) }
            }, main)
        }
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED)
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val commandKey = intent?.getStringExtra(EXTRA_SESSION_KEY)
        if (commandKey != null && (commandKey != request?.sessionKey || commandKey != status?.sessionKey)) {
            if (request == null && pending == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            START -> {
                Log.i(TAG, "RS_SERVICE: start received")
                trace("SERVICE_START")
                val next = pending.also { pending = null }
                if (next == null) { trace("NO_PENDING_REQUEST"); if (request == null) finish() }
                else begin(next)
            }
            PLAY -> play()
            PAUSE -> pause()
            NEXT -> skip(true)
            PREVIOUS -> skip(false)
            STOP -> finish()
            SPEED -> changeSpeed(intent.getFloatExtra(EXTRA_SPEED, Float.NaN))
            SEEK -> seek(intent.getLongExtra(EXTRA_VALUE, 0L))
            TIMER -> if (ready) setTimer(intent.getLongExtra(EXTRA_VALUE, 0L).toInt())
            else -> if (request == null) finish()
        }
        return START_NOT_STICKY
    }

    private fun begin(value: Request) {
        trace("BEGIN")
        saveResume()
        request?.let { LiveEventHub.remove(it.sessionKey) }
        generation++
        val token = generation
        main.removeCallbacks(pauseTimeout)
        main.removeCallbacks(startupTimeout)
        cancelUtterance()
        clearAudio()
        tts?.shutdown(); tts = null
        releaseFocus()
        request = value; queue = null; ready = false; playing = false; speed = 1f
        completed = 0; duration = 0L; chunks = emptyList()
        sentenceRanges = emptyList(); sentenceEnds.clear(); lastSave = 0L; lastPublish = 0L
        ReaderLiveUpdate.cancel(this)
        session.isActive = false
        if (!publish(true)) return
        main.postDelayed(startupTimeout, 25000L)
        Log.d(TAG, "Preparing local language identification")
        trace("LANGUAGE_ID_START")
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
                    trace("LANGUAGE_ID_RESULT: ${result.isSuccessful}")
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
        trace("LANGUAGE: ${locale?.language ?: "unknown"}")
        if (locale == null) { fail("Chưa nhận diện được ngôn ngữ bài viết. Kiểm tra model ML Kit (RS03)"); return }
        queue = ReaderSpeechQueue(value.text, locale)
        if (queue?.finished != false) { fail("Bài viết không có văn bản để đọc (RS03)"); return }
        Log.d(TAG, "Initializing offline TTS")
        trace("TTS_INIT_START")
        // VERIFIED BASELINE (user device, 2026-12-02): V1.2 Diagnostics spoke on MagicOS
        // after Google TTS was selected as the system default. Keep this constructor,
        // async main-thread init, and existing offline voice selection unchanged.
        // Do not require a package/default-engine match or force an engine here.
        // The diagnostic menu tap remained unresponsive; the intermittent cause is unknown.
        try {
            tts = TextToSpeech(applicationContext) { result -> main.post {
                if (!dead && token == generation && request != null) initVoice(result, locale)
            } }
        } catch (e: Exception) { fail("Không khởi tạo được dịch vụ đọc văn bản (RS04)") }
    }

    private fun initVoice(result: Int, locale: Locale) {
        trace("TTS_INIT_RESULT: $result")
        val engine = tts ?: run { fail("Dịch vụ giọng đọc chưa sẵn sàng (RS04)"); return }
        main.removeCallbacks(startupTimeout)
        if (result != TextToSpeech.SUCCESS) { fail("Máy chưa có dịch vụ đọc văn bản (RS04)"); return }
        trace("DEFAULT_ENGINE: ${runCatching { engine.defaultEngine }.getOrNull() ?: "unknown"}")
        val voices = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
        trace("TTS_VOICES: ${voices.size}")
        val voice = voices.filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language &&
            !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale == locale }.thenByDescending { it.quality })
            .firstOrNull { candidate -> runCatching { engine.setVoice(candidate) == TextToSpeech.SUCCESS }.getOrDefault(false) }
        if (voice == null) {
            fail("Chưa có giọng đọc offline cho ${locale.displayLanguage}. Kiểm tra cài đặt TTS (RS05)"); return
        }
        trace("VOICE_SELECTED: ${voice.locale.language}")
        engine.setAudioAttributes(attrs)
        // Preserve the proven constructor/voice selection; only replace the output path.
        val dir = File(File(cacheDir, "reader-speech-v2"), UUID.randomUUID().toString())
        // Create on the disk queue, after startup cleanup and any prior session cleanup.
        directory = dir
        val token = generation
        // Synthesize each sentence separately: exact sentence boundaries in the merged PCM.
        chunks = ReaderSpeechTimeline.parts(request?.text.orEmpty(), locale)
        sentenceRanges = runCatching { ReaderSpeechTimeline.ranges(request?.text.orEmpty(), chunks) }
            .getOrElse { fail("Không xác định được vị trí câu đọc (RS14)"); return }
        if (chunks.isEmpty()) { fail("Bài viết không có văn bản để đọc (RS03)"); return }
        val writer = ReaderSpeechWave(File(dir, "article.wav"))
        engine.setSpeechRate(1f)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { trace("SYNTH_START") }
            override fun onDone(id: String?) { main.post {
                if (id == null || id != utterance || token != generation || dead) return@post
                utterance = null
                main.removeCallbacks(utteranceTimeout)
                val chunk = File(dir, "chunk.wav")
                val last = completed + 1 == chunks.size
                disk.execute {
                    val result = runCatching { writer.append(chunk); chunk.delete(); if (last) writer.finish() else writer.durationMs() }
                    main.post done@{
                        if (dead || token != generation || request == null || status == null) return@done
                        if (result.isFailure) { Log.w(TAG, "WAVE merge failed", result.exceptionOrNull()); fail("Không ghép được âm thanh (RS14)"); return@done }
                        sentenceEnds.add(result.getOrThrow())
                        completed++
                        if (last) {
                            tts?.shutdown(); tts = null
                            if (!publish(true)) return@done
                            preparePlayer(File(dir, "article.wav"))
                        } else if (publish(true)) synthesizeNext()
                    }
                }
            } }
            @Deprecated("Android callback")
            override fun onError(id: String?) { main.post { if (id != null && id == utterance && token == generation) fail("Không tổng hợp được giọng đọc (RS07)") } }
        })
        main.postDelayed(synthesisLimit, 10 * 60 * 1000L)
        disk.execute {
            val ok = dir.mkdirs() || dir.isDirectory
            main.post {
                if (!dead && token == generation && request != null) {
                    if (!ok) fail("Không tạo được cache âm thanh (RS14)") else synthesizeNext()
                }
            }
        }
    }

    private fun synthesizeNext() {
        val engine = tts ?: return
        val dir = directory ?: return
        val text = chunks.getOrNull(completed) ?: return
        if (status == null) return
        val id = "reader-${++serial}"
        utterance = id
        main.removeCallbacks(utteranceTimeout)
        main.postDelayed(utteranceTimeout, 90000L)
        val ok = runCatching { engine.synthesizeToFile(text, Bundle(), File(dir, "chunk.wav"), id) == TextToSpeech.SUCCESS }.getOrDefault(false)
        if (!ok) fail("Không tổng hợp được giọng đọc (RS07)")
    }

    private fun preparePlayer(file: File) {
        val token = generation
        try {
            val p = MediaPlayer()
            player = p
            p.setAudioAttributes(attrs)
            // Keep audio playback and its elapsed-realtime sleep timer running with screen off.
            p.setWakeMode(applicationContext, android.os.PowerManager.PARTIAL_WAKE_LOCK)
            p.setDataSource(file.absolutePath)
            p.setOnErrorListener { _, _, _ -> if (token == generation && !dead) fail("Không phát được âm thanh (RS15)"); true }
            p.setOnPreparedListener {
                if (token == generation && !dead && player === p && status != null) {
                    main.removeCallbacks(synthesisLimit)
                    duration = p.duration.toLong()
                    if (duration <= 0) { fail("Không xác định được thời lượng (RS15)"); return@setOnPreparedListener }
                    ready = true
                    session.isActive = true
                    val item = request ?: return@setOnPreparedListener
                    val saved = if (item.resumeEpoch == ReaderSpeechResume.epoch) runCatching { ReaderSpeechResume.load(this, item.resumeKey) }.getOrNull() else null
                    val resume = saved?.let { ReaderSpeechTimeline.restore(sentenceEnds, it.index, it.fraction) } ?: 0L
                    if (resume in 1L until duration) {
                        resumeAfterSeek = true
                        seek(resume)
                    } else play()
                }
            }
            p.setOnCompletionListener {
                if (token == generation && player === p) {
                    request?.let { if (it.resumeEpoch == ReaderSpeechResume.epoch) {
                        runCatching { ReaderSpeechResume.remove(this, it.resumeKey) }
                        runCatching { ListeningSpaceStore.completed(this, it.resumeKey) }
                        Unit
                    } }
                    ready = false // Do not persist a completed article again in finish().
                    finish()
                }
            }
            p.setOnSeekCompleteListener {
                if (token == generation && player === p) {
                    main.removeCallbacks(seekTimeout)
                    seeking = false
                    val next = queuedSeek.also { queuedSeek = null }
                    if (next != null) { seek(next); return@setOnSeekCompleteListener }
                    updateStatus()
                    if (resumeAfterSeek) { resumeAfterSeek = false; play() }
                    else { saveResume(); publishPlaybackState(); publishLiveEvent() }
                }
            }
            p.prepareAsync()
        } catch (e: Exception) { Log.w(TAG, "MediaPlayer prepare", e); fail("Không mở được âm thanh (RS15)") }
    }

    private fun play() {
        if (request == null || status == null || dead || !ready || playing || resumeAfterSeek) return
        val p = player ?: return
        main.removeCallbacks(pauseTimeout)
        // Promote before requesting focus on recent Android versions.
        if (!publish(true)) return
        if (!hasFocus) {
            hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) { fail("Không lấy được quyền phát âm thanh (RS06)"); return }
        }
        runCatching { WebMediaHub.jsRunner?.invoke(mediaJs("pause()")) }
        try {
            p.playbackParams = p.playbackParams.setSpeed(speed).setPitch(1f)
            p.start()
            playing = true
            if (!publish(true)) return
            main.removeCallbacks(positionTick); main.postDelayed(positionTick, 1000L)
        } catch (e: Exception) { fail("Không phát được âm thanh (RS15)") }
    }

    private fun cancelUtterance() { main.removeCallbacks(utteranceTimeout); utterance = null; tts?.stop() }
    private fun clearAudio() {
        main.removeCallbacks(synthesisLimit); main.removeCallbacks(positionTick); main.removeCallbacks(timerTask); main.removeCallbacks(seekTimeout)
        timerDeadline = 0L; resumeAfterSeek = false; queuedSeek = null
        player?.let { runCatching { it.release() } }; player = null
        seeking = false
        val old = directory; directory = null
        if (old != null) disk.execute { old.deleteRecursively() }
    }
    private fun releaseFocus() { if (hasFocus) { hasFocus = false; audio.abandonAudioFocusRequest(focus) } }
    private fun pause() {
        if (!ready || !playing) return
        playing = false
        main.removeCallbacks(positionTick)
        runCatching { player?.pause() }; releaseFocus(); saveResume()
        // Keep the service foreground while paused; the existing timeout releases it.
        if (!publish(true)) return
        main.removeCallbacks(pauseTimeout)
        main.postDelayed(pauseTimeout, 10 * 60 * 1000L)
    }
    private fun position(): Long = runCatching { player?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L).coerceIn(0L, duration)
    private fun seek(value: Long) {
        if (!ready) return
        if (seeking) { queuedSeek = value; return }
        val p = player ?: return
        try { seeking = true; main.removeCallbacks(seekTimeout); main.postDelayed(seekTimeout, 10000L); p.seekTo(value.coerceIn(0L, duration), MediaPlayer.SEEK_CLOSEST) }
        catch (e: Exception) { seeking = false; fail("Không tua được âm thanh (RS15)") }
    }
    private fun skip(forward: Boolean) = seek(position() + if (forward) 15000L else -15000L)
    private fun changeSpeed(value: Float) {
        if (!value.isFinite() || !ready) return
        speed = value.coerceIn(.75f, 2f)
        // MediaPlayer.setPlaybackParams can start a paused player; defer until play().
        if (playing) {
            try { player?.let { it.playbackParams = it.playbackParams.setSpeed(speed).setPitch(1f) } }
            catch (e: Exception) { fail("Không đổi được tốc độ (RS15)"); return }
        }
        publish(true)
    }

    private fun publishPlaybackState() {
        if (!ready || seeking) return
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SET_PLAYBACK_SPEED or PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND)
            .addCustomAction(PlaybackState.CustomAction.Builder(STOP, "Dừng đọc", R.drawable.ic_reader_stop).build())
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, position(), if (playing) speed else 0f,
                android.os.SystemClock.elapsedRealtime()).build())
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, ID,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun actionIntent(action: String): PendingIntent {
        val sessionKey = request?.sessionKey
        val intent = Intent(this, ReaderSpeechService::class.java).setAction(action)
            .putExtra(EXTRA_SESSION_KEY, sessionKey)
        return PendingIntent.getService(this, (action + sessionKey).hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun publishLiveEvent() {
        val item = request ?: return
        val state = status?.takeIf { it.sessionKey == item.sessionKey } ?: return
        val progress = if (state.preparing) state.progress / 100f
            else if (duration > 0L) position().toFloat() / duration else null
        val timer = if (timerDeadline > 0L) " · Hẹn giờ" else ""
        val subtitle = when {
            state.preparing -> "Đang chuẩn bị · ${state.progress}%"
            state.playing -> "Đang phát$timer"
            else -> "Đã tạm dừng$timer"
        }
        LiveEventHub.post(LiveEvent(
            key = item.sessionKey,
            kind = LiveKind.READER_AUDIO,
            title = item.title,
            subtitle = subtitle,
            progress = progress,
            paused = !state.preparing && !state.playing,
            pageKey = LiveEventHub.pageKeyOf(item.url),
            preparing = state.preparing,
            media = LiveMediaState(
                item.sessionKey, state.positionMs, state.durationMs,
                canSeek = !state.preparing && state.durationMs > 0L
            )
        ))
    }

    private fun publish(wantsForeground: Boolean): Boolean {
        val item = request ?: return false
        if (status?.sessionKey != item.sessionKey) return false
        val progress = if (chunks.isEmpty()) 0 else completed * 100 / chunks.size
        status = Status(item.sessionKey, item.url, playing, speed, preparing = !ready, progress = progress)
        updateStatus()
        val subtitle = if (!ready) "Đang chuẩn bị · $progress%" else speedLabel(speed)
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_reader)
            .setContentTitle(if (ready) item.title else "Đang chuẩn bị bài đọc").setContentText(subtitle).setContentIntent(openApp())
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setShowWhen(false)
            .setOngoing(!ready || playing).setDeleteIntent(actionIntent(STOP))
        if (!ready) {
            builder.setProgress(100, progress, chunks.isEmpty())
                .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Hủy", actionIntent(STOP)).build())
        } else {
            session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, item.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Summit Reader")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration).build())
            publishPlaybackState()
            builder.addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Lùi 15 giây", actionIntent(PREVIOUS)).build())
                .addAction(Notification.Action.Builder(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (playing) "Tạm dừng" else "Tiếp tục", actionIntent(if (playing) PAUSE else PLAY)).build())
                .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Tiến 15 giây", actionIntent(NEXT)).build())
                .addAction(Notification.Action.Builder(R.drawable.ic_reader_stop, "Dừng đọc", actionIntent(STOP)).build())
                .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
        }
        val n = builder.build()
        return runCatching {
            if (wantsForeground && !foreground) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); foreground = true
                trace("MEDIA_FOREGROUND_OK")
            } else {
                if (!wantsForeground && foreground) { stopForeground(STOP_FOREGROUND_DETACH); foreground = false }
                manager.notify(ID, n)
            }
            publishLiveEvent()
            true
        }.getOrElse { Log.w(TAG, "RS08 media: ${it.javaClass.simpleName}"); fail("Không thể hiển thị phiên phát media (RS08)"); false }
    }
    private fun fail(message: String) {
        trace(message.substringAfterLast("(").substringBefore(")").take(12))
        Log.w(TAG, message)
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        finish()
    }
    private fun finish() {
        saveResume()
        trace("SESSION_FINISH")
        clearLiveSession()
        generation++; playing = false; ready = false; request = null; queue = null
        main.removeCallbacks(pauseTimeout); main.removeCallbacks(startupTimeout)
        cancelUtterance(); releaseFocus(); tts?.shutdown(); tts = null; clearAudio()
        session.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; manager.cancel(ID)
        if (pending == null) stopSelf()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { if (!playing && ready) finish() }
    override fun onDestroy() {
        saveResume()
        trace("SERVICE_DESTROY")
        clearLiveSession()
        dead = true; generation++; request = null; queue = null
        main.removeCallbacksAndMessages(null); cancelUtterance(); releaseFocus(); tts?.shutdown(); tts = null; clearAudio()
        unregisterReceiver(noisy); session.isActive = false; session.release(); manager.cancel(ID)
        super.onDestroy()
    }

    private fun clearLiveSession() {
        val key = request?.sessionKey ?: return
        LiveEventHub.remove(key)
        if (status?.sessionKey == key) status = null
    }
}
