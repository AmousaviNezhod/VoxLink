package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HeadsetOff
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.VoxlinkNative
import com.example.model.AudioOutputRoute
import com.example.model.MicState
import com.example.model.Participant
import com.example.model.VoiceMode
import com.example.ui.components.ActionKind
import com.example.ui.components.BentoMetricTile
import com.example.ui.components.HeroActiveSpeakerBentoCard
import com.example.ui.components.LiveAudioWaveform
import com.example.ui.components.ParticipantBentoTile
import com.example.ui.components.ParticipantCard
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
import com.example.ui.theme.VoxTransmittingRedGlow
import com.example.ui.theme.VoxVoiceActiveGreen
import com.example.ui.theme.VoxVoiceActiveGreenGlow
import com.example.ui.theme.VoxWarningAmber
import com.example.viewmodel.AppScreen
import com.example.viewmodel.VoxViewModel

@Composable
fun VoiceRoomScreen(
    viewModel: VoxViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentRoom by viewModel.currentRoom.collectAsState()
    val participants by viewModel.participants.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val micState by viewModel.micState.collectAsState(initial = MicState.READY)
    val isMuted by viewModel.isMuted.collectAsState()
    val isDeafened by viewModel.isDeafened.collectAsState()
    val localAudioLevel by viewModel.localAudioLevel.collectAsState()
    val masterAudioLevel by viewModel.masterAudioLevel.collectAsState()
    val activeSpeakerText by viewModel.activeSpeakerText.collectAsState(initial = null as String?)
    val pingMs by viewModel.currentPingMs.collectAsState()
    val userName by viewModel.userName.collectAsState()

    val showExitDialog by viewModel.showExitRoomConfirmation.collectAsState()

    val room = currentRoom ?: return

    // Identify current hero speaker (either remote active speaker or local user transmitting)
    val activeSpeakerParticipant = participants.firstOrNull { it.isSpeaking && !it.isLocalUser }
    val isLocalTransmitting = micState == MicState.TRANSMITTING
    val isAnyoneSpeaking = isLocalTransmitting || participants.any { it.isSpeaking }
    val heroSpeakerName = when {
        isLocalTransmitting -> userName
        activeSpeakerParticipant != null -> activeSpeakerParticipant.name
        participants.any { it.isSpeaking && it.isLocalUser } -> userName
        else -> userName
    }
    val heroIsSpeaking = isAnyoneSpeaking

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VoxBackground)
    ) {
        // -------------------------------------------------------------
        // HEADER: Bento Styled Header (Room Tag, Ping Pill, Leave Action)
        // -------------------------------------------------------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VoxBackground)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("room_header"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                // Gradient Icon
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(listOf(VoxPurplePrimary, VoxBlueCyan))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = "VoxLink",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Text(
                        text = "VOXLINK",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        color = VoxTextPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("VoxLink Room ID", room.roomId))
                        }
                    ) {
                        Text(
                            text = "ROOM: ${room.roomName.take(14).uppercase()} #${room.roomId}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = VoxBlueLight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy ID",
                            tint = VoxBlueLight,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                }
            }

            // Right header actions: Ping pill & Leave button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Ping Pill
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(VoxVoiceActiveGreen.copy(alpha = 0.12f))
                        .border(1.dp, VoxVoiceActiveGreen.copy(alpha = 0.25f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(VoxVoiceActiveGreen)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (pingMs > 0) "${pingMs}ms" else "—",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = VoxVoiceActiveGreen
                        )
                    }
                }

                // Leave Room Button
                IconButton(
                    onClick = { viewModel.requestExitRoomConfirmation() },
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .testTag("exit_room_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                        contentDescription = "Exit Room",
                        tint = VoxTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // -------------------------------------------------------------
        // MAIN: Bento Grid Layout
        // -------------------------------------------------------------
        LazyVerticalGrid(
            columns = GridCells.Fixed(6),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp)
        ) {
            // Row 1 & 2 Bento Matrix:
            // Hero Speaker (Col 4) | Metric "X Online" (Col 2)
            //                      | Quick Settings (Col 2)
            item(span = { GridItemSpan(4) }) {
                HeroActiveSpeakerBentoCard(
                    speakerName = heroSpeakerName,
                    isLocalUser = heroSpeakerName == userName,
                    isSpeaking = heroIsSpeaking,
                    avatarColorHex = 0xFF8B5CF6,
                    modifier = Modifier
                        .height(174.dp)
                        .fillMaxWidth()
                )
            }

            item(span = { GridItemSpan(2) }) {
                Column(
                    modifier = Modifier
                        .height(174.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Online Count Bento Tile
                    BentoMetricTile(
                        primaryText = "${participants.size}",
                        secondaryText = "Online",
                        accentColor = VoxTextPrimary,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .weight(1.2f)
                            .fillMaxWidth()
                    )

                    // Quick Settings Action Bento Tile
                    VoxGlassCard(
                        modifier = Modifier
                            .weight(0.8f)
                            .fillMaxWidth()
                            .testTag("room_settings_button"),
                        shape = RoundedCornerShape(18.dp),
                        backgroundColor = VoxPurplePrimary.copy(alpha = 0.12f),
                        borderColor = VoxPurplePrimary.copy(alpha = 0.25f),
                        onClick = { viewModel.navigateTo(AppScreen.SETTINGS) }
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Audio Settings",
                                tint = VoxPurpleLight,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // Row 2: Live Waveform / Subnet Diagnostics Bento Bar
            item(span = { GridItemSpan(6) }) {
                VoxGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    backgroundColor = VoxBentoCardBg
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = activeSpeakerText?.uppercase()
                                    ?: if (heroIsSpeaking) "LIVE AUDIO STREAM" else "CHANNEL IDLE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                                color = if (heroIsSpeaking) VoxVoiceActiveGreen else VoxTextMuted
                            )
                            Text(
                                text = "48 kHz · ${if (settings.audioQuality == com.example.model.AudioQuality.LOW_LATENCY_16K) "16" else "32"} kbps UDP",
                                style = MaterialTheme.typography.labelSmall,
                                color = VoxPurpleLight
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        LiveAudioWaveform(
                            // The playback meter reflects the mixed room output; taking the
                            // stronger level keeps local and remote speech visible together.
                            audioLevel = maxOf(localAudioLevel, masterAudioLevel),
                            isSpeaking = heroIsSpeaking,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Live participants (never fabricate peers in a real session).
            item(span = { GridItemSpan(6) }) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "PEERS IN ROOM (${participants.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = VoxTextMuted
                    )
                    if (participants.size <= 1) {
                        Text(
                            text = "Share the room ID with someone on your Wi-Fi to start talking.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VoxTextSecondary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }

            // Participant Bento Tiles (3-col or 2-col in 6-grid)
            items(participants, key = { it.id }, span = { GridItemSpan(3) }) { participant ->
                val displayParticipant = if (participant.isLocalUser) {
                    participant.copy(
                        isSpeaking = micState == MicState.TRANSMITTING,
                        audioLevel = localAudioLevel
                    )
                } else participant
                ParticipantBentoTile(
                    participant = displayParticipant,
                    modifier = Modifier.fillMaxWidth(),
                    adminActions = if (currentRoom?.hostName == userName || participants.firstOrNull { it.isHost }?.isLocalUser == true) {
                        { target, kind ->
                            when (kind) {
                                ActionKind.MUTE -> viewModel.hostMuteUser(target.id, !target.isMuted)
                                ActionKind.KICK -> viewModel.hostKickUser(target.id)
                                ActionKind.BAN -> viewModel.hostBanUser(target.id)
                            }
                        }
                    } else null,
                    isLocalHost = participants.firstOrNull { it.isHost }?.isLocalUser == true
                )
            }
        }

        // -------------------------------------------------------------
        // FOOTER: Bento Transmission Cockpit
        // -------------------------------------------------------------
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .testTag("voice_control_cockpit"),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = Color(0xFF0A0A10).copy(alpha = 0.95f),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Mode Toggle Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "TRANSMISSION MODE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            letterSpacing = 1.sp,
                            color = VoxTextMuted
                        )
                        Text(
                            text = when (settings.voiceMode) {
                                VoiceMode.PUSH_TO_TALK -> "PUSH-TO-TALK (PTT)"
                                VoiceMode.CONTINUOUS -> "CONTINUOUS STREAM"
                                VoiceMode.VOICE_ACTIVATED -> "VOICE ACTIVATED (VAD)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = VoxBlueLight
                        )
                    }

                    // Mode Switcher Pill
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF1E293B))
                            .clickable {
                                val nextMode = when (settings.voiceMode) {
                                    VoiceMode.PUSH_TO_TALK -> VoiceMode.CONTINUOUS
                                    VoiceMode.CONTINUOUS -> VoiceMode.VOICE_ACTIVATED
                                    VoiceMode.VOICE_ACTIVATED -> VoiceMode.PUSH_TO_TALK
                                }
                                viewModel.updateSettings(settings.copy(voiceMode = nextMode))
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (settings.voiceMode) {
                                            VoiceMode.PUSH_TO_TALK -> VoxBlueCyan
                                            VoiceMode.CONTINUOUS -> VoxPurpleLight
                                            VoiceMode.VOICE_ACTIVATED -> VoxVoiceActiveGreen
                                        }
                                    )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Toggle",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = VoxTextPrimary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // BROADCAST CONTROLS (Left Aux | Giant Bento Broadcast Button | Right Aux)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left Aux: MUTE
                    BentoAuxSquircleButton(
                        icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        label = if (isMuted) "Unmute" else "Mute",
                        isActive = isMuted,
                        activeColor = VoxTransmittingRed,
                        onClick = { viewModel.toggleMute() },
                        modifier = Modifier.testTag("mute_mic_button")
                    )

                    // CENTER GIANT BROADCAST BUTTON
                    BentoBroadcastMicButton(
                        micState = micState,
                        voiceMode = settings.voiceMode,
                        onPress = {
                            when (settings.voiceMode) {
                                VoiceMode.PUSH_TO_TALK -> viewModel.onPttPressed()
                                VoiceMode.CONTINUOUS -> viewModel.toggleContinuousMic()
                                // VAD drives itself from the noise gate; the
                                // button just forces the gate open while held.
                                VoiceMode.VOICE_ACTIVATED -> viewModel.onPttPressed()
                            }
                        },
                        onRelease = {
                            when (settings.voiceMode) {
                                VoiceMode.PUSH_TO_TALK -> viewModel.onPttReleased()
                                VoiceMode.VOICE_ACTIVATED -> viewModel.onPttReleased()
                                VoiceMode.CONTINUOUS -> Unit
                            }
                        },
                        modifier = Modifier.testTag("main_mic_button")
                    )

                    // Right Aux: DEAFEN
                    BentoAuxSquircleButton(
                        icon = if (isDeafened) Icons.Default.HeadsetOff else Icons.Default.Headphones,
                        label = if (isDeafened) "Undeafen" else "Deafen",
                        isActive = isDeafened,
                        activeColor = VoxTransmittingRed,
                        onClick = { viewModel.toggleDeafen() },
                        modifier = Modifier.testTag("deafen_button")
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = if (isMuted || VoxlinkNative.hostMuted.value) "MICROPHONE MUTED" else when (settings.voiceMode) {
                        VoiceMode.PUSH_TO_TALK -> "HOLD TO BROADCAST"
                        VoiceMode.CONTINUOUS -> "TAP TO BROADCAST"
                        VoiceMode.VOICE_ACTIVATED -> "AUTO (VOICE DETECTED) — HOLD TO FORCE"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = VoxTextMuted
                )
            }
        }
    }

    // -------------------------------------------------------------
    // DIALOGS
    // -------------------------------------------------------------
    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissExitRoomConfirmation() },
            containerColor = VoxSurfaceElevated,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Leave Voice Room?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = VoxTextPrimary
                )
            },
            text = {
                Text(
                    text = "You will disconnect from '${room.roomName}' and stop broadcasting packets on this Wi-Fi network.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VoxTextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.exitRoom()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VoxTransmittingRed),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Leave Channel")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissExitRoomConfirmation() }) {
                    Text("Stay", color = VoxTextSecondary)
                }
            }
        )
    }

}

/**
 * Bento Giant Center Mic Button
 */
@Composable
private fun BentoBroadcastMicButton(
    micState: MicState,
    voiceMode: VoiceMode,
    onPress: () -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTransmitting = micState == MicState.TRANSMITTING
    val infiniteTransition = rememberInfiniteTransition(label = "pulse_ptt")
    val pulseRing by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isTransmitting) 1.25f else 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isTransmitting) 600 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ring_scale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(92.dp)
            .pointerInput(voiceMode) {
                detectTapGestures(
                    onPress = {
                        onPress()
                        tryAwaitRelease()
                        onRelease()
                    }
                )
            }
    ) {
        // Glowing animated outer ping ring
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = (size.minDimension / 2) * pulseRing
            drawCircle(
                color = if (isTransmitting) VoxVoiceActiveGreen.copy(alpha = 0.4f) else VoxBlueCyan.copy(alpha = 0.2f),
                radius = radius,
                style = Stroke(width = 2.dp.toPx())
            )
        }

        // Inner glowing core
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(
                    if (isTransmitting) {
                        Brush.linearGradient(listOf(VoxVoiceActiveGreen, Color(0xFF15803D)))
                    } else {
                        Brush.linearGradient(listOf(VoxPurplePrimary, VoxBlueCyan))
                    }
                )
                .border(
                    2.dp,
                    if (isTransmitting) VoxVoiceActiveGreen else Color.White.copy(alpha = 0.3f),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when (micState) {
                    MicState.DISABLED -> Icons.Default.MicOff
                    else -> Icons.Default.Mic
                },
                contentDescription = "Microphone Broadcast",
                tint = Color.White,
                modifier = Modifier.size(34.dp)
            )
        }
    }
}

/**
 * Bento Aux Squircle Button
 */
@Composable
private fun BentoAuxSquircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    isActive: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (isActive) activeColor.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f))
                .border(
                    1.dp,
                    if (isActive) activeColor.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.1f),
                    RoundedCornerShape(16.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isActive) activeColor else VoxTextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = if (isActive) activeColor else VoxTextMuted
        )
    }
}
