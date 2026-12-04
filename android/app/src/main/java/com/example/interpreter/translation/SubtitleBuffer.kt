package com.example.interpreter.translation

data class SubtitleEntry(
    val id: Long,
    val german: String,
    val english: String,
    val simpleEnglish: String? = null,
    val isUserEnglish: Boolean = false,
    val directionLabel: String? = null,
)

/**
 * Maintains the most recent [maxLines] finalized subtitle entries plus active partials.
 */
class SubtitleBuffer(
    private val maxLines: Int = 6,
) {
    private val entries = mutableListOf<SubtitleEntry>()
    private var nextId = 1L

    @Synchronized
    fun addFinal(
        german: String,
        english: String,
        isUserEnglish: Boolean = false,
        directionLabel: String? = null,
    ): SubtitleEntry {
        val entry = SubtitleEntry(
            id = nextId++,
            german = german.trim(),
            english = english.trim(),
            isUserEnglish = isUserEnglish,
            directionLabel = directionLabel,
        )
        entries.add(entry)
        while (entries.size > maxLines) {
            entries.removeAt(0)
        }
        return entry
    }

    @Synchronized
    fun setSimplifiedEnglish(entryId: Long, simplified: String): List<SubtitleEntry> {
        val idx = entries.indexOfFirst { it.id == entryId }
        if (idx >= 0) {
            entries[idx] = entries[idx].copy(simpleEnglish = simplified.trim())
        }
        return entries.toList()
    }

    @Synchronized
    fun snapshot(): List<SubtitleEntry> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
