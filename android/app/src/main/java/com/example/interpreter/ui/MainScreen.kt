package com.example.interpreter.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.interpreter.BuildConfig
import com.example.interpreter.audio.AudioLoopbackState
import com.example.interpreter.audio.PipelineStatus
import com.example.interpreter.translation.ConversationMode
import com.example.interpreter.translation.GermanVoice
import com.example.interpreter.translation.RecognizerStatus
import com.example.interpreter.translation.TranslationSettings
import com.example.interpreter.translation.VoiceGender
import java.util.Locale

private val BgDark = Color(0xFFF4F4F4)
private val SurfaceDark = Color(0xFFFFFFFF)
private val SurfaceAltDark = Color(0xFFEBEBEB)
private val MutedDark = Color(0xFFE5E5E5)
private val AccentDark = Color(0xFF0D0D0D)
private val BorderSubtle = Color(0xFFE2E2E2)
private val PrimaryEmerald = Color(0xFF0D0D0D)
private val PrimaryFg = Color(0xFFFFFFFF)
private val DestructiveRed = Color(0xFFDC2626)
private val TextPrimary = Color(0xFF111111)
private val TextMuted = Color(0xFF6B7280)
private val TextGerman = Color(0xFF4B5563)
private val TextPartial = Color(0xFF9CA3AF)
private val SimpleGreen = Color(0xFF15803D)
private val SimpleGreenOnBlack = Color(0xFF79EB8A)
private val CardBlack = Color(0xFF0D0D0D)
private val TextOnBlack = Color(0xFFFAFAFA)
private val TextMutedOnBlack = Color(0xFF9CA3AF)
private val ChipGreenBg = Color(0xFFDCFCE7)
private val ChipGreenFg = Color(0xFF15803D)
private val ChipRedBg = Color(0xFFFEE2E2)
private val ChipRedFg = Color(0xFFB91C1C)
private val ChipAmberBg = Color(0xFFFEF3C7)
private val ChipAmberFg = Color(0xFFB45309)

private enum class ActiveScreen {
    MAIN,
    SETTINGS,
    DEBUG,
}

@Composable
fun MainScreen(
    hasRequiredPermissions: Boolean,
    missingPermissions: List<String>,
    onRequestPermissions: () -> Unit,
    state: AudioLoopbackState,
    logLines: List<String>,
    currentSettings: TranslationSettings,
    availableWavFiles: List<String>,
    onCompleteOnboarding: () -> Unit,
    onSaveSettings: (TranslationSettings) -> Unit,
    onPreviewVoice: (VoiceGender, Float) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSpeakPressed: () -> Unit,
    onSpeakReleased: () -> Unit,
    onRefreshDevices: () -> Unit,
    onClearStats: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onImportWav: () -> Unit,
    onStartFileTest: (String, Int) -> Unit,
    requestedScreen: String? = null,
) {
    var activeScreen by remember { mutableStateOf(ActiveScreen.MAIN) }
    LaunchedEffect(requestedScreen) {
        if (requestedScreen == "settings") activeScreen = ActiveScreen.SETTINGS
        else if (requestedScreen == "main") activeScreen = ActiveScreen.MAIN
        else if (requestedScreen == "debug" && BuildConfig.DEBUG) activeScreen = ActiveScreen.DEBUG
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = BgDark,
    ) { innerPadding ->
        if (!currentSettings.onboardingCompleted || !hasRequiredPermissions) {
            OnboardingScreen(
                hasRequiredPermissions = hasRequiredPermissions,
                missingPermissions = missingPermissions,
                onRequestPermissions = onRequestPermissions,
                onOpenBatterySettings = onOpenBatterySettings,
                onGetStarted = onCompleteOnboarding,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(20.dp)
            )
        } else {
            when (activeScreen) {
                ActiveScreen.MAIN -> InterpreterMainView(
                    state = state,
                    settings = currentSettings,
                    onFontSizeChange = { newSize ->
                        onSaveSettings(currentSettings.copy(subtitleFontSizeSp = newSize))
                    },
                    onToggleHandsFree = { enabled ->
                        onSaveSettings(currentSettings.copy(handsFreeEnabled = enabled))
                    },
                    onStart = onStart,
                    onStop = onStop,
                    onSpeakPressed = onSpeakPressed,
                    onSpeakReleased = onSpeakReleased,
                    onOpenSettings = { activeScreen = ActiveScreen.SETTINGS },
                    onOpenDebug = { activeScreen = ActiveScreen.DEBUG },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )

                ActiveScreen.SETTINGS -> VoiceAndAppSettingsScreen(
                    initial = currentSettings,
                    onPreviewVoice = onPreviewVoice,
                    onSave = { updated ->
                        onSaveSettings(updated)
                        activeScreen = ActiveScreen.MAIN
                    },
                    onCancel = { activeScreen = ActiveScreen.MAIN },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp)
                )

                ActiveScreen.DEBUG -> {
                    if (BuildConfig.DEBUG) {
                        DebugDiagnosticsScreen(
                            state = state,
                            logLines = logLines,
                            availableWavFiles = availableWavFiles,
                            onRefreshDevices = onRefreshDevices,
                            onClearStats = onClearStats,
                            onImportWav = onImportWav,
                            onStartFileTest = onStartFileTest,
                            onStop = onStop,
                            onBack = { activeScreen = ActiveScreen.MAIN },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .padding(14.dp)
                        )
                    } else {
                        activeScreen = ActiveScreen.MAIN
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingScreen(
    hasRequiredPermissions: Boolean,
    missingPermissions: List<String>,
    onRequestPermissions: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onGetStarted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Live DE → EN Interpreter",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = TextPrimary,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("How to Use", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("1. Connect Bluetooth earphones (A2DP or LE Audio). Speaker playback is disabled.", color = TextGerman, style = MaterialTheme.typography.bodySmall)
                Text("2. Point your phone's built-in mic toward the German speaker.", color = TextGerman, style = MaterialTheme.typography.bodySmall)
                Text("3. Tap Start and hear English translation in your earphones.", color = TextGerman, style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Required Permissions & Battery", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("• Microphone (RECORD_AUDIO): captures German speech.", color = TextGerman, style = MaterialTheme.typography.bodySmall)
                Text("• Bluetooth (BLUETOOTH_CONNECT): routes English audio to your earphones.", color = TextGerman, style = MaterialTheme.typography.bodySmall)
                Text("• Notifications (POST_NOTIFICATIONS): keeps the foreground service active.", color = TextGerman, style = MaterialTheme.typography.bodySmall)
                if (!hasRequiredPermissions && missingPermissions.isNotEmpty()) {
                    Text(
                        text = "Missing: ${missingPermissions.joinToString(", ")}",
                        color = ChipRedFg,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!hasRequiredPermissions) {
                        Button(onClick = onRequestPermissions, modifier = Modifier.weight(1f)) {
                            Text("Grant Permissions")
                        }
                    }
                    OutlinedButton(onClick = onOpenBatterySettings, modifier = Modifier.weight(1f)) {
                        Text("Battery Settings")
                    }
                }
            }
        }

        Button(
            onClick = onGetStarted,
            enabled = hasRequiredPermissions,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(if (hasRequiredPermissions) "Get Started" else "Grant Permissions Above First")
        }
    }
}

@Composable
private fun InterpreterMainView(
    state: AudioLoopbackState,
    settings: TranslationSettings,
    onFontSizeChange: (Float) -> Unit,
    onToggleHandsFree: (Boolean) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSpeakPressed: () -> Unit,
    onSpeakReleased: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDebug: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sourceListState = rememberLazyListState()
    val translatedListState = rememberLazyListState()
    val entries = state.subtitleEntries
    val hasPartial = state.germanPartial.isNotBlank() || state.englishPartial.isNotBlank()
    val running = state.isActiveOrPaused
    var selectedModeIndex by remember(settings.handsFreeEnabled) {
        mutableStateOf(if (settings.handsFreeEnabled) 2 else 1)
    }
    var showTextControls by remember { mutableStateOf(false) }

    LaunchedEffect(entries.size, state.germanPartial, state.englishPartial) {
        val totalItems = entries.size + if (hasPartial) 1 else 0
        if (totalItems > 0) {
            sourceListState.animateScrollToItem(totalItems - 1)
            translatedListState.animateScrollToItem(totalItems - 1)
        }
    }

    val chipInfo = resolveStateChip(state)
    val remMin = (state.monthlyRemainingSeconds / 60.0).coerceAtLeast(0.0)
    val tierProgress = (remMin / 270.0).toFloat().coerceIn(0f, 1f)
    val latestIsUserEn = entries.lastOrNull()?.isUserEnglish == true

    Column(
        modifier = modifier
            .background(BgDark)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Minimalist Apple/Nothing-inspired Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Status Pill
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(SurfaceDark)
                    .border(1.dp, BorderSubtle, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(chipInfo.fg)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = chipInfo.label,
                    color = TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }

            // Settings & Debug circular/pill actions
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, BorderSubtle),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SurfaceDark,
                        contentColor = TextPrimary,
                    ),
                ) {
                    Text("Settings", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                if (BuildConfig.DEBUG) {
                    OutlinedButton(
                        onClick = onOpenDebug,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, BorderSubtle),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SurfaceDark,
                            contentColor = TextMuted,
                        ),
                    ) {
                        Text("Debug", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }

        // Mode Pills Row + Quota Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(SurfaceDark)
                    .border(1.dp, BorderSubtle, RoundedCornerShape(50))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val modes = listOf("Listen", "Speak", "Hands-Free")
                modes.forEachIndexed { index, label ->
                    val selected = selectedModeIndex == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) CardBlack else Color.Transparent)
                            .clickable {
                                selectedModeIndex = index
                                val wantsHandsFree = index == 2
                                if (wantsHandsFree != settings.handsFreeEnabled) {
                                    onToggleHandsFree(wantsHandsFree)
                                }
                            }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) TextOnBlack else TextMuted,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(
                modifier = Modifier
                    .width(92.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceDark)
                    .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            ) {
                Text(
                    text = String.format(Locale.US, "%.0f/270m", remMin),
                    color = if (state.monthlyWarningReached) ChipAmberFg else TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.height(3.dp))
                LinearProgressIndicator(
                    progress = { tierProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(50)),
                    color = if (state.monthlyWarningReached) ChipAmberFg else CardBlack,
                    trackColor = MutedDark,
                )
            }
        }

        // Banners (Speaker playback + Errors + Simple mode)
        if (state.isPlayingGermanOnSpeaker) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ChipAmberBg)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "Playing German on phone speaker",
                    color = ChipAmberFg,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        val bannerError = buildClearErrorMessage(state)
        if (bannerError != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ChipRedBg)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = bannerError,
                    color = ChipRedFg,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        // Split Dual-Card View (Top White Source Card + Bottom Jet-Black Translation Card + Center Swap Badge)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // TOP WHITE CARD — Heard / Source Speech
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.46f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(SurfaceDark)
                        .border(1.dp, BorderSubtle, RoundedCornerShape(24.dp))
                        .padding(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(BgDark)
                                .border(1.dp, BorderSubtle, RoundedCornerShape(50))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (latestIsUserEn) "From · English" else "From · German",
                                color = TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (settings.simpleEnglishEnabled) {
                            Text(
                                text = "Simple mode: subtitles only",
                                color = SimpleGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(
                        state = sourceListState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (entries.isEmpty() && !hasPartial) {
                            item {
                                Text(
                                    text = if (running) "Listening..." else "Press Start and speak German or English.",
                                    color = TextMuted,
                                    fontSize = (settings.subtitleFontSizeSp * 0.9f).coerceAtLeast(16f).sp,
                                    fontWeight = FontWeight.Normal,
                                )
                            }
                        } else {
                            items(entries, key = { "src-${it.id}" }) { entry ->
                                val srcLine = if (entry.isUserEnglish) entry.english else entry.german
                                if (srcLine.isNotBlank()) {
                                    Text(
                                        text = srcLine,
                                        color = if (entry == entries.lastOrNull()) TextPrimary else TextMuted,
                                        fontSize = (settings.subtitleFontSizeSp * 0.85f).coerceAtLeast(15f).sp,
                                        lineHeight = (settings.subtitleFontSizeSp * 1.15f).sp,
                                        fontWeight = if (entry == entries.lastOrNull()) FontWeight.Medium else FontWeight.Normal,
                                    )
                                }
                            }
                            if (state.germanPartial.isNotBlank()) {
                                item {
                                    Text(
                                        text = state.germanPartial,
                                        color = TextPartial,
                                        fontStyle = FontStyle.Italic,
                                        fontSize = (settings.subtitleFontSizeSp * 0.85f).coerceAtLeast(15f).sp,
                                    )
                                }
                            }
                        }
                    }
                }

                // BOTTOM JET-BLACK CARD — Translated Speech
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.54f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(CardBlack)
                        .padding(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF1C1C1E))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (latestIsUserEn) "To · German" else "To · English",
                                color = TextOnBlack,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        val lastDir = entries.lastOrNull()?.directionLabel
                        if (lastDir != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (lastDir == "unclear") Color(0xFF3F1D1D) else Color(0xFF1F2937))
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = lastDir,
                                    color = if (lastDir == "unclear") Color(0xFFFCA5A5) else TextMutedOnBlack,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(
                        state = translatedListState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (entries.isEmpty() && !hasPartial) {
                            item {
                                Text(
                                    text = "Drücken Sie Start und sprechen Sie Deutsch oder Englisch.",
                                    color = TextMutedOnBlack,
                                    fontSize = (settings.subtitleFontSizeSp * 0.88f).coerceAtLeast(15f).sp,
                                )
                            }
                        } else {
                            items(entries, key = { "tgt-${it.id}" }) { entry ->
                                val tgtLine = if (entry.isUserEnglish) entry.german else entry.english
                                val isLatest = entry == entries.lastOrNull() && state.englishPartial.isBlank()
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = tgtLine,
                                        color = if (isLatest) TextOnBlack else TextMutedOnBlack,
                                        fontSize = settings.subtitleFontSizeSp.sp,
                                        lineHeight = (settings.subtitleFontSizeSp * 1.25f).sp,
                                        fontWeight = if (isLatest) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    if (!entry.simpleEnglish.isNullOrBlank()) {
                                        Text(
                                            text = "Simple: ${entry.simpleEnglish}",
                                            color = SimpleGreenOnBlack,
                                            fontSize = (settings.subtitleFontSizeSp * 0.78f).coerceAtLeast(14f).sp,
                                        )
                                    }
                                }
                            }
                            if (state.englishPartial.isNotBlank()) {
                                item {
                                    Text(
                                        text = state.englishPartial,
                                        color = TextMutedOnBlack,
                                        fontStyle = FontStyle.Italic,
                                        fontSize = settings.subtitleFontSizeSp.sp,
                                        lineHeight = (settings.subtitleFontSizeSp * 1.25f).sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Overlapping Center Circular Swap / Mode Indicator (matching screenshot)
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 18.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(CardBlack)
                    .border(3.dp, BgDark, CircleShape)
                    .clickable { onToggleHandsFree(!settings.handsFreeEnabled) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "⇄",
                    color = TextOnBlack,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Collapsible Text Settings Card (triggered by Tt button, like screenshot 1 center)
        if (showTextControls) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(SurfaceDark)
                    .border(1.dp, BorderSubtle, RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Size", color = TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Slider(
                    value = settings.subtitleFontSizeSp,
                    onValueChange = onFontSizeChange,
                    valueRange = 16f..32f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = CardBlack,
                        activeTrackColor = CardBlack,
                        inactiveTrackColor = MutedDark,
                    ),
                )
                Text(
                    text = "${settings.subtitleFontSizeSp.toInt()}sp",
                    color = TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // Floating Capsule Bottom Dock (Tt | Start/Stop | Hold to Speak English)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .background(SurfaceDark)
                .border(1.dp, BorderSubtle, RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Tt Font Size toggle circle
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (showTextControls) CardBlack else BgDark)
                    .border(1.dp, BorderSubtle, CircleShape)
                    .clickable { showTextControls = !showTextControls },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Tt",
                    color = if (showTextControls) TextOnBlack else TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Start / Stop pill
            Button(
                onClick = if (running) onStop else onStart,
                enabled = running || !state.monthlyLimitReached,
                modifier = Modifier
                    .weight(0.42f)
                    .height(46.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (running) DestructiveRed else CardBlack,
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(50),
            ) {
                Text(
                    text = if (running) "Stop" else "Start",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Hold to Speak English pill
            val haptic = LocalHapticFeedback.current
            val speakEnabled = running && selectedModeIndex != 0
            val isHoldingSpeak = state.conversationMode == ConversationMode.SPEAK_CAPTURE
            Box(
                modifier = Modifier
                    .weight(0.58f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        when {
                            !speakEnabled -> BgDark
                            isHoldingSpeak -> Color(0xFFD97706)
                            else -> CardBlack
                        }
                    )
                    .border(
                        width = 1.dp,
                        color = if (speakEnabled) Color.Transparent else BorderSubtle,
                        shape = RoundedCornerShape(50),
                    )
                    .then(
                        if (speakEnabled) {
                            Modifier.pointerInput(Unit) {
                                detectTapGestures(
                                    onPress = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSpeakPressed()
                                        tryAwaitRelease()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSpeakReleased()
                                    }
                                )
                            }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (state.conversationMode) {
                        ConversationMode.SPEAK_CAPTURE -> "Speaking…"
                        ConversationMode.SPEAK_PLAYBACK -> "Playing DE…"
                        ConversationMode.LISTEN -> "Hold to Speak EN"
                    },
                    color = if (speakEnabled) TextOnBlack else TextMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        Text(
            text = "Raise phone volume for the other person",
            color = TextMuted,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

private data class StateChipVisual(val label: String, val bg: Color, val fg: Color)

private fun resolveStateChip(state: AudioLoopbackState): StateChipVisual {
    return when {
        state.conversationMode == ConversationMode.SPEAK_CAPTURE ->
            StateChipVisual("Speak: Listening (EN)", ChipAmberBg, ChipAmberFg)
        state.conversationMode == ConversationMode.SPEAK_PLAYBACK ->
            StateChipVisual("Speak: Playing German", ChipAmberBg, ChipAmberFg)
        state.status == PipelineStatus.PAUSED_BLUETOOTH_DISCONNECTED || !state.bluetoothConnected ->
            StateChipVisual("Bluetooth disconnected", ChipRedBg, ChipRedFg)
        state.recognizerStatus == RecognizerStatus.RECONNECTING ->
            StateChipVisual("Reconnecting", ChipAmberBg, ChipAmberFg)
        state.status == PipelineStatus.RUNNING && state.isTranslating ->
            StateChipVisual("Translating", ChipGreenBg, ChipGreenFg)
        state.status == PipelineStatus.RUNNING && state.recognizerStatus == RecognizerStatus.LISTENING ->
            StateChipVisual("Listening", ChipGreenBg, ChipGreenFg)
        state.status == PipelineStatus.RUNNING ->
            StateChipVisual("Connecting", ChipAmberBg, ChipAmberFg)
        else ->
            StateChipVisual("Idle", SurfaceAltDark, TextGerman)
    }
}

private fun buildClearErrorMessage(state: AudioLoopbackState): String? {
    return when {
        state.monthlyLimitReached -> "Monthly free quota reached (4.5h / 270 min). Hard stopped."
        !state.speakStatusMessage.isNullOrBlank() -> state.speakStatusMessage
        !state.errorMessage.isNullOrBlank() -> state.errorMessage
        state.recognizerErrorDetail != null -> state.recognizerErrorDetail
        !state.bluetoothConnected -> "No Bluetooth A2DP / LE Audio earphones connected."
        else -> null
    }
}

@Composable
private fun VoiceAndAppSettingsScreen(
    initial: TranslationSettings,
    onPreviewVoice: (VoiceGender, Float) -> Unit,
    onSave: (TranslationSettings) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var baseUrl by remember(initial) { mutableStateOf(initial.backendBaseUrl) }
    var segSilence by remember(initial) { mutableStateOf(initial.segmentationSilenceMs.toString()) }
    var initSilence by remember(initial) { mutableStateOf(initial.initialSilenceMs.toString()) }
    var voiceGender by remember(initial) { mutableStateOf(initial.voiceGender) }
    var germanVoice by remember(initial) { mutableStateOf(initial.germanVoice) }
    var speed by remember(initial) { mutableStateOf(initial.speechSpeed) }
    var vadThreshold by remember(initial) { mutableStateOf(initial.vadRmsThreshold) }
    var fontSizeSp by remember(initial) { mutableStateOf(initial.subtitleFontSizeSp) }
    var simpleEnglish by remember(initial) { mutableStateOf(initial.simpleEnglishEnabled) }
    var handsFree by remember(initial) { mutableStateOf(initial.handsFreeEnabled) }

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = TextPrimary)

        // Voice Picker + Preview
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("English Neural Voice", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(onClick = { onPreviewVoice(voiceGender, speed) }) {
                        Text("Preview Voice")
                    }
                }
                VoiceGender.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { voiceGender = option }
                    ) {
                        RadioButton(selected = voiceGender == option, onClick = { voiceGender = option })
                        Text(option.label, color = TextPrimary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // German Speaker Voice (for Hold-to-Speak mode)
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("German Speaker Voice (Speak Mode)", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                GermanVoice.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { germanVoice = option }
                    ) {
                        RadioButton(selected = germanVoice == option, onClick = { germanVoice = option })
                        Text(option.label, color = TextPrimary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Speed & Font Size
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderSubtle),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Playback Speed · ${String.format(Locale.US, "%.1fx", speed)}", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Slider(
                    value = speed,
                    onValueChange = { speed = it },
                    valueRange = 0.8f..1.5f,
                    colors = SliderDefaults.colors(thumbColor = PrimaryEmerald, activeTrackColor = PrimaryEmerald, inactiveTrackColor = MutedDark),
                )

                Text("Subtitle Font Size · ${fontSizeSp.toInt()}sp", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Slider(
                    value = fontSizeSp,
                    onValueChange = { fontSizeSp = it },
                    valueRange = 16f..32f,
                    colors = SliderDefaults.colors(thumbColor = PrimaryEmerald, activeTrackColor = PrimaryEmerald, inactiveTrackColor = MutedDark),
                )
            }
        }

        // Simple-English Mode toggle
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderSubtle),
            shape = RoundedCornerShape(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Simple-English subtitles", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Simple mode: subtitles only (never delays audio)", color = TextGerman, style = MaterialTheme.typography.labelSmall)
                }
                Switch(
                    checked = simpleEnglish,
                    onCheckedChange = { simpleEnglish = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = PrimaryFg, checkedTrackColor = PrimaryEmerald),
                )
            }
        }

        // Hands-free Two-Way Mode toggle (default OFF)
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderSubtle),
            shape = RoundedCornerShape(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Hands-Free mode", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Dual DE<->EN recognizers + arbiter (2x quota, 4h limit)", color = TextGerman, style = MaterialTheme.typography.labelSmall)
                }
                Switch(
                    checked = handsFree,
                    onCheckedChange = { handsFree = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = PrimaryFg, checkedTrackColor = PrimaryEmerald),
                )
            }
        }

        // Debug Tuning fields (Debug builds only)
        if (BuildConfig.DEBUG) {
            Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Debug Tuning", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Backend Base URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = segSilence,
                        onValueChange = { segSilence = it.filter { c -> c.isDigit() } },
                        label = { Text("Segmentation Silence (ms)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = initSilence,
                        onValueChange = { initSilence = it.filter { c -> c.isDigit() } },
                        label = { Text("Initial Silence (ms)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("VAD RMS Threshold: ${String.format(Locale.US, "%.3f", vadThreshold)}", color = TextGerman, style = MaterialTheme.typography.labelSmall)
                    Slider(value = vadThreshold, onValueChange = { vadThreshold = it }, valueRange = 0.005f..0.15f)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, BorderSubtle),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
            ) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    val seg = segSilence.toIntOrNull()?.coerceIn(200, 3_000) ?: 350
                    val init = initSilence.toIntOrNull()?.coerceIn(1_000, 30_000) ?: 5_000
                    onSave(
                        initial.copy(
                            backendBaseUrl = baseUrl.trim().ifBlank { BuildConfig.DEFAULT_BACKEND_URL },
                            segmentationSilenceMs = seg,
                            initialSilenceMs = init,
                            voiceGender = voiceGender,
                            germanVoice = germanVoice,
                            speechSpeed = speed,
                            vadRmsThreshold = vadThreshold,
                            subtitleFontSizeSp = fontSizeSp,
                            simpleEnglishEnabled = simpleEnglish,
                            handsFreeEnabled = handsFree,
                        )
                    )
                },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryEmerald, contentColor = PrimaryFg),
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DebugDiagnosticsScreen(
    state: AudioLoopbackState,
    logLines: List<String>,
    availableWavFiles: List<String>,
    onRefreshDevices: () -> Unit,
    onClearStats: () -> Unit,
    onImportWav: () -> Unit,
    onStartFileTest: (String, Int) -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Debug Diagnostics", color = TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRefreshDevices) { Text("Refresh") }
                Button(onClick = onBack) { Text("Back") }
            }
        }

        // Phase 1 routing & reliability
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill("Mic: Built-in", state.isMicBuiltIn, Modifier.weight(1f))
                    val outLabel = if (state.outputTransportLabel != "None") "Output: ${state.outputTransportLabel}" else "Output: A2DP / LE"
                    StatusPill(outLabel, state.isOutputBluetoothMedia, Modifier.weight(1f))
                }
                Text("Input: ${state.preferredInputLabel}", color = TextGerman, style = MaterialTheme.typography.bodySmall)
                Text("Routed input: ${state.routedInputLabel}", color = TextPrimary, style = MaterialTheme.typography.bodySmall)
                Text("Output: ${state.preferredOutputLabel}", color = TextGerman, style = MaterialTheme.typography.bodySmall)
                Text("Routed output: ${state.routedOutputLabel}", color = TextPrimary, style = MaterialTheme.typography.bodySmall)
                Text(
                    text = String.format(
                        Locale.US,
                        "Speed: %.1fx | Queue: %d ms | Reconn: %d | Proactive: %d | VoiceSwaps: %d",
                        state.activePlaybackSpeed,
                        state.queueDepthMs,
                        state.reconnectCount,
                        state.proactiveRestarts,
                        state.voiceSwapRebuilds
                    ),
                    color = TextGerman,
                    style = MaterialTheme.typography.labelSmall,
                )
                LinearProgressIndicator(
                    progress = { state.rmsLevel.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                )
                state.lastArbiterDebug?.let { arb ->
                    Text("Arbiter: $arb", color = ChipAmberFg, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // Latency stats
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val recMed = state.latencySummary.medianTotalMs?.let { "${it} ms" } ?: "-"
                val recP95 = state.latencySummary.p95TotalMs?.let { "${it} ms" } ?: "-"
                val e2eMed = state.latencySummary.medianTrueEndToEndMs?.let { "${it} ms" } ?: "-"
                val e2eP95 = state.latencySummary.p95TrueEndToEndMs?.let { "${it} ms" } ?: "-"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Latency Stats (n=${state.latencySummary.count})", color = TextPrimary, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = onClearStats) { Text("Clear stats") }
                }
                Text("recognized -> AudioTrack: Median $recMed | P95 $recP95", color = TextPrimary, style = MaterialTheme.typography.labelSmall)
                Text("true_end_to_end: Median $e2eMed | P95 $e2eP95", color = SimpleGreen, style = MaterialTheme.typography.labelSmall)
                if (state.latencySummary.lastTen.isNotEmpty()) {
                    Text(
                        text = state.latencySummary.lastTen.joinToString(", ") { "#${it.segmentId}:${it.totalDelayMs}/${it.trueEndToEndMs}ms" },
                        color = TextGerman,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        // Last Session Report
        state.lastSessionReport?.let { rep ->
            Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Last Session (${rep.sessionId})", color = TextPrimary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("Dur: ${rep.durationSec}s | Segs: ${rep.segments} | Reconn: ${rep.reconnectCount} | Proactive: ${rep.proactiveRestarts} | VoiceSwaps: ${rep.voiceSwapRebuilds}", color = TextGerman, style = MaterialTheme.typography.labelSmall)
                    Text("Drop: ${rep.droppedAudioMs}ms | MaxQ: ${rep.maxBacklogMs}ms", color = TextGerman, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // File Test Mode
        FileTestCard(
            availableWavFiles = availableWavFiles,
            isRunning = state.isActiveOrPaused,
            limitReached = state.monthlyLimitReached,
            activeFileTestName = state.activeFileTestName,
            onImportWav = onImportWav,
            onStartFileTest = onStartFileTest,
            onStop = onStop,
        )

        // 100-line audio log
        Text("Audio Log (${logLines.size}/100)", color = TextGerman, style = MaterialTheme.typography.labelSmall)
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF06090D))
                .padding(8.dp)
        ) {
            items(logLines) { line ->
                Text(
                    text = line,
                    color = Color(0xFFD7E0EA),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun FileTestCard(
    availableWavFiles: List<String>,
    isRunning: Boolean,
    limitReached: Boolean,
    activeFileTestName: String?,
    onImportWav: () -> Unit,
    onStartFileTest: (String, Int) -> Unit,
    onStop: () -> Unit,
) {
    var selectedFile by remember(availableWavFiles) {
        mutableStateOf(availableWavFiles.firstOrNull().orEmpty())
    }
    var loopsText by remember { mutableStateOf("1") }

    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("File Test Mode (Debug Only)", color = TextPrimary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = onImportWav, enabled = !isRunning) {
                    Text("Import WAV")
                }
            }

            if (activeFileTestName != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Running: $activeFileTestName", color = ChipGreenFg, style = MaterialTheme.typography.labelSmall)
                    Button(onClick = onStop, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))) {
                        Text("Stop")
                    }
                }
            } else if (availableWavFiles.isEmpty()) {
                Text("No .wav in filesDir. Push to /sdcard/Download and tap Import WAV.", color = TextGerman, style = MaterialTheme.typography.labelSmall)
            } else {
                availableWavFiles.forEach { fileName ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isRunning) { selectedFile = fileName }
                    ) {
                        RadioButton(selected = selectedFile == fileName, onClick = { if (!isRunning) selectedFile = fileName })
                        Text(fileName, color = TextPrimary, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = loopsText,
                        onValueChange = { loopsText = it.filter { c -> c.isDigit() } },
                        label = { Text("Loops") },
                        singleLine = true,
                        modifier = Modifier.width(90.dp),
                    )
                    Button(
                        onClick = {
                            val loops = loopsText.toIntOrNull()?.coerceIn(1, 50) ?: 1
                            if (selectedFile.isNotBlank()) {
                                onStartFileTest(selectedFile, loops)
                            }
                        },
                        enabled = !isRunning && !limitReached && selectedFile.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Run File Test")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    ok: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (ok) ChipGreenBg else ChipRedBg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ok) ChipGreenFg else ChipRedFg)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (ok) ChipGreenFg else ChipRedFg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
