package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AudioOutputRoute
import com.example.model.AudioQuality
import com.example.model.VoiceMode
import com.example.ui.components.VoxGlassCard
import com.example.ui.theme.VoxBackground
import com.example.ui.theme.VoxBentoCardBg
import com.example.ui.theme.VoxBlueCyan
import com.example.ui.theme.VoxBlueLight
import com.example.ui.theme.VoxGlassBorder
import com.example.ui.theme.VoxGlassBorderActive
import com.example.ui.theme.VoxIndigo
import com.example.ui.theme.VoxPurpleDark
import com.example.ui.theme.VoxPurpleLight
import com.example.ui.theme.VoxPurplePrimary
import com.example.ui.theme.VoxSurface
import com.example.ui.theme.VoxSurfaceElevated
import com.example.ui.theme.VoxSurfaceVariant
import com.example.ui.theme.VoxTextMuted
import com.example.ui.theme.VoxTextPrimary
import com.example.ui.theme.VoxTextSecondary
import com.example.ui.theme.VoxTransmittingRed
import com.example.ui.theme.VoxVoiceActiveGreen
import com.example.ui.theme.VoxWarningAmber
import com.example.viewmodel.AppScreen
import com.example.viewmodel.VoxViewModel
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: VoxViewModel,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsState()
    val networkStatus by viewModel.networkStatus.collectAsState()
    val localAudioLevel by viewModel.localAudioLevel.collectAsState()
    val currentRoom by viewModel.currentRoom.collectAsState()

    val animatedAudioLevel by animateFloatAsState(
        targetValue = localAudioLevel,
        label = "test_level"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VoxBackground)
            .padding(horizontal = 18.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    if (currentRoom != null) {
                        viewModel.navigateTo(AppScreen.VOICE_ROOM)
                    } else {
                        viewModel.navigateTo(AppScreen.MAIN)
                    }
                },
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.06f))
                    .testTag("settings_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = VoxTextPrimary
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = VoxTextPrimary
                )
                Text(
                    text = "Audio & transmission parameters",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VoxTextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Transmission Mode
        SectionHeader(title = "TRANSMISSION MODE")
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceMode.values().forEach { mode ->
                    val isSelected = settings.voiceMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isSelected) VoxPurplePrimary.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { viewModel.updateSettings(settings.copy(voiceMode = mode)) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) VoxPurpleLight else VoxTextPrimary
                            )
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = VoxTextSecondary
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = VoxPurpleLight,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Microphone Sensitivity & Live VU Meter
        SectionHeader(title = "MICROPHONE SENSITIVITY & GAIN")
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "Live Microphone VU Test Level",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = VoxTextPrimary
                )
                Spacer(modifier = Modifier.height(10.dp))

                // Live VU Meter Bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF141420))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction = animatedAudioLevel.coerceIn(0f, 1f))
                            .height(16.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        VoxBlueCyan,
                                        VoxVoiceActiveGreen,
                                        if (animatedAudioLevel > 0.8f) VoxTransmittingRed else VoxVoiceActiveGreen
                                    )
                                )
                            )
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Noise Gate Threshold
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Noise Gate Threshold",
                        style = MaterialTheme.typography.labelMedium,
                        color = VoxTextSecondary
                    )
                    Text(
                        text = "${(settings.noiseGateThreshold * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = VoxPurpleLight
                    )
                }
                Slider(
                    value = settings.noiseGateThreshold,
                    onValueChange = { viewModel.updateSettings(settings.copy(noiseGateThreshold = it)) },
                    valueRange = 0.05f..0.60f,
                    colors = SliderDefaults.colors(
                        thumbColor = VoxPurplePrimary,
                        activeTrackColor = VoxPurplePrimary,
                        inactiveTrackColor = VoxSurfaceVariant
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Input Gain
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Microphone Gain Multiplier",
                        style = MaterialTheme.typography.labelMedium,
                        color = VoxTextSecondary
                    )
                    Text(
                        text = "${(settings.inputGain * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = VoxPurpleLight
                    )
                }
                Slider(
                    value = settings.inputGain,
                    onValueChange = { viewModel.updateSettings(settings.copy(inputGain = it)) },
                    valueRange = 0.5f..2.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = VoxBlueCyan,
                        activeTrackColor = VoxBlueCyan,
                        inactiveTrackColor = VoxSurfaceVariant
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Audio Output Routing
        SectionHeader(title = "AUDIO OUTPUT DEVICE")
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AudioOutputRoute.values().forEach { route ->
                    val isSelected = settings.outputRoute == route
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isSelected) VoxPurplePrimary.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { viewModel.updateSettings(settings.copy(outputRoute = route)) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = when (route) {
                                    AudioOutputRoute.SPEAKERPHONE -> Icons.Default.VolumeUp
                                    AudioOutputRoute.EARPIECE -> Icons.Default.PhoneInTalk
                                    AudioOutputRoute.BLUETOOTH -> Icons.Default.Headphones
                                },
                                contentDescription = null,
                                tint = if (isSelected) VoxPurpleLight else VoxTextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = route.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) VoxPurpleLight else VoxTextPrimary
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = VoxPurpleLight,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Platform exposes a combined voice-communication processing preset.
        SectionHeader(title = "HARDWARE AUDIO ENHANCEMENTS")
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                SettingSwitchRow(
                    title = "Hardware Voice Processing (AEC + NS)",
                    subtitle = "Use the phone's voice-call preset for echo and noise reduction",
                    checked = settings.voiceProcessingEnabled,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(voiceProcessingEnabled = it)) }
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Network Diagnostics
        SectionHeader(title = "NETWORK DIAGNOSTICS")
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            backgroundColor = Color.White.copy(alpha = 0.04f)
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DiagRow(label = "Interface Type", value = networkStatus.networkName)
                DiagRow(label = "Local IP Address", value = networkStatus.localIp)
                DiagRow(label = "Broadcast Address", value = networkStatus.broadcastIp)
                DiagRow(label = "UDP Hub Port", value = "${settings.port}")
                DiagRow(label = "Discovery Port", value = "42888 (mDNS/UDP)")
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // App Version
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            backgroundColor = Color.White.copy(alpha = 0.03f)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(VoxPurplePrimary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "About",
                        tint = VoxPurpleLight,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column {
                    Text(
                        text = "VoxLink Local Voice Comm v1.0",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = VoxTextPrimary
                    )
                    Text(
                        text = "Engineered for local Wi-Fi low-latency mesh communications.",
                        style = MaterialTheme.typography.labelSmall,
                        color = VoxTextMuted
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(32.dp))
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = VoxTextMuted,
        letterSpacing = 1.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = VoxTextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = VoxTextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = VoxTextPrimary,
                checkedTrackColor = VoxPurplePrimary,
                uncheckedThumbColor = VoxTextMuted,
                uncheckedTrackColor = VoxSurfaceVariant
            )
        )
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = VoxTextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = VoxTextPrimary
        )
    }
}
