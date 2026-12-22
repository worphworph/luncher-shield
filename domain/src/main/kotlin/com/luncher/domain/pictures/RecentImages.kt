package com.luncher.domain.pictures

/** Small access-ordered working set. Keys describe the image, never the tile that uses it. */
class RecentImages<K, V>(private val capacity: Int) {
    init { require(capacity > 0) }
    private val entries = LinkedHashMap<K, V>(capacity + 1, 0.75f, true)
    operator fun get(key: K): V? = entries[key]
    operator fun set(key: K, value: V) {
        entries[key] = value
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }
    fun clear() = entries.clear()
}
