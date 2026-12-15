package com.example.webedge

import android.Manifest
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

// Media của trang web (video/audio trong WebView) -> MediaSession của Android qua Media3:
// thông báo điều khiển, màn hình khóa, tai nghe/Bluetooth và nút điều khiển trong cửa sổ PiP.
//
// Luồng dữ liệu: MEDIA_JS (trong trang) -> EdgeBridge.mediaState -> WebMediaController -> WebMediaPlayer
// -> WebMediaService (MediaSession). Lệnh đi ngược lại: MediaSession -> WebMediaPlayer -> evaluateJavascript.

/** Trạng thái media của tab đang xem, do trang báo lên. */
data class WebMediaInfo(
    val active: Boolean = false,
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val rate: Float = 1f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val sessionKey: String? = null,
    val canSeek: Boolean = false
) {
    val seekable: Boolean get() = canSeek && durationMs > 0L
    val aspect: Float get() = if (videoWidth > 0 && videoHeight > 0) videoWidth.toFloat() / videoHeight else 0f
}

private val IPV4_LITERAL = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

/**
 * Ảnh bìa do trang chọn rồi Media3 (app, không phải WebView) tự tải, nên không qua chặn quảng cáo hay profile private.
 * Chỉ nhận https tới host công khai: loại localhost, host một nhãn, đuôi nội bộ, IPv6 literal và IPv4 riêng/loopback/link-local.
 * Giới hạn: không chống được DNS rebinding (host công khai trỏ về IP nội bộ).
 */
internal fun isSafeArtworkUrl(raw: String): Boolean {
    val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return false
    if (!"https".equals(uri.scheme, ignoreCase = true)) return false
    val host = uri.host?.lowercase(java.util.Locale.ROOT)?.trimEnd('.') ?: return false
    if (!host.contains('.') || host.contains(':')) return false
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
        host.endsWith(".internal") || host.endsWith(".lan") || host.endsWith(".home.arpa")
    ) return false
    val m = IPV4_LITERAL.matchEntire(host) ?: return true
    val o = m.groupValues.drop(1).map { it.toInt() }
    if (o.any { it > 255 }) return false
    return !(o[0] == 0 || o[0] == 10 || o[0] == 127 ||
        (o[0] == 169 && o[1] == 254) ||
        (o[0] == 172 && o[1] in 16..31) ||
        (o[0] == 192 && o[1] == 168) ||
        (o[0] == 100 && o[1] in 64..127))
}

/** Cầu nối dùng chung giữa Activity và Service (cùng một process). */
object WebMediaHub {
    /** Chạy một đoạn JS trong tab đang xem; Activity gán khi đang chạy. */
    @Volatile
    var jsRunner: ((String) -> Unit)? = null
        private set

    @androidx.annotation.MainThread
    internal fun bindRunner(runner: (String) -> Unit) {
        jsRunner = runner
    }

    @androidx.annotation.MainThread
    internal fun unbindRunner(runner: (String) -> Unit): Boolean {
        if (jsRunner !== runner) return false
        jsRunner = null
        return true
    }

    val player: WebMediaPlayer by lazy { WebMediaPlayer() }
}

/** Player "ảo": không tự phát gì, chỉ phản chiếu thẻ video/audio của trang và chuyển lệnh về trang. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class WebMediaPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
    private var info = WebMediaInfo()

    fun update(newInfo: WebMediaInfo) {
        info = newInfo
        invalidateState()
    }

    fun clear() = update(WebMediaInfo())

    override fun getState(): State {
        if (!info.active) {
            return State.Builder()
                .setAvailableCommands(Player.Commands.EMPTY)
                .setPlaybackState(Player.STATE_IDLE)
                .build()
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(info.title)
            .setArtist(info.artist)
            .apply {
                info.artworkUrl.takeIf { isSafeArtworkUrl(it) }?.let { setArtworkUri(Uri.parse(it)) }
            }
            .build()
        val mediaItem = MediaItem.Builder().setMediaId(MEDIA_ID).setMediaMetadata(metadata).build()
        val item = MediaItemData.Builder(MEDIA_ID)
            .setMediaItem(mediaItem)
            .setMediaMetadata(metadata)
            .setDurationUs(if (info.durationMs > 0L) info.durationMs * 1000L else C.TIME_UNSET)
            .setIsSeekable(info.seekable)
            .setIsDynamic(info.durationMs <= 0L)
            .build()

        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_STOP,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_GET_TIMELINE
            )
            .apply {
                if (info.seekable) {
                    addAll(
                        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_BACK,
                        Player.COMMAND_SEEK_FORWARD
                    )
                }
            }
            .build()

        val position = if (info.playing) {
            PositionSupplier.getExtrapolating(info.positionMs, info.rate)
        } else {
            PositionSupplier.getConstant(info.positionMs)
        }
        return State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(info.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(Player.STATE_READY)
            .setPlaybackParameters(PlaybackParameters(info.rate))
            .setPlaylist(listOf(item))
            .setCurrentMediaItemIndex(0)
            .setContentPositionMs(position)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        run(if (playWhenReady) "play()" else "pause()")
        info = info.copy(playing = playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val target = positionMs.coerceAtLeast(0L)
        run("seek(${target / 1000.0})")
        info = info.copy(positionMs = target)
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        run("pause()")
        info = WebMediaInfo()
        return Futures.immediateVoidFuture()
    }

    private fun run(call: String) {
        WebMediaHub.jsRunner?.invoke(mediaJs(call))
    }

    private companion object {
        const val MEDIA_ID = "summit_web_media"
    }
}

/** Service Media3: giữ MediaSession và tự hiện thông báo media, chạy foreground khi đang phát. */
class WebMediaService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, WebMediaHub.player)
            .setId("summit_web")
            .setSessionActivity(openApp)
            .build()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        if (controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted) session else null

    // Người dùng vuốt app khỏi danh sách gần đây: nếu không còn phát thì dừng service.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }
}

/** Phía Activity: nhận trạng thái từ trang, nối với service và xin quyền thông báo khi cần. */
class WebMediaController(private val activity: ComponentActivity) {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var notificationAsked = false
    internal var currentInfo = WebMediaInfo()
        private set

    private val notificationPermission = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    /** Trả về thông tin mới nhất để nơi khác (PiP) dùng. */
    fun onPageState(info: WebMediaInfo) {
        if (info.active) {
            connect()
            askNotificationPermission()
        }
        currentInfo = info
        WebMediaHub.player.update(info)
    }

    /** Đổi tab hoặc tải trang mới: bỏ trạng thái cũ, trang mới sẽ tự báo lại. */
    fun reset() {
        currentInfo = WebMediaInfo()
        WebMediaHub.player.clear()
    }

    fun release(runner: (String) -> Unit) {
        if (WebMediaHub.unbindRunner(runner)) reset()
        else currentInfo = WebMediaInfo()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
    }

    // Kết nối một MediaController để hệ thống tạo và gắn service vào app.
    private fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(activity, ComponentName(activity, WebMediaService::class.java))
        controllerFuture = MediaController.Builder(activity, token).buildAsync()
    }

    private fun askNotificationPermission() {
        if (notificationAsked) return
        notificationAsked = true
        val granted = ContextCompat.checkSelfPermission(
            activity, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * Tạo mã JS gọi lệnh của __summitMedia ở MỌI khung. evaluateJavascript chỉ chạy ở khung chính, mà trình phát của nhiều web phim
 * nằm trong iframe; broadcast chuyển lệnh xuống các khung con bằng postMessage. [call] dạng "pause()" hoặc "seek(12.5)".
 */
internal fun mediaJs(call: String): String {
    val name = call.substringBefore('(')
    val args = call.substringAfter('(', "").removeSuffix(")")
    return "window.__summitMedia&&window.__summitMedia.broadcast('$name',[$args])"
}

// Script chạy trong trang: tìm thẻ video/audio đang phát, báo trạng thái về EdgeBridge.mediaState
// và nhận lệnh play/pause/seek qua window.__summitMedia. Chỉ chạy một lần cho mỗi tài liệu.
internal const val MEDIA_JS = """
(function(){
if (window.__summitMedia) return;
var cur = null, lastSent = 0, pipEl = null, guardUntil = 0;
var documentKey = Date.now().toString(36) + '-' + (Math.floor(Math.random() * 0x100000000)).toString(36);
var nextSession = 0, session = '', sessionElement = null, sessionSrc = '', sessionObject = null;
var pendingReport = 0;

function sessionFor(m){
  if (m !== sessionElement || m.currentSrc !== sessionSrc || m.srcObject !== sessionObject) {
    session = documentKey + '-' + (++nextSession);
    sessionElement = m;
    sessionSrc = m.currentSrc;
    sessionObject = m.srcObject;
  }
  return session;
}

function selectMedia(m){
  if (m === cur) return;
  cur = m;
  if (m) sessionFor(m);
  else sessionElement = null;
}

function canSeek(m){
  return Number.isFinite(m.duration) && m.duration > 0 &&
    m.seekable.length > 0 && m.seekable.end(m.seekable.length - 1) > m.seekable.start(0);
}

function capsuleSeek(m, target){
  if (!canSeek(m) || !Number.isFinite(target)) return;
  var ranges = m.seekable, nearest = null;
  for (var i = 0; i < ranges.length; i++) {
    var start = ranges.start(i), end = ranges.end(i);
    if (end <= start) continue;
    var point = Math.max(start, Math.min(end, target));
    if (nearest === null || Math.abs(point - target) < Math.abs(nearest - target)) nearest = point;
  }
  if (nearest !== null) m.currentTime = nearest;
}

// WebView không hỗ trợ Picture-in-Picture của web (nút PiP trong trình phát bấm không có tác dụng).
// Giả lập: chuyển video sang toàn màn hình rồi nhờ app vào PiP của Android.
try {
  Object.defineProperty(document, 'pictureInPictureEnabled', { get: function(){ return true; }, configurable: true });
  Object.defineProperty(HTMLVideoElement.prototype, 'disablePictureInPicture',
    { get: function(){ return false; }, set: function(){}, configurable: true });
  HTMLVideoElement.prototype.requestPictureInPicture = function(){
    var v = this;
    selectMedia(v); watch();
    // Đợi app xác nhận đã đặt cờ PiP rồi mới xin toàn màn hình: nếu không, app có thể xoay ngang trước khi biết là đang xin PiP.
    // (Quyền kích hoạt do người dùng chạm kéo dài vài giây nên xin trễ một chút vẫn được.)
    return new Promise(function(resolve, reject){
      function goFs(){
        var p;
        try { p = v.requestFullscreen ? v.requestFullscreen() : (v.webkitRequestFullscreen && v.webkitRequestFullscreen()); } catch (e) {}
        Promise.resolve(p).then(function(){ resolve({ width: v.videoWidth, height: v.videoHeight }); }, reject);
      }
      // Chỉ tiếp tục fullscreen sau khi native xác nhận user gesture; không còn đường fallback vô điều kiện.
      try {
        var sent = EdgeBridge.requestPip(function(accepted){
          if (accepted) goFs();
          else reject(new DOMException('Picture-in-Picture requires a user gesture', 'NotAllowedError'));
        });
        if (!sent) reject(new DOMException('Picture-in-Picture requires a user gesture', 'NotAllowedError'));
      } catch (e) { reject(e); }
    });
  };
  document.exitPictureInPicture = function(){ return Promise.resolve(); };
  // Trang cần biết video đang ở PiP để đổi giao diện: pictureInPictureElement + sự kiện enter/leavepictureinpicture
  // (app gọi __summitMedia.pip(true/false) khi cửa sổ vào/ra PiP).
  Object.defineProperty(document, 'pictureInPictureElement', { get: function(){ return pipEl; }, configurable: true });
  // Chặn trang tự thoát toàn màn hình trong lúc app chuyển sang PiP (vuốt về home): nhiều trình phát gọi exitFullscreen khi cửa sổ
  // mất focus/đổi cỡ, làm cửa sổ PiP chỉ còn giao diện trình duyệt. App bật guard ở onUserLeaveHint và khi đã vào PiP, tắt khi thoát PiP.
  ['exitFullscreen', 'webkitExitFullscreen', 'webkitCancelFullScreen'].forEach(function(n){
    var orig = document[n];
    if (typeof orig !== 'function') return;
    document[n] = function(){
      if (Date.now() < guardUntil) return Promise.resolve();
      return orig.apply(this, arguments);
    };
  });
} catch (e) {}

function info(){
  var md = null;
  try { md = navigator.mediaSession && navigator.mediaSession.metadata; } catch (e) {}
  var art = '';
  try {
    if (md && md.artwork && md.artwork.length) {
      art = new URL(md.artwork[md.artwork.length - 1].src, location.href).href;
    }
  } catch (e) {}
  return {
    title: (md && md.title) || document.title || location.hostname,
    artist: (md && md.artist) || location.hostname,
    art: art
  };
}

function send(force){
  var now = Date.now();
  var elapsed = now - lastSent;
  if (!force && elapsed < 1000) return;
  // Match the native per-origin limit while retaining the last state of rapid media events.
  if (elapsed < 175) {
    if (!pendingReport) pendingReport = setTimeout(function(){ pendingReport = 0; send(true); }, 175 - elapsed);
    return;
  }
  clearTimeout(pendingReport);
  pendingReport = 0;
  lastSent = now;
  var m = cur;
  if (!m || !m.isConnected) {
    sessionElement = null;
    EdgeBridge.mediaState(0, false, '', '', '', 0, 0, 1, 0, 0);
    return;
  }
  // <video> chưa có metadata thì chưa biết có hình hay không: đợi loadedmetadata (onEvent tự gửi lại) để khỏi báo nhầm là nhạc.
  if (m.tagName === 'VIDEO' && m.readyState < 1) return;
  var i = info();
  var dur = isFinite(m.duration) ? m.duration * 1000 : 0;
  EdgeBridge.mediaState(1, !m.paused && !m.ended, i.title.slice(0, 200), i.artist.slice(0, 200), i.art,
    Math.round(m.currentTime * 1000), Math.round(dur), m.playbackRate || 1,
    m.videoWidth || 0, m.videoHeight || 0, sessionFor(m), canSeek(m));
}

function onEvent(e){
  var t = e.target;
  if (!(t instanceof HTMLMediaElement)) return;
  if (e.type === 'play' || e.type === 'playing') { selectMedia(t); watch(); }
  if (t !== cur) return;
  if (e.type === 'emptied') sessionElement = null;
  send(e.type !== 'progress');
}

['play', 'playing', 'pause', 'ended', 'seeked', 'ratechange', 'durationchange', 'loadedmetadata', 'emptied', 'progress', 'canplay']
  .forEach(function(n){ document.addEventListener(n, onEvent, true); });
document.addEventListener('timeupdate', function(e){ if (e.target === cur) send(false); }, true);
window.addEventListener('pagehide', function(){ selectMedia(null); send(true); });
var watchTimer = 0;
function watch(){
  if (cur && !watchTimer) watchTimer = setInterval(function(){
    if (cur && !cur.isConnected) { selectMedia(null); send(true); }
    if (!cur) { clearInterval(watchTimer); watchTimer = 0; }
  }, 3000);
}

window.__summitMedia = {
  capsule: function(expected, action, seconds){
    var m = cur;
    if (!m || !m.isConnected || m.readyState < 1 || expected !== sessionFor(m)) return;
    if (action === 'toggle') {
      if (m.paused || m.ended) window.__summitMedia.play();
      else m.pause();
    }
    else if (action === 'seek') capsuleSeek(m, seconds);
    else if (action === 'reveal') m.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  },
  play: function(){ if (cur) { var p = cur.play(); if (p && p.catch) p.catch(function(){}); } },
  // guard(true, ms): chặn trang gọi exitFullscreen trong ms mili giây (ms <= 0: cho tới khi guard(false)).
  guard: function(on, ms){ guardUntil = on ? (ms > 0 ? Date.now() + ms : Infinity) : 0; },
  pause: function(){ if (cur) cur.pause(); },
  seek: function(sec){ if (cur) cur.currentTime = sec; },
  pip: function(on){
    try {
      var v = on ? cur : pipEl;
      if (!v) return;
      // Video đang toàn màn hình thì không báo "đã vào PiP" cho trang: nhiều trình phát coi đó là tín hiệu để tự thoát
      // toàn màn hình (log: fullscreen hide ~250ms sau khi vào PiP), khiến cửa sổ PiP chỉ còn giao diện trình duyệt.
      if (on && (document.fullscreenElement || document.webkitFullscreenElement)) return;
      pipEl = on ? v : null;
      var ev = new Event(on ? 'enterpictureinpicture' : 'leavepictureinpicture', { bubbles: true });
      ev.pictureInPictureWindow = { width: v.clientWidth, height: v.clientHeight,
        addEventListener: function(){}, removeEventListener: function(){} };
      v.dispatchEvent(ev);
    } catch (e) {}
  },
  // Buộc trình duyệt vẽ lại lớp video (sau khi thu từ PiP về toàn màn hình mà video đen): báo resize và ép tạo lại lớp.
  nudge: function(seek){
    try {
      window.dispatchEvent(new Event('resize'));
      var v = cur;
      if (!v) return;
    } catch (e) {}
  },
  // Dùng quanh web.onPause()/onResume(): nhớ video đang phát để phát tiếp nếu WebView tạm dừng nó khi ẩn/hiện lại.
  holdPlaying: function(){ try { window.__summitWasPlaying = !!(cur && !cur.paused && !cur.ended); } catch (e) {} },
  restorePlaying: function(){
    try { if (window.__summitWasPlaying && cur && cur.paused) { var p = cur.play(); if (p && p.catch) p.catch(function(){}); } } catch (e) {}
  },
  report: function(){
    if (!cur) {
      var list = document.querySelectorAll('video,audio');
      for (var k = 0; k < list.length; k++) { if (!list[k].paused) { selectMedia(list[k]); break; } }
    }
    watch();
    send(true);
  }
};
// Chuyển lệnh từ app xuống mọi khung con (iframe chứa trình phát). Chỉ nhận tin từ khung cha, chỉ các lệnh trong danh sách.
var ALLOWED = { capsule: 1, play: 1, pause: 1, seek: 1, pip: 1, nudge: 1, holdPlaying: 1, restorePlaying: 1, guard: 1 };
function relay(msg){
  try { var fr = window.frames; for (var i = 0; i < fr.length; i++) { try { fr[i].postMessage(msg, '*'); } catch (e) {} } } catch (e) {}
}
window.__summitMedia.broadcast = function(name, args){
  if (!ALLOWED[name]) return;
  try { window.__summitMedia[name].apply(window.__summitMedia, args || []); } catch (e) {}
  relay({ __summitCmd: name, args: args || [] });
};
window.addEventListener('message', function(e){
  var d = e.data;
  if (window === window.top || e.source !== window.parent) return;
  if (!d || typeof d !== 'object' || typeof d.__summitCmd !== 'string') return;
  window.__summitMedia.broadcast(d.__summitCmd, d.args);
});
window.__summitMedia.report();
})();
"""
