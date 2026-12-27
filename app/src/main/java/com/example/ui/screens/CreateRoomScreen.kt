package com.example.ui.screens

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
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.MicPermissionDialog
import com.example.core.rememberMicPermission
import com.example.model.AudioQuality
import com.example.model.VoiceMode
import com.example.ui.components.NetworkStatusBar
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
import com.example.viewmodel.AppScreen
import com.example.viewmodel.VoxViewModel

@Composable
fun CreateRoomScreen(
    viewModel: VoxViewModel,
    modifier: Modifier = Modifier
) {
    val networkStatus by viewModel.networkStatus.collectAsState()
    val settings by viewModel.settings.collectAsState()

    var roomName by remember { mutableStateOf("Squad Alpha") }
    var selectedQuality by remember { mutableStateOf(settings.audioQuality) }
    var selectedVoiceMode by remember { mutableStateOf(settings.voiceMode) }

    val micPermission = rememberMicPermission {
        viewModel.updateSettings(settings.copy(voiceMode = selectedVoiceMode, audioQuality = selectedQuality))
        viewModel.createRoom(roomName, selectedQuality)
    }
    val canHostOnNetwork = networkStatus.isConnected
    val canLaunch = roomName.trim().isNotEmpty() && canHostOnNetwork

    val launchRoom: () -> Unit = { if (canLaunch) micPermission.request() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VoxBackground)
            .padding(horizontal = 18.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // Top Navigation Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { viewModel.navigateTo(AppScreen.MAIN) },
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.06f))
                    .testTag("back_button")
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
                    text = "Create Voice Room",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = VoxTextPrimary
                )
                Text(
                    text = "Host local mesh channel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VoxTextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Network Status Bento Bar
        NetworkStatusBar(status = networkStatus)

        Spacer(modifier = Modifier.height(16.dp))

        if (!canHostOnNetwork) {
            VoxGlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                backgroundColor = VoxTransmittingRed.copy(alpha = 0.10f)
            ) {
                Text(
                    text = "Connect to Wi-Fi or Ethernet to create a room. Others on the same network can then find it automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = VoxTextSecondary,
                    modifier = Modifier.padding(16.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Room Name Input Bento Box
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "ROOM NAME / CHANNEL TAG",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = VoxTextMuted
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = roomName,
                    onValueChange = { roomName = it.take(32) },
                    placeholder = { Text("e.g. Flight Deck, Alpha Comms", color = VoxTextMuted) },
                    supportingText = { Text("${roomName.length}/32") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = VoxPurplePrimary,
                        unfocusedBorderColor = VoxGlassBorder,
                        focusedTextColor = VoxTextPrimary,
                        unfocusedTextColor = VoxTextPrimary,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("room_name_input")
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Transmission Mode Choice
        Text(
            text = "TRANSMISSION MODE",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = VoxTextMuted,
            modifier = Modifier
                .align(Alignment.Start)
                .padding(start = 4.dp, bottom = 8.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ModeSelectCard(
                title = "Push-to-Talk",
                description = "Hold button to broadcast",
                isSelected = selectedVoiceMode == VoiceMode.PUSH_TO_TALK,
                onClick = { selectedVoiceMode = VoiceMode.PUSH_TO_TALK },
                modifier = Modifier.weight(1f)
            )
            ModeSelectCard(
                title = "Continuous",
                description = "Hands-free active mic",
                isSelected = selectedVoiceMode == VoiceMode.CONTINUOUS,
                onClick = { selectedVoiceMode = VoiceMode.CONTINUOUS },
                modifier = Modifier.weight(1f)
            )
        }

        ModeSelectCard(
            title = "Voice Activated",
            description = "Broadcast when you speak",
            isSelected = selectedVoiceMode == VoiceMode.VOICE_ACTIVATED,
            onClick = { selectedVoiceMode = VoiceMode.VOICE_ACTIVATED },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Audio Quality Choice
        Text(
            text = "AUDIO PIPELINE QUALITY",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = VoxTextMuted,
            modifier = Modifier
                .align(Alignment.Start)
                .padding(start = 4.dp, bottom = 8.dp)
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            QualitySelectRow(
                title = "Low network use (16 kbps)",
                subtitle = "Better on congested Wi-Fi. Audio stays 48 kHz.",
                isSelected = selectedQuality == AudioQuality.LOW_LATENCY_16K,
                onClick = { selectedQuality = AudioQuality.LOW_LATENCY_16K }
            )
            QualitySelectRow(
                title = "Clearer voice (32 kbps)",
                subtitle = "Higher bitrate for a clearer voice signal.",
                isSelected = selectedQuality == AudioQuality.HIGH_QUALITY_48K,
                onClick = { selectedQuality = AudioQuality.HIGH_QUALITY_48K }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Wi-Fi Broadcast Info Callout
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            backgroundColor = Color.White.copy(alpha = 0.04f)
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
                        imageVector = Icons.Default.Radio,
                        contentDescription = null,
                        tint = VoxPurpleLight,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column {
                    Text(
                        text = "Instant LAN Discovery",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = VoxTextPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Peers on this Wi-Fi can find and join. Voice traffic uses UDP port ${settings.port}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VoxTextMuted
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(22.dp))

        // Launch Room Button
        Button(
            onClick = launchRoom,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(20.dp))
                .testTag("launch_room_button"),
            enabled = canLaunch,
            colors = ButtonDefaults.buttonColors(
                containerColor = VoxPurplePrimary
            )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Radio,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Launch Voice Room",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        Spacer(modifier = Modifier.height(32.dp))
    }

    if (micPermission.denied || micPermission.blocked) {
        MicPermissionDialog(
            blocked = micPermission.blocked,
            onDismiss = micPermission::acknowledge,
            onTryAgain = micPermission::request,
            onOpenSettings = micPermission::openSettings
        )
    }
}

@Composable
private fun ModeSelectCard(
    title: String,
    description: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    VoxGlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        borderColor = if (isSelected) VoxPurplePrimary else VoxGlassBorder,
        backgroundColor = if (isSelected) VoxPurplePrimary.copy(alpha = 0.15f) else VoxBentoCardBg,
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) VoxPurpleLight else VoxTextPrimary
                )
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = VoxPurpleLight,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = VoxTextSecondary
            )
        }
    }
}

@Composable
private fun QualitySelectRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    VoxGlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        borderColor = if (isSelected) VoxPurplePrimary else VoxGlassBorder,
        backgroundColor = if (isSelected) VoxPurplePrimary.copy(alpha = 0.15f) else VoxBentoCardBg,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) VoxPurpleLight else VoxTextPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = VoxTextSecondary
                )
            }

            if (isSelected) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(VoxPurplePrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
