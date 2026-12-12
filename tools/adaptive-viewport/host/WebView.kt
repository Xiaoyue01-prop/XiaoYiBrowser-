package android.webkit
import android.view.View
class WebView : View() {
    var url: String? = null
    var answer = "false"
    var scans = 0
    var hold = false
    var callback: ((String) -> Unit)? = null
    fun evaluateJavascript(script: String, done: (String) -> Unit) { scans++; if (hold) callback = done else done(answer) }
    fun postVisualStateCallback(id: Long, callback: VisualStateCallback) { callback.onComplete(id) }
    abstract class VisualStateCallback { abstract fun onComplete(requestId: Long) }
}
