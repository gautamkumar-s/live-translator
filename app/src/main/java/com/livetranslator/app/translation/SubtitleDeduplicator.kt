package com.livetranslator.app.translation

/**
 * Prevents repeated display of identical or near-identical subtitle lines caused by
 * pauses, overlapping chunk boundaries, or speech recognition retries.
 */
class SubtitleDeduplicator(private val windowSize: Int = 5) {

    private val recentNormalizedTranslated = ArrayDeque<String>()
    private val recentNormalizedOriginal = ArrayDeque<String>()

    @Synchronized
    fun shouldDisplay(originalText: String, translatedText: String): Boolean {
        val normTranslated = normalize(translatedText)
        val normOriginal = normalize(originalText)

        if (normTranslated.isBlank()) return false

        val duplicateTranslated = recentNormalizedTranslated.any { existing ->
            existing == normTranslated || tokenOverlapRatio(existing, normTranslated) >= 0.85
        }
        val duplicateOriginal = normOriginal.isNotBlank() && recentNormalizedOriginal.any { existing ->
            existing == normOriginal
        }

        if (duplicateTranslated || duplicateOriginal) {
            return false
        }

        recentNormalizedTranslated.addLast(normTranslated)
        if (recentNormalizedTranslated.size > windowSize) {
            recentNormalizedTranslated.removeFirst()
        }

        if (normOriginal.isNotBlank()) {
            recentNormalizedOriginal.addLast(normOriginal)
            if (recentNormalizedOriginal.size > windowSize) {
                recentNormalizedOriginal.removeFirst()
            }
        }

        return true
    }

    @Synchronized
    fun reset() {
        recentNormalizedTranslated.clear()
        recentNormalizedOriginal.clear()
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun tokenOverlapRatio(a: String, b: String): Double {
        val tokensA = a.split(" ").filter { it.isNotBlank() }.toSet()
        val tokensB = b.split(" ").filter { it.isNotBlank() }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0.0
        val intersection = tokensA.intersect(tokensB).size
        return intersection.toDouble() / maxOf(tokensA.size, tokensB.size).toDouble()
    }
}
