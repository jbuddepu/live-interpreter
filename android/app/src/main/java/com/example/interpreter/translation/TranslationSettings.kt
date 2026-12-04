package com.example.interpreter.translation

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.interpreter.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "interpreter_settings"
)

enum class VoiceGender(val label: String, val azureVoiceName: String, val isFemale: Boolean) {
    JENNY("Female · Jenny (US)", "en-US-JennyNeural", true),
    ARIA("Female · Aria (US)", "en-US-AriaNeural", true),
    SONIA("Female · Sonia (UK)", "en-GB-SoniaNeural", true),
    GUY("Male · Guy (US)", "en-US-GuyNeural", false),
    DAVIS("Male · Davis (US)", "en-US-DavisNeural", false),
    RYAN("Male · Ryan (UK)", "en-GB-RyanNeural", false);

    companion object {
        fun fromNameOrDefault(name: String?): VoiceGender {
            if (name == "FEMALE") return JENNY
            if (name == "MALE") return GUY
            return entries.firstOrNull { it.name == name } ?: JENNY
        }
    }
}

enum class GermanVoice(val label: String, val azureVoiceName: String) {
    KATJA("Female · Katja (DE)", "de-DE-KatjaNeural"),
    CONRAD("Male · Conrad (DE)", "de-DE-ConradNeural");

    companion object {
        fun fromNameOrDefault(name: String?): GermanVoice {
            return entries.firstOrNull { it.name == name } ?: KATJA
        }
    }
}

data class TranslationSettings(
    val backendBaseUrl: String = BuildConfig.DEFAULT_BACKEND_URL,
    val segmentationSilenceMs: Int = 350,
    val initialSilenceMs: Int = 5_000,
    val voiceGender: VoiceGender = VoiceGender.JENNY,
    val germanVoice: GermanVoice = GermanVoice.KATJA,
    val speechSpeed: Float = 1.0f,
    val vadRmsThreshold: Float = 0.025f,
    val subtitleFontSizeSp: Float = 22f,
    val simpleEnglishEnabled: Boolean = false,
    val handsFreeEnabled: Boolean = false,
    val onboardingCompleted: Boolean = false,
) {
    companion object {
        const val DEFAULT_BACKEND_URL = "http://127.0.0.1:8000"

        private val KEY_URL = stringPreferencesKey("backend_url")
        private val KEY_SEG_SILENCE = intPreferencesKey("seg_silence_ms")
        private val KEY_INIT_SILENCE = intPreferencesKey("init_silence_ms")
        private val KEY_VOICE = stringPreferencesKey("voice_gender")
        private val KEY_DE_VOICE = stringPreferencesKey("german_voice")
        private val KEY_SPEED = floatPreferencesKey("speech_speed")
        private val KEY_VAD_RMS = floatPreferencesKey("vad_rms_threshold")
        private val KEY_FONT_SP = floatPreferencesKey("subtitle_font_sp")
        private val KEY_SIMPLE_EN = booleanPreferencesKey("simple_english_enabled")
        private val KEY_HANDS_FREE = booleanPreferencesKey("hands_free_enabled")
        private val KEY_ONBOARDED = booleanPreferencesKey("onboarding_completed")

        fun fromMap(values: Map<String, Any?>, defaultUrl: String = BuildConfig.DEFAULT_BACKEND_URL): TranslationSettings {
            val url = (values[KEY_URL.name] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: defaultUrl
            val seg = (values[KEY_SEG_SILENCE.name] as? Int ?: 350).coerceIn(200, 3_000)
            val init = (values[KEY_INIT_SILENCE.name] as? Int ?: 5_000).coerceIn(1_000, 30_000)
            val voice = VoiceGender.fromNameOrDefault(values[KEY_VOICE.name] as? String)
            val deVoice = GermanVoice.fromNameOrDefault(values[KEY_DE_VOICE.name] as? String)
            val speed = (values[KEY_SPEED.name] as? Float ?: 1.0f).coerceIn(0.8f, 1.5f)
            val vad = (values[KEY_VAD_RMS.name] as? Float ?: 0.025f).coerceIn(0.005f, 0.25f)
            val fontSp = (values[KEY_FONT_SP.name] as? Float ?: 22f).coerceIn(16f, 32f)
            val simple = values[KEY_SIMPLE_EN.name] as? Boolean ?: false
            val handsFree = values[KEY_HANDS_FREE.name] as? Boolean ?: false
            val onboarded = values[KEY_ONBOARDED.name] as? Boolean ?: false
            return TranslationSettings(
                backendBaseUrl = url,
                segmentationSilenceMs = seg,
                initialSilenceMs = init,
                voiceGender = voice,
                germanVoice = deVoice,
                speechSpeed = speed,
                vadRmsThreshold = vad,
                subtitleFontSizeSp = fontSp,
                simpleEnglishEnabled = simple,
                handsFreeEnabled = handsFree,
                onboardingCompleted = onboarded,
            )
        }

        fun flow(context: Context): Flow<TranslationSettings> {
            return context.settingsDataStore.data.map { prefs ->
                TranslationSettings(
                    backendBaseUrl = prefs[KEY_URL]?.trim()?.takeIf { it.isNotBlank() }
                        ?: BuildConfig.DEFAULT_BACKEND_URL,
                    segmentationSilenceMs = (prefs[KEY_SEG_SILENCE] ?: 350).coerceIn(200, 3_000),
                    initialSilenceMs = (prefs[KEY_INIT_SILENCE] ?: 5_000).coerceIn(1_000, 30_000),
                    voiceGender = VoiceGender.fromNameOrDefault(prefs[KEY_VOICE]),
                    germanVoice = GermanVoice.fromNameOrDefault(prefs[KEY_DE_VOICE]),
                    speechSpeed = (prefs[KEY_SPEED] ?: 1.0f).coerceIn(0.8f, 1.5f),
                    vadRmsThreshold = (prefs[KEY_VAD_RMS] ?: 0.025f).coerceIn(0.005f, 0.25f),
                    subtitleFontSizeSp = (prefs[KEY_FONT_SP] ?: 22f).coerceIn(16f, 32f),
                    simpleEnglishEnabled = prefs[KEY_SIMPLE_EN] ?: false,
                    handsFreeEnabled = prefs[KEY_HANDS_FREE] ?: false,
                    onboardingCompleted = prefs[KEY_ONBOARDED] ?: false,
                )
            }
        }

        fun load(context: Context): TranslationSettings = runBlocking {
            flow(context).first()
        }

        suspend fun saveAsync(context: Context, settings: TranslationSettings) {
            context.settingsDataStore.edit { prefs ->
                prefs[KEY_URL] = settings.backendBaseUrl.trim().trimEnd('/')
                prefs[KEY_SEG_SILENCE] = settings.segmentationSilenceMs.coerceIn(200, 3_000)
                prefs[KEY_INIT_SILENCE] = settings.initialSilenceMs.coerceIn(1_000, 30_000)
                prefs[KEY_VOICE] = settings.voiceGender.name
                prefs[KEY_DE_VOICE] = settings.germanVoice.name
                prefs[KEY_SPEED] = settings.speechSpeed.coerceIn(0.8f, 1.5f)
                prefs[KEY_VAD_RMS] = settings.vadRmsThreshold.coerceIn(0.005f, 0.25f)
                prefs[KEY_FONT_SP] = settings.subtitleFontSizeSp.coerceIn(16f, 32f)
                prefs[KEY_SIMPLE_EN] = settings.simpleEnglishEnabled
                prefs[KEY_HANDS_FREE] = settings.handsFreeEnabled
                prefs[KEY_ONBOARDED] = settings.onboardingCompleted
            }
        }

        fun save(context: Context, settings: TranslationSettings) = runBlocking {
            saveAsync(context, settings)
        }
    }
}
