package com.example.interpreter.translation

import org.json.JSONObject
import kotlin.math.abs

enum class TranslationDirection(val label: String, val csvName: String) {
    DE_TO_EN("DE->EN", "de_to_en"),
    EN_TO_DE("EN->DE", "en_to_de"),
}

data class UtteranceCandidate(
    val direction: TranslationDirection,
    val sourceText: String,
    val translatedText: String,
    val confidence: Double,
    val detectedLang: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ArbiterDecision(
    val winner: UtteranceCandidate?,
    val isUnclear: Boolean,
    val scoreDe: Double,
    val scoreEn: Double,
    val droppedText: String?,
    val reason: String,
)

/**
 * Pure Kotlin arbiter for Phase 5b hands-free mode.
 * Combines:
 *  a) NBest[0].Confidence from detailed JSON result
 *  b) At-Start Language ID boost/penalty
 *  c) Language-specific stopword & umlaut tiebreaker
 */
object HandsFreeArbiter {
    private val DE_STOPWORDS = setOf(
        "der", "die", "das", "den", "dem", "des", "und", "ist", "sind", "nicht", "ich", "wir",
        "sie", "es", "mir", "ihnen", "ein", "eine", "einen", "einem", "ja", "nein", "danke",
        "bitte", "guten", "tag", "heute", "morgen", "mit", "für", "auf", "wie", "geht", "können",
        "zum", "zur", "von", "zu", "haben", "sehr", "gut", "vielen", "dank", "hilfe", "nett", "bis"
    )
    private val EN_STOPWORDS = setOf(
        "the", "is", "are", "am", "and", "to", "you", "we", "they", "i", "not", "yes", "no",
        "hello", "thanks", "thank", "please", "today", "tomorrow", "with", "for", "on", "this",
        "that", "how", "doing", "very", "well", "could", "show", "way", "great", "day", "see",
        "welcome", "problem", "sorry"
    )

    fun parseConfidenceFromJson(json: String?): Double {
        if (json.isNullOrBlank()) return 0.5
        return try {
            val root = JSONObject(json)
            val nbest = root.optJSONArray("NBest")
            if (nbest != null && nbest.length() > 0) {
                nbest.getJSONObject(0).optDouble("Confidence", 0.5).coerceIn(0.0, 1.0)
            } else {
                0.5
            }
        } catch (_: Exception) {
            0.5
        }
    }

    fun scoreCandidate(candidate: UtteranceCandidate): Double {
        var score = candidate.confidence.coerceIn(0.0, 1.0)

        // Option B: At-Start Language ID
        val lid = candidate.detectedLang?.lowercase().orEmpty()
        if (lid.isNotBlank()) {
            val expectedPrefix = if (candidate.direction == TranslationDirection.DE_TO_EN) "de" else "en"
            val oppositePrefix = if (candidate.direction == TranslationDirection.DE_TO_EN) "en" else "de"
            if (lid.startsWith(expectedPrefix)) {
                score += 0.15
            } else if (lid.startsWith(oppositePrefix)) {
                score -= 0.15
            }
        }

        // Option C: Stopword & German character heuristic
        val lower = candidate.sourceText.lowercase()
        val tokens = lower.split(Regex("[^a-zäöüß]+")).filter { it.isNotBlank() }
        val hasGermanChars = lower.any { it in "äöüß" }
        val deHits = tokens.count { it in DE_STOPWORDS } + if (hasGermanChars) 1 else 0
        val enHits = tokens.count { it in EN_STOPWORDS }

        if (candidate.direction == TranslationDirection.DE_TO_EN) {
            if (deHits > enHits) score += minOf(0.28, deHits * 0.07)
            else if (enHits > deHits) score -= minOf(0.20, enHits * 0.06)
        } else {
            if (enHits > deHits) score += minOf(0.28, enHits * 0.07)
            else if (deHits > enHits) score -= minOf(0.20, deHits * 0.06)
        }

        // If source and translated text are identical for a multi-letter phrase, the recognizer
        // likely transcribed the opposite language verbatim without translating it.
        val normSrc = lower.replace(Regex("[^a-zäöüß0-9]"), "")
        val normTgt = candidate.translatedText.lowercase().replace(Regex("[^a-zäöüß0-9]"), "")
        if (normSrc.length >= 6 && normSrc == normTgt) {
            score -= 0.25
        }

        return score.coerceIn(0.0, 1.35)
    }

    fun arbitrate(
        deCandidate: UtteranceCandidate?,
        enCandidate: UtteranceCandidate?,
        minMargin: Double = 0.08,
    ): ArbiterDecision {
        if (deCandidate == null && enCandidate == null) {
            return ArbiterDecision(null, isUnclear = true, scoreDe = 0.0, scoreEn = 0.0, droppedText = null, reason = "no_candidates")
        }
        if (deCandidate != null && enCandidate == null) {
            val scoreDe = scoreCandidate(deCandidate)
            return if (scoreDe >= 0.35) {
                ArbiterDecision(deCandidate, isUnclear = false, scoreDe = scoreDe, scoreEn = 0.0, droppedText = null, reason = "de_only")
            } else {
                ArbiterDecision(null, isUnclear = true, scoreDe = scoreDe, scoreEn = 0.0, droppedText = deCandidate.sourceText, reason = "low_conf_de")
            }
        }
        if (enCandidate != null && deCandidate == null) {
            val scoreEn = scoreCandidate(enCandidate)
            return if (scoreEn >= 0.35) {
                ArbiterDecision(enCandidate, isUnclear = false, scoreDe = 0.0, scoreEn = scoreEn, droppedText = null, reason = "en_only")
            } else {
                ArbiterDecision(null, isUnclear = true, scoreDe = 0.0, scoreEn = scoreEn, droppedText = enCandidate.sourceText, reason = "low_conf_en")
            }
        }

        val de = deCandidate!!
        val en = enCandidate!!
        val scoreDe = scoreCandidate(de)
        val scoreEn = scoreCandidate(en)

        if (abs(scoreDe - scoreEn) < minMargin) {
            return ArbiterDecision(
                winner = null,
                isUnclear = true,
                scoreDe = scoreDe,
                scoreEn = scoreEn,
                droppedText = "DE:'${de.sourceText}' | EN:'${en.sourceText}'",
                reason = "margin_too_close",
            )
        }

        return if (scoreDe > scoreEn) {
            ArbiterDecision(de, isUnclear = false, scoreDe = scoreDe, scoreEn = scoreEn, droppedText = en.sourceText, reason = "de_higher_score")
        } else {
            ArbiterDecision(en, isUnclear = false, scoreDe = scoreDe, scoreEn = scoreEn, droppedText = de.sourceText, reason = "en_higher_score")
        }
    }
}
