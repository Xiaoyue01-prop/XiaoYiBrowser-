package android.os
class Looper { companion object { fun getMainLooper() = Looper() } }
class Handler(looper: Looper) {
    fun postDelayed(action: () -> Unit, delay: Long) { queue.add(delay to action) }
    companion object {
        private val queue = mutableListOf<Pair<Long, () -> Unit>>()
        fun drain() { while (queue.isNotEmpty()) { val next = queue.minBy { it.first }; queue.remove(next); next.second() } }
    }
}
