package com.example

import android.Manifest.permission.*
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.example.viewmodel.*
import com.example.model.*
import com.example.core.VoxlinkNative
import com.example.core.Port
import kotlin.math.*

val Ink = Color(0xff131411)
private val Ember = Color(0xffff743e)
private val Dim = Color(0xffbcbcb0)
private val Panel = Color(0xff242520)
private val Soft = RoundedCornerShape(16.dp)
private val Paper = Color(0xfff5f0dc)

@Composable private fun Title(s:String) = Text(s,fontSize=32.sp,lineHeight=38.sp,fontWeight=FontWeight.Bold,letterSpacing=(-1).sp)
@Composable private fun Hint(s:String) = Text(s,color=Dim,fontSize=14.sp)
@Composable private fun Mark(n:Int) = Image(painterResource(R.drawable.field_mark),"VoxLink",Modifier.size(n.dp).clip(RoundedCornerShape((n*.24f).dp)))
@Composable private fun Action(icon:ImageVector,title:String,sub:String="",bright:Boolean=false,enabled:Boolean=true,click:()->Unit) {
    Row(Modifier.fillMaxWidth().alpha(if(enabled || sub=="Allowed") 1f else .76f).clip(Soft)
        .background(if(bright) Ember else Panel)
        .clickable(enabled=enabled,onClick=click).padding(18.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
        Icon(icon,null,tint=if(bright) Ink else Ember)
        Column(Modifier.weight(1f)){
            Text(title,color=if(bright) Ink else Color.White,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
            if(sub.isNotEmpty()) Text(sub,color=if(bright) Ink else Dim,fontSize=13.sp)
        }
        Icon(Icons.Rounded.ChevronRight,null,tint=if(bright) Ink else Dim)
    }
}

@Composable fun AccessGate(v:VoxViewModel):Boolean {
    val c=LocalContext.current
    val prefs=c.getSharedPreferences("welcome",0)
    var ready by remember { mutableStateOf(prefs.getBoolean("ready",false)) }
    var revision by remember { mutableIntStateOf(0) }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ revision++ }
    val settings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){ revision++ }
    fun granted(p:String)=revision>=0 && c.checkSelfPermission(p)==0
    if(ready && granted(RECORD_AUDIO)) return true
    var id by rememberSaveable { mutableStateOf(v.userName.value.takeUnless{it.startsWith("Operator ")} ?: "") }
    Column(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(22.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        Mark(72)
        Title("Set up VoxLink")
        Hint("Choose the ID your group will see.")
        OutlinedTextField(id,{if(it.length<=24 && it.none { ch -> ch.isISOControl() }) id=it},Modifier.fillMaxWidth(),label={Text("Your ID")},singleLine=true,shape=Soft)
        val permissions=buildList {
            add(RECORD_AUDIO to "Microphone")
            if(Build.VERSION.SDK_INT>=31) add(BLUETOOTH_CONNECT to "Bluetooth headset")
            if(Build.VERSION.SDK_INT>=33) add(POST_NOTIFICATIONS to "Call notifications")
        }
        permissions.forEach { (p,label) ->
            val ok=granted(p)
            Action(if(ok) Icons.Rounded.CheckCircle else Icons.Rounded.Add,label,if(ok) "Allowed" else if(p==RECORD_AUDIO) "Required to talk" else "Optional",enabled=!ok){ request.launch(p) }
        }
        TextButton(onClick={settings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+c.packageName)))}){ Text("Open app permissions",color=Ember) }
        Action(Icons.Rounded.ArrowForward,"Continue",bright=true,enabled=id.isNotBlank() && granted(RECORD_AUDIO)){
            v.setUserName(id)
            prefs.edit().putBoolean("ready",true).apply()
            ready=true
        }
    }
    return false
}

@Composable private fun Tuner(online:Boolean){
    val transition=rememberInfiniteTransition(label="dial")
    val cursor by transition.animateFloat(.28f,.72f,infiniteRepeatable(tween(4200,easing=FastOutSlowInEasing),RepeatMode.Reverse),label="needle")
    Canvas(Modifier.fillMaxWidth().height(118.dp)){
        val y=size.height*.55f
        for(i in 0..60){
            val x=i*size.width/60
            val h=when {i%10==0->33.dp;i%5==0->22.dp;else->10.dp}.toPx()
            drawLine(if(i%5==0) Paper else Dim.copy(alpha=.48f),center.copy(x=x,y=y-h),center.copy(x=x,y=y+6.dp.toPx()),1.dp.toPx())
        }
        val x=size.width*(if(online) cursor else .1f)
        drawLine(Ember,center.copy(x=x,y=4.dp.toPx()),center.copy(x=x,y=y+22.dp.toPx()),3.dp.toPx())
        drawCircle(Ember,5.dp.toPx(),center.copy(x=x,y=y+22.dp.toPx()))
    }
}

@Composable private fun Menu(v:VoxViewModel){
    var open by remember { mutableStateOf(false) }
    BackHandler(open){open=false}
    val f by animateFloatAsState(if(open) 1f else 0f,spring(.84f,420f),label="expand")
    Box(Modifier.fillMaxSize()){
        if(open) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha=.35f*f)).clickable{open=false})
        Box(Modifier.align(Alignment.TopEnd).padding(20.dp).size((48+200*f).dp,(48+158*f).dp).clip(RoundedCornerShape(16.dp)).background(Panel)){
            if(f>.8f) Column(Modifier.padding(top=48.dp,start=16.dp).alpha(((f-.8f)*5).coerceIn(0f,1f))){
                listOf("Create room" to AppScreen.CREATE_ROOM,"Find rooms" to AppScreen.JOIN_ROOM,"Audio & profile" to AppScreen.SETTINGS).forEach{ (s,d) ->
                    Text(s,Modifier.fillMaxWidth().clickable {open=false;v.navigateTo(d)}.padding(12.dp))
                }
            }
            IconButton({open=!open},Modifier.align(Alignment.TopEnd).rotate(90*f)){
                Icon(if(f>.5f) Icons.Rounded.Close else Icons.Rounded.Menu,"Menu")
            }
        }
    }
}


@Composable fun RadioScreen(v:VoxViewModel,page:AppScreen){
    val room by v.currentRoom.collectAsState()
    val name by v.userName.collectAsState()
    val net by v.networkStatus.collectAsState()
    val config by v.settings.collectAsState()
    val rooms by v.discoveredRooms.collectAsState()
    val state by v.connectionState.collectAsState()
    val home=page==AppScreen.MAIN
    val live=page==AppScreen.VOICE_ROOM
    Box(Modifier.fillMaxSize().background(Ink)){
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                if(home) Mark(48) else IconButton({
                    if(live) v.requestExitRoomConfirmation() else v.navigateTo(if(room!=null) AppScreen.VOICE_ROOM else AppScreen.MAIN)
                },Modifier.background(Panel,CircleShape)){ Icon(Icons.Rounded.ArrowBack,"Back") }
                Text("VoxLink",fontWeight=FontWeight.Bold,fontSize=22.sp,modifier=Modifier.weight(1f))
                if(live) IconButton({v.navigateTo(AppScreen.SETTINGS)}){ Icon(Icons.Rounded.Tune,"Audio settings") }
            }
            when(page){
                AppScreen.MAIN -> {
                    Spacer(Modifier.height(22.dp))
                    Text("LOCAL RADIO",color=Dim,fontSize=12.sp,letterSpacing=2.sp,fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace)
                    Text(name,color=Paper,fontSize=46.sp,lineHeight=48.sp,letterSpacing=(-2).sp,fontWeight=FontWeight.Black)
                    Tuner(net.isConnected)
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        Icon(Icons.Rounded.Wifi,null,tint=if(net.isConnected) Ember else Dim)
                        Text(if(net.isConnected) net.localIp else "Connect to Wi-Fi or a hotspot",color=Paper,fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace)
                    }
                    Spacer(Modifier.height(12.dp))
                    Action(Icons.Rounded.Add,"Create room","Host on this network",true){v.navigateTo(AppScreen.CREATE_ROOM)}
                    Action(Icons.Rounded.Radar,"Find a room","Scan nearby or enter an IP"){v.navigateTo(AppScreen.JOIN_ROOM)}
                    HorizontalDivider(color=Dim.copy(alpha=.18f))
                    Row(Modifier.fillMaxWidth().clickable {v.navigateTo(AppScreen.SETTINGS)}.padding(vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        Icon(Icons.Rounded.Tune,null,tint=Paper)
                        Text("Audio & profile",Modifier.weight(1f),color=Paper)
                        Hint(config.voiceMode.label)
                    }
                }
                AppScreen.CREATE_ROOM -> {
                    var title by rememberSaveable { mutableStateOf("") }
                    var q by remember {mutableStateOf(config.audioQuality)}
                    Title("Create room")
                    Hint("Anyone on your local network can join.")
                    OutlinedTextField(title,{if(it.length<=32) title=it},Modifier.fillMaxWidth(),label={Text("Room name")},singleLine=true,shape=Soft)
                    Hint("Voice quality")
                    AudioQuality.values().forEach { quality ->
                        Action(if(q==quality) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,quality.label,quality.description){q=quality}
                    }
                    Action(Icons.Rounded.Add,"Start room",bright=true,enabled=title.isNotBlank()){v.createRoom(title.trim(),q)}
                }
                AppScreen.JOIN_ROOM -> {
                    val busy=state==RoomConnectionState.CONNECTING
                    val error by v.discoveryError.collectAsState()
                    Title(if(busy) "Connecting…" else "Nearby rooms")
                    LinearProgressIndicator(Modifier.fillMaxWidth(),color=Ember)
                    Hint(error ?: if(rooms.isEmpty()) "Searching… Connect to the same Wi-Fi or hotspot as the host." else "Tap a room to join.")
                    rooms.forEach{r ->
                        Action(Icons.Rounded.Groups,r.roomName,r.hostName+"   ·   "+r.participantCount+"/"+r.maxParticipants,enabled=!busy && !r.roomFull){v.joinRoom(r)}
                    }
                    TextButton({v.startRoomDiscovery()},enabled=!busy){Text("Scan again",color=Ember)}
                    var ip by rememberSaveable { mutableStateOf("") }
                    OutlinedTextField(ip,{ip=it},Modifier.fillMaxWidth(),label={Text("Host IP address")},singleLine=true,shape=Soft)
                    Action(Icons.Rounded.Link,"Join by IP",bright=true,enabled=!busy && ip.isNotBlank()){v.joinDirectIp(ip,42889,"Direct room")}
                }
                AppScreen.SETTINGS -> {
                    Title("Audio & profile")
                    if(room==null){
                        var id by rememberSaveable {mutableStateOf(name)}
                        OutlinedTextField(id,{if(it.length<=24 && it.none { ch -> ch.isISOControl() }) id=it},Modifier.fillMaxWidth(),label={Text("Your ID")},singleLine=true,trailingIcon={IconButton({v.setUserName(id)},enabled=id.isNotBlank()){Icon(Icons.Rounded.Check,"Save ID")}})
                    }
                    Modes(v,config)
                    Action(Icons.Rounded.GraphicEq,"Noise & echo control",if(config.voiceProcessingEnabled) "On · device processing" else "Off"){
                        v.updateSettings(config.copy(voiceProcessingEnabled=!config.voiceProcessingEnabled))
                    }
                    Hint("Microphone gain   "+(config.inputGain*100).roundToInt()+"%")
                    Slider(config.inputGain,{v.updateSettings(config.copy(inputGain=it))},valueRange=.5f..2f)
                    if(config.voiceMode==VoiceMode.VOICE_ACTIVATED){
                        Hint("Voice threshold   "+(config.noiseGateThreshold*100).roundToInt()+"%")
                        Slider(config.noiseGateThreshold,{v.updateSettings(config.copy(noiseGateThreshold=it))},valueRange=.05f.. .6f)
                    }
                    Ports(v)
                    Action(Icons.Rounded.HighQuality,"Audio quality",config.audioQuality.label){
                        v.updateSettings(config.copy(audioQuality=AudioQuality.values().first{it!=config.audioQuality}))
                    }
                }
                AppScreen.VOICE_ROOM -> if(room!=null) Live(v,room!!,config)
            }
        }
        if(home) Menu(v)
    }
}

@Composable private fun Modes(v:VoxViewModel,s:AudioSettings){
    Row(Modifier.fillMaxWidth().background(Panel,CircleShape).padding(5.dp)){
        VoiceMode.values().forEachIndexed { i,m ->
            val selected=s.voiceMode==m
            val bg by animateColorAsState(if(selected) Ember else Color.Transparent,label="mode")
            Box(Modifier.weight(1f).clip(CircleShape).background(bg).clickable {
                if(!selected){
                    if(v.isContinuousMicActive.value) v.toggleContinuousMic()
                    v.updateSettings(s.copy(voiceMode=m))
                }
            }.height(46.dp),contentAlignment=Alignment.Center){
                Text(listOf("Hold","Open mic","Voice")[i],color=if(selected) Ink else Dim,fontWeight=FontWeight.Bold,fontSize=13.sp)
            }
        }
    }
}

@Composable private fun Ports(v:VoxViewModel){
    val routes=v.routes
    val input by routes.input.collectAsState()
    val output by routes.output.collectAsState()
    val status by routes.status.collectAsState()
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
        listOf(true,false).forEach { mic ->
            val choice=if(mic) input else output
            var expanded by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)){
                Row(Modifier.fillMaxWidth().clip(Soft).background(Panel).clickable {expanded=true}.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Hint(if(mic) "Input" else "Output")
                        Text(choice.label(mic),color=Paper,fontWeight=FontWeight.Bold)
                    }
                    Icon(Icons.Rounded.ExpandMore,null,tint=Ember)
                }
                DropdownMenu(expanded,{expanded=false}){
                    Port.values().filter{!mic || it!=Port.EAR}.forEach { port ->
                        DropdownMenuItem(text={Text(port.label(mic),color=if(port==choice) Ember else Paper)},onClick={
                            expanded=false
                            routes.select(mic,port)
                        })
                    }
                }
            }
        }
    }
    if(status.isNotBlank()) Hint(status)
}

@Composable private fun Live(v:VoxViewModel,r:VoiceRoom,s:AudioSettings){
    val people by v.participants.collectAsState()
    val ping by v.currentPingMs.collectAsState()
    val loss by v.loss.collectAsState()
    var transfer by remember { mutableStateOf<Participant?>(null) }
    val owner=people.any{it.isLocalUser && it.isHost}
    val muted by v.isMuted.collectAsState()
    val locked by VoxlinkNative.hostMuted.collectAsState()
    val deaf by v.isDeafened.collectAsState()
    val pressed by v.isPttPressed.collectAsState()
    val open by v.isContinuousMicActive.collectAsState()
    val level by v.localAudioLevel.collectAsState()
    val leave by v.showExitRoomConfirmation.collectAsState()
    val voice=s.voiceMode==VoiceMode.VOICE_ACTIVATED
    val active=!muted && !locked && (pressed || open || (voice && level>=s.noiseGateThreshold))
    Title(r.roomName)
    Hint(r.hostIp+"   /   "+people.size+" connected")
    Text((if(owner) "HOST" else if(ping>0) "$ping ms" else "LINK") + "   /   $loss packet gaps   /   Opus",fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,color=Dim,fontSize=12.sp)
    Ports(v)
    Modes(v,s)
    val scale by animateFloatAsState(if(active) 1.08f+level*.14f else 1f,label="pulse")
    Box(Modifier.fillMaxWidth().height(186.dp),contentAlignment=Alignment.Center){
        Box(Modifier.size(146.dp).scale(scale).background(Ember.copy(alpha=if(active) .21f else .06f),CircleShape).border(1.dp,Ember.copy(alpha=.36f),CircleShape))
        val touch=when {
            locked -> Modifier
            muted || voice -> Modifier.clickable {v.toggleMute()}
            s.voiceMode==VoiceMode.CONTINUOUS -> Modifier.clickable {v.toggleContinuousMic()}
            else -> Modifier.pointerInput(v){
                detectTapGestures(onPress={
                    v.onPttPressed()
                    try {tryAwaitRelease()} finally {v.onPttReleased()}
                })
            }
        }
        Box(Modifier.size(122.dp).clip(CircleShape).background(if(active) Ember else Panel).then(touch),contentAlignment=Alignment.Center){
            Icon(if(muted || locked) Icons.Rounded.MicOff else Icons.Rounded.Mic,"Microphone",Modifier.size(48.dp),tint=if(active) Ink else Ember)
        }
    }
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        Text(when{locked->"Muted by host"; muted->"Tap to unmute"; active->"On air"; voice->"Listening for speech"; s.voiceMode==VoiceMode.CONTINUOUS->"Tap to open mic";else->"Hold to talk"},color=Ember)
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
        IconButton({v.toggleMute()},Modifier.background(Panel,CircleShape)){Icon(if(muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,"Mute")}
        IconButton({v.toggleDeafen()},Modifier.background(Panel,CircleShape)){Icon(if(deaf) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,"Deafen")}
        IconButton({v.requestExitRoomConfirmation()},Modifier.background(Color(0xffba384d),CircleShape)){Icon(Icons.Rounded.CallEnd,"Leave")}
    }
    var selected by remember { mutableStateOf("") }
    var bans by remember {mutableStateOf(v.currentBanList())}
    people.forEach{p ->
        val manage=!p.isHost && !p.isLocalUser && (owner || (!p.admin && people.any{it.isLocalUser && it.admin}))
        Row(Modifier.fillMaxWidth().clip(Soft).background(Panel).padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Icon(if(p.isMuted) Icons.Rounded.MicOff else if(p.isSpeaking) Icons.Rounded.GraphicEq else Icons.Rounded.Person,null,tint=if(p.isSpeaking) Ember else Dim)
            Column(Modifier.weight(1f)){
                Text(p.name+if(p.isLocalUser) " (you)" else "",fontWeight=FontWeight.Bold)
                Hint(if(p.isHost) "Host" else if(p.admin) "Admin" else if(p.isMuted) "Muted" else "Member")
            }
            if(manage) IconButton({selected=p.id}){Icon(Icons.Rounded.MoreVert,"Manage "+p.name)}
        }
        if(manage && selected==p.id) AlertDialog(
            onDismissRequest={selected=""},title={Text(p.name)},
            text={Column(Modifier.verticalScroll(rememberScrollState())){
                TextButton({selected="";v.hostMuteUser(p.id,!p.isMuted)}){Text(if(p.isMuted) "Unmute" else "Mute")}
                if(owner) TextButton({selected="";VoxlinkNative.grant(p.id,!p.admin)}){ Text(if(p.admin) "Revoke admin" else "Make admin") }
                if(owner) TextButton({selected="";transfer=p}){Text("Transfer ownership")}
                HorizontalDivider()
                TextButton({selected="";v.hostKickUser(p.id)}){Text("Kick")}
                if(owner) TextButton({selected="";v.hostBanUser(p.id);bans=v.currentBanList()}){Text("Ban",color=Color(0xffff756d))}
            }},
            confirmButton={TextButton({selected=""}){Text("Close")}}
        )
    }
    val stats by v.routes.frames.collectAsState()
    Hint(stats)
    transfer?.let { target ->
        AlertDialog(onDismissRequest={transfer=null},title={Text("Make "+target.name+" the owner?")},
            text={Text("Everyone will reconnect to their phone. You will rejoin as a member.")},
            confirmButton={TextButton({transfer=null;v.transfer(target.id)}){Text("Transfer")}},
            dismissButton={TextButton({transfer=null}){Text("Cancel")}})
    }
    if(owner) bans.forEach {id -> Action(Icons.Rounded.PersonAdd,"Unban",id){v.unbanUser(id);bans=v.currentBanList()} }
    if(leave) AlertDialog(onDismissRequest=v::dismissExitRoomConfirmation,title={Text(if(owner) "End room for everyone?" else "Leave room?")},confirmButton={TextButton(v::exitRoom){Text(if(owner) "End room" else "Leave")}},dismissButton={TextButton(v::dismissExitRoomConfirmation){Text("Cancel")}})
}

