package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.NetworkStatus
import com.example.model.Participant
import com.example.ui.theme.VoxBackground
import com.example.ui.theme.VoxBentoBorder
import com.example.ui.theme.VoxBentoCardBg
import com.example.ui.theme.VoxBentoCardBgSolid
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
import kotlin.math.sin

/**
 * Bento Grid Card Container
 */
@Composable
fun VoxGlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    borderColor: Color = VoxGlassBorder,
    backgroundColor: Color = VoxBentoCardBg,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val clickableModifier = if (onClick != null) {
        modifier
            .clip(shape)
            .clickable { onClick() }
    } else {
        modifier.clip(shape)
    }

    Surface(
        modifier = clickableModifier
            .border(1.dp, borderColor, shape),
        shape = shape,
        color = backgroundColor,
        tonalElevation = 2.dp
    ) {
        content()
    }
}

/**
 * Bento Metric Tile for quick stat representation (e.g. 4 Online, 0.4ms)
 */
@Composable
fun BentoMetricTile(
    primaryText: String,
    secondaryText: String,
    modifier: Modifier = Modifier,
    accentColor: Color = VoxTextPrimary,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    onClick: (() -> Unit)? = null
) {
    VoxGlassCard(
        modifier = modifier,
        shape = shape,
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = primaryText,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = secondaryText.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
                color = VoxTextSecondary,
                maxLines = 1
            )
        }
    }
}

/**
 * Hero Active Speaker Bento Tile from Bento Grid specification
 */
@Composable
fun HeroActiveSpeakerBentoCard(
    speakerName: String,
    isLocalUser: Boolean,
    isSpeaking: Boolean,
    avatarColorHex: Long,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse_hero")
    val pulseBorderAlpha by infiniteTransition.animateFloat(
        initialValue = if (isSpeaking) 0.3f else 0.0f,
        targetValue = if (isSpeaking) 0.8f else 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "hero_pulse"
    )

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(VoxBentoCardBg)
            .border(
                1.dp,
                if (isSpeaking) VoxBlueCyan.copy(alpha = pulseBorderAlpha) else VoxGlassBorder,
                RoundedCornerShape(28.dp)
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(18.dp)
    ) {
        // Gradient atmospheric backdrop
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            if (isSpeaking) VoxPurplePrimary.copy(alpha = 0.2f) else Color(0x0A8B5CF6)
                        )
                    )
                )
        )

        // Soundwave / Equalizer bars in top-right corner
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSpeaking) {
                MiniSpeakingEqualizer(color = VoxBlueCyan)
            } else {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(VoxBlueLight.copy(alpha = 0.5f))
                )
            }
        }

        // Speaker Info in Bottom Area
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = 2.dp)
        ) {
            // Speaker Avatar
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(VoxPurplePrimary, VoxBlueCyan)
                        )
                    )
                    .border(2.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = speakerName.take(2).uppercase(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = VoxTextPrimary
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = speakerName + if (isLocalUser) " (You)" else "",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = VoxTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = if (isSpeaking) "Speaking Now..." else "Channel Ready",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = if (isSpeaking) VoxBlueLight else VoxTextMuted
            )
        }
    }
}

/**
 * Compact Participant Bento Tile for grid views
 */

/** Host admin action requested from a participant tile. */
enum class ActionKind { MUTE, KICK, BAN }

@Composable
fun ParticipantBentoTile(
    participant: Participant,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    adminActions: ((Participant, ActionKind) -> Unit)? = null,
    isLocalHost: Boolean = false
) {
    val isSpeaking = participant.isSpeaking
    val isMuted = participant.isMuted

    val borderColor by animateColorAsState(
        targetValue = if (isSpeaking) VoxBlueCyan else VoxGlassBorder,
        animationSpec = tween(200),
        label = "tile_border"
    )

    VoxGlassCard(
        modifier = modifier
            .testTag("participant_tile_${participant.id}"),
        shape = RoundedCornerShape(24.dp),
        borderColor = borderColor,
        backgroundColor = if (isSpeaking) VoxSurfaceElevated else VoxBentoCardBg,
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Participant Avatar
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSpeaking) {
                            Brush.linearGradient(listOf(VoxPurplePrimary, VoxBlueCyan))
                        } else {
                            Brush.linearGradient(listOf(Color(0xFF1E293B), Color(0xFF0F172A)))
                        }
                    )
                    .border(
                        1.5.dp,
                        if (isSpeaking) VoxBlueCyan else Color.White.copy(alpha = 0.1f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = participant.name.take(2).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isSpeaking) VoxTextPrimary else VoxTextSecondary
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = participant.name + if (participant.isLocalUser) " (You)" else "",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = VoxTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(3.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isSpeaking) {
                    MiniSpeakingEqualizer(color = VoxVoiceActiveGreen)
                } else {
                    Text(
                        text = when {
                            !participant.isOnline -> "Offline"
                            isMuted -> "Muted"
                            else -> "Silent"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isMuted) VoxTransmittingRed else VoxTextMuted
                    )
                }
                if (participant.isHost) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "HOST",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = VoxBlueLight
                    )
                }
            }

            // Host admin controls: tap tile (as host) to act on remote member
            if (adminActions != null && isLocalHost && !participant.isLocalUser) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (isMuted) "Unmute" else "Mute",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isMuted) VoxVoiceActiveGreen else VoxTransmittingRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                (if (isMuted) VoxVoiceActiveGreen else VoxTransmittingRed)
                                    .copy(alpha = 0.12f)
                            )
                            .clickable {
                                adminActions(participant, ActionKind.MUTE)
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                    Text(
                        text = "Kick",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = VoxTransmittingRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(VoxTransmittingRed.copy(alpha = 0.12f))
                            .clickable { adminActions(participant, ActionKind.KICK) }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                    Text(
                        text = "Ban",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = VoxTransmittingRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(VoxTransmittingRed.copy(alpha = 0.2f))
                            .clickable { adminActions(participant, ActionKind.BAN) }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun NetworkStatusBar(
    status: NetworkStatus,
    modifier: Modifier = Modifier
) {
    VoxGlassCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("network_status_bar"),
        shape = RoundedCornerShape(20.dp),
        backgroundColor = VoxBentoCardBg
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (status.isConnected) VoxVoiceActiveGreen.copy(alpha = 0.15f) else VoxTransmittingRed.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (status.isConnected) Icons.Default.Wifi else Icons.Default.WifiOff,
                        contentDescription = "Wi-Fi Status",
                        tint = if (status.isConnected) VoxVoiceActiveGreen else VoxTransmittingRed,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = if (status.isConnected) status.networkName else "LAN unavailable",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = VoxTextPrimary
                    )
                    if (status.isConnected) {
                        Text(
                            text = "IP: ${status.localIp}",
                            style = MaterialTheme.typography.labelSmall,
                            color = VoxTextSecondary
                        )
                    } else {
                        Text(
                            text = "Join the same Wi-Fi to find rooms",
                            style = MaterialTheme.typography.labelSmall,
                            color = VoxTextSecondary
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (status.isConnected) VoxPurplePrimary.copy(alpha = 0.15f) else VoxWarningAmber.copy(alpha = 0.15f))
                    .border(
                        1.dp,
                        if (status.isConnected) VoxPurplePrimary.copy(alpha = 0.35f) else VoxWarningAmber.copy(alpha = 0.35f),
                        RoundedCornerShape(20.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (status.isConnected) "LAN Ready" else "No LAN",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (status.isConnected) VoxPurpleLight else VoxWarningAmber
                )
            }
        }
    }
}

@Composable
fun LiveAudioWaveform(
    audioLevel: Float,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 24
) {
    val infiniteTransition = rememberInfiniteTransition(label = "wave_anim")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    Canvas(modifier = modifier.fillMaxWidth().height(48.dp)) {
        val width = size.width
        val height = size.height
        val barWidth = width / (barCount * 1.8f)
        val spacing = (width - (barCount * barWidth)) / (barCount - 1)

        val baseColor = if (isSpeaking) VoxVoiceActiveGreen else VoxPurplePrimary
        val glowColor = if (isSpeaking) VoxBlueCyan else VoxPurpleLight

        for (i in 0 until barCount) {
            val normIndex = i.toFloat() / barCount
            val wave = sin(phase + normIndex * 4f) * 0.5f + 0.5f
            val dynamicHeight = if (isSpeaking || audioLevel > 0.05f) {
                val factor = (audioLevel * 0.7f + wave * 0.3f).coerceIn(0.1f, 1f)
                height * factor
            } else {
                height * 0.1f + (sin(phase + normIndex * 3f) * 4f)
            }

            val x = i * (barWidth + spacing)
            val y = (height - dynamicHeight) / 2f

            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(glowColor, baseColor),
                    startY = y,
                    endY = y + dynamicHeight
                ),
                topLeft = Offset(x, y),
                size = Size(barWidth, dynamicHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
fun ParticipantCard(
    participant: Participant,
    modifier: Modifier = Modifier,
    onMuteToggle: (() -> Unit)? = null
) {
    val isSpeaking = participant.isSpeaking
    val borderColor by animateColorAsState(
        targetValue = if (isSpeaking) VoxVoiceActiveGreen else VoxGlassBorder,
        animationSpec = tween(200),
        label = "border_color"
    )

    VoxGlassCard(
        modifier = modifier
            .testTag("participant_card_${participant.id}"),
        shape = RoundedCornerShape(20.dp),
        borderColor = borderColor,
        backgroundColor = if (isSpeaking) VoxSurfaceElevated else VoxBentoCardBg
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                // Avatar with Speaking Indicator
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(46.dp)
                ) {
                    if (isSpeaking) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawCircle(
                                color = VoxVoiceActiveGreen.copy(alpha = 0.25f),
                                radius = size.minDimension / 2f,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        Color(participant.avatarColorHex),
                                        VoxPurpleDark
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = participant.name.take(2).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = VoxTextPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = participant.name + if (participant.isLocalUser) " (You)" else "",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = VoxTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (participant.isHost) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(VoxPurplePrimary.copy(alpha = 0.2f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "HOST",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = VoxPurpleLight
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        !participant.isOnline -> VoxTextMuted
                                        participant.isSpeaking -> VoxVoiceActiveGreen
                                        participant.isMuted -> VoxTransmittingRed
                                        else -> VoxBlueCyan
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                !participant.isOnline -> "Disconnected"
                                participant.isSpeaking -> "Speaking"
                                participant.isMuted -> "Muted"
                                else -> "Online"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (participant.isSpeaking) VoxVoiceActiveGreen else VoxTextSecondary
                        )

                        Text(
                            text = " • ${participant.latencyMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = VoxTextMuted
                        )
                    }
                }
            }

            // Audio Level Mini Bar / Status Icon
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (participant.isSpeaking) {
                    MiniSpeakingEqualizer()
                } else if (participant.isMuted) {
                    Icon(
                        imageVector = Icons.Default.MicOff,
                        contentDescription = "Muted",
                        tint = VoxTransmittingRed,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun MiniSpeakingEqualizer(
    color: Color = VoxVoiceActiveGreen
) {
    val infiniteTransition = rememberInfiniteTransition(label = "eq_anim")
    val h1 by infiniteTransition.animateFloat(
        initialValue = 4f,
        targetValue = 18f,
        animationSpec = infiniteRepeatable(tween(300, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "h1"
    )
    val h2 by infiniteTransition.animateFloat(
        initialValue = 16f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(250, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "h2"
    )
    val h3 by infiniteTransition.animateFloat(
        initialValue = 8f,
        targetValue = 20f,
        animationSpec = infiniteRepeatable(tween(350, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "h3"
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(24.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .height(h1.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .height(h2.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .height(h3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
    }
}

@Composable
fun StatusBadge(
    text: String,
    color: Color = VoxPurpleLight,
    bgColor: Color = VoxPurplePrimary.copy(alpha = 0.15f),
    borderColor: Color = VoxPurplePrimary.copy(alpha = 0.3f),
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(20.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = color
        )
    }
}
