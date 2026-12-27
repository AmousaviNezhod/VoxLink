package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.MicPermissionDialog
import com.example.core.rememberMicPermission
import com.example.model.AudioQuality
import com.example.model.VoiceRoom
import com.example.ui.components.NetworkStatusBar
import com.example.ui.components.StatusBadge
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
import com.example.ui.theme.VoxVoiceActiveGreen
import com.example.ui.theme.VoxWarningAmber
import com.example.viewmodel.AppScreen
import com.example.viewmodel.VoxViewModel

@Composable
fun JoinRoomScreen(
    viewModel: VoxViewModel,
    modifier: Modifier = Modifier
) {
    val networkStatus by viewModel.networkStatus.collectAsState()
    val discoveredRooms by viewModel.discoveredRooms.collectAsState()
    val isScanning by viewModel.isScanning.collectAsState()
    val discoveryError by viewModel.discoveryError.collectAsState()
    var showDirectIpDialog by remember { mutableStateOf(false) }
    var selectedRoomToJoin by remember { mutableStateOf<VoiceRoom?>(null) }
    val pendingJoin by viewModel.connectionState.collectAsState()
    val isJoining = pendingJoin == com.example.model.RoomConnectionState.CONNECTING

    val micPermission = rememberMicPermission {
        selectedRoomToJoin?.let { viewModel.joinRoom(it) }
    }

    val onJoinClicked: (VoiceRoom) -> Unit = { room ->
        selectedRoomToJoin = room
        micPermission.request()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VoxBackground)
            .padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // Start/restart scan automatically on entry and when returning to this screen.
        androidx.compose.runtime.LaunchedEffect(Unit) {
            viewModel.startRoomDiscovery()
        }
        DisposableEffect(Unit) {
            onDispose { viewModel.stopRoomDiscovery() }
        }

        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        viewModel.stopRoomDiscovery()
                        viewModel.navigateTo(AppScreen.MAIN)
                    },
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
                        text = "Join Voice Room",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = VoxTextPrimary,
                        maxLines = 1
                    )
                    Text(
                        text = "Rooms on the same Wi-Fi appear here automatically",
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoxTextSecondary,
                        maxLines = 2
                    )
                }
            }

            // Direct IP Connect Button
            IconButton(
                onClick = { showDirectIpDialog = true },
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.06f))
                    .testTag("direct_ip_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = "Advanced connection options",
                    tint = VoxPurpleLight
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Network Status
        NetworkStatusBar(status = networkStatus)

        Spacer(modifier = Modifier.height(16.dp))

        // Discovery Radar Bento Banner
        VoxGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            backgroundColor = VoxBentoCardBg
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadarPulseAnimation()
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isJoining -> "Connecting to room..."
                                isScanning -> "Finding nearby rooms..."
                                discoveryError != null -> "Room search needs attention"
                                else -> "Search paused"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = VoxTextPrimary
                        )
                        Text(
                            text = when {
                                isJoining -> "Please wait while we connect"
                                discoveredRooms.isNotEmpty() -> "${discoveredRooms.size} room${if (discoveredRooms.size == 1) "" else "s"} available — tap one to join"
                                discoveryError != null -> discoveryError.orEmpty()
                                isScanning -> "Searching automatically — no IP address needed"
                                else -> "Tap retry to search again"
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                            color = VoxTextSecondary
                        )
                    }
                }

                IconButton(
                    onClick = { viewModel.startRoomDiscovery() },
                    enabled = !isScanning,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh",
                        tint = VoxPurpleLight
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // List of Discovered Rooms or Empty State
        if (discoveredRooms.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .background(VoxPurplePrimary.copy(alpha = 0.15f))
                            .border(1.dp, VoxPurplePrimary.copy(alpha = 0.3f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (networkStatus.isConnected) Icons.Default.Radar else Icons.Default.WifiOff,
                            contentDescription = if (networkStatus.isConnected) "Searching for rooms" else "Wi-Fi unavailable",
                            tint = VoxPurpleLight,
                            modifier = Modifier.size(38.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = when {
                            !networkStatus.isConnected -> "Connect to Wi-Fi first"
                            discoveryError != null -> "Automatic search unavailable"
                            isScanning -> "Looking for nearby rooms"
                            else -> "No rooms found yet"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = VoxTextPrimary
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = when {
                            !networkStatus.isConnected -> "Join the same Wi-Fi network as the host. You do not need to enter an IP address."
                            discoveryError != null -> discoveryError.orEmpty()
                            else -> "Rooms hosted by VoxLink devices on this Wi-Fi appear automatically. Make sure the host has created a room."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoxTextSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        lineHeight = 20.sp
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    if (!isScanning || discoveryError != null || !networkStatus.isConnected) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { viewModel.startRoomDiscovery() },
                                colors = ButtonDefaults.buttonColors(containerColor = VoxPurplePrimary),
                                shape = RoundedCornerShape(14.dp),
                                enabled = !isScanning
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Retry search")
                            }
                            TextButton(onClick = { showDirectIpDialog = true }) {
                                Text("Advanced", color = VoxPurpleLight)
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(discoveredRooms, key = { it.roomId }) { room ->
                    DiscoveredRoomCard(
                        room = room,
                        onClick = { if (!room.roomFull && !isJoining) onJoinClicked(room) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    // Direct IP Connect Dialog
    if (showDirectIpDialog) {
        var hostIpInput by remember { mutableStateOf("") }
        var portInput by remember { mutableStateOf("42889") }
        var directRoomName by remember { mutableStateOf("Direct Channel") }
        val parsedPort = portInput.toIntOrNull()
        val validIpv4 = hostIpInput.trim().split('.').let { octets ->
            octets.size == 4 && octets.all { part ->
                val value = part.toIntOrNull()
                part.isNotEmpty() && part.all(Char::isDigit) && value != null && value in 0..255
            }
        }

        AlertDialog(
            onDismissRequest = { showDirectIpDialog = false },
            containerColor = VoxSurfaceElevated,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Direct IP Connection",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = VoxTextPrimary
                )
            },
            text = {
                Column {
                    Text(
                        text = "Enter the host device's local IP address and port if multicast is restricted.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoxTextSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedTextField(
                        value = hostIpInput,
                        onValueChange = { hostIpInput = it.filter { ch -> ch.isDigit() || ch == '.' }.take(15) },
                        label = { Text("Host IPv4 address") },
                        placeholder = { Text("e.g. 192.168.1.25") },
                        isError = hostIpInput.isNotBlank() && !validIpv4,
                        supportingText = { if (hostIpInput.isNotBlank() && !validIpv4) Text("Enter four numbers from 0 to 255") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = VoxPurplePrimary,
                            unfocusedBorderColor = VoxGlassBorder,
                            focusedTextColor = VoxTextPrimary,
                            unfocusedTextColor = VoxTextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = directRoomName,
                        onValueChange = { directRoomName = it.take(32) },
                        label = { Text("Room name (optional)") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = VoxPurplePrimary,
                            unfocusedBorderColor = VoxGlassBorder,
                            focusedTextColor = VoxTextPrimary,
                            unfocusedTextColor = VoxTextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                        label = { Text("UDP port") },
                        placeholder = { Text("42889") },
                        isError = portInput.isNotBlank() && (parsedPort == null || parsedPort !in 1024..65535),
                        supportingText = { if (portInput.isNotBlank() && (parsedPort == null || parsedPort !in 1024..65535)) Text("Use a port from 1024 to 65535") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = VoxPurplePrimary,
                            unfocusedBorderColor = VoxGlassBorder,
                            focusedTextColor = VoxTextPrimary,
                            unfocusedTextColor = VoxTextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {                    Button(
                    onClick = {
                        val port = parsedPort ?: return@Button
                        val ip = hostIpInput.trim()
                        if (!validIpv4 || port !in 1024..65535) return@Button
                        showDirectIpDialog = false
                        onJoinClicked(
                            VoiceRoom(
                                roomId = "VL-DIRECT",
                                roomName = directRoomName.trim().ifBlank { "Direct Room" }.take(32),
                                hostName = "Remote Host",
                                hostIp = ip,
                                port = port
                            )
                        )
                    },
                    enabled = validIpv4 && parsedPort in 1024..65535 && !isJoining,
                    colors = ButtonDefaults.buttonColors(containerColor = VoxPurplePrimary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDirectIpDialog = false }) {
                    Text("Cancel", color = VoxTextSecondary)
                }
            }
        )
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
private fun DiscoveredRoomCard(
    room: VoiceRoom,
    onClick: () -> Unit
) {
    VoxGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("room_card_${room.roomId}"),
        shape = RoundedCornerShape(22.dp),
        borderColor = if (room.roomFull) VoxGlassBorder else VoxGlassBorderActive,
        backgroundColor = if (room.roomFull) VoxBentoCardBg.copy(alpha = 0.55f) else VoxBentoCardBg,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(VoxPurplePrimary, VoxIndigo)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = room.roomName.take(2).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = room.roomName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = VoxTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "#${room.roomId}",
                            style = MaterialTheme.typography.labelSmall,
                            color = VoxPurpleLight
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = "Host: ${room.hostName} (${room.hostIp})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoxTextSecondary
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusBadge(
                            text = "${room.participantCount}/${room.maxParticipants} users",
                            color = VoxBlueLight,
                            bgColor = VoxBlueCyan.copy(alpha = 0.15f),
                            borderColor = VoxBlueCyan.copy(alpha = 0.3f)
                        )
                        StatusBadge(
                            text = if (room.roomFull) "Full" else "Available",
                            color = if (room.roomFull) VoxWarningAmber else VoxVoiceActiveGreen,
                            bgColor = if (room.roomFull) VoxWarningAmber.copy(alpha = 0.15f) else VoxVoiceActiveGreen.copy(alpha = 0.15f),
                            borderColor = if (room.roomFull) VoxWarningAmber.copy(alpha = 0.3f) else VoxVoiceActiveGreen.copy(alpha = 0.3f)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(VoxPurplePrimary.copy(alpha = 0.2f))
                    .padding(8.dp)
            ) {
                Icon(
                    imageVector = if (room.roomFull) Icons.Default.Group else Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = if (room.roomFull) "Room full" else "Join",
                    tint = if (room.roomFull) VoxTextMuted else VoxPurpleLight,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun RadarPulseAnimation() {
    val infiniteTransition = rememberInfiniteTransition(label = "radar_anim")
    val radius by infiniteTransition.animateFloat(
        initialValue = 4f,
        targetValue = 18f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radius"
    )
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.9f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "alpha"
    )

    Box(
        modifier = Modifier.size(36.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = VoxBlueCyan.copy(alpha = alpha),
                radius = radius.dp.toPx(),
                style = Stroke(width = 2.dp.toPx())
            )
        }
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(VoxBlueCyan)
        )
    }
}
