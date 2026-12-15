package com.example.webedge

/** Search and selection state shared by rebuilt history and bookmark panels. */
internal class MenuEntryListState {
    var selecting = false
        private set
    var searchOpen = false
    var query = ""
    private val selected = LinkedHashSet<String>()
    val selectionCount: Int get() = selected.size

    fun enterSelection() {
        selecting = true
        selected.clear()
    }

    fun exitSelection() {
        selecting = false
        selected.clear()
    }

    inline fun visible(readEntries: () -> List<Entry>): List<Entry> {
        val term = query.trim()
        val entries = readEntries()
        if (term.isEmpty()) return entries
        return entries.filter { it.title.contains(term, ignoreCase = true) || it.url.contains(term, ignoreCase = true) }
    }

    fun isSelected(url: String): Boolean = url in selected

    fun allSelected(entries: List<Entry>): Boolean =
        entries.isNotEmpty() && entries.all { isSelected(it.url) }

    fun toggle(url: String) {
        if (!selected.add(url)) selected.remove(url)
    }

    fun toggleAll(entries: List<Entry>) {
        val urls = entries.map { it.url }
        if (urls.isNotEmpty() && selected.containsAll(urls)) selected.removeAll(urls.toSet())
        else selected.addAll(urls)
    }

    fun selectedUrls(): List<String> = selected.toList()
}
