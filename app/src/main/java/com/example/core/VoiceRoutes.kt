package com.example.core

import android.content.Context
import android.media.*
import android.os.*
import kotlinx.coroutines.flow.MutableStateFlow

enum class Port(val title:String){
    AUTO("Auto"), PHONE("Phone"), BT("Bluetooth"), WIRED("Wired / USB"), EAR("Earpiece");
    fun label(input:Boolean)=if(this==PHONE) if(input) "Phone mic" else "Speaker" else title
}

@Suppress("DEPRECATION")
class VoiceRoutes(context:Context) {
    private val audio=context.getSystemService(AudioManager::class.java)!!
    private val prefs=context.getSharedPreferences("voice_ports",0)
    private fun saved(key:String)=Port.values().firstOrNull{ it.name==prefs.getString(key,null) } ?: Port.AUTO
    val input=MutableStateFlow(saved("input"))
    val output=MutableStateFlow(saved("output"))
    val status=MutableStateFlow("")
    val frames=MutableStateFlow("")
    private var oldMode:Int?=null
    private var oldSpeaker=false
    private var sco=false
    private val handler=Handler(Looper.getMainLooper())
    private var last=""
    private val update=Runnable { applyDevices() }
    private fun refresh(){
        handler.removeCallbacks(update)
        handler.postDelayed(update,350)
    }
    private val devices=object:AudioDeviceCallback(){
        override fun onAudioDevicesAdded(added:Array<out AudioDeviceInfo>)=refresh()
        override fun onAudioDevicesRemoved(removed:Array<out AudioDeviceInfo>)=refresh()
    }
    fun select(mic:Boolean,p:Port){
        (if(mic) input else output).value=p
        prefs.edit().putString(if(mic) "input" else "output",p.name).apply()
        if(oldMode!=null) applyDevices()
    }
    fun start(){
        if(oldMode==null){
            oldMode=audio.mode
            oldSpeaker=audio.isSpeakerphoneOn
            audio.registerAudioDeviceCallback(devices,handler)
        }
        last=""
        applyDevices()
    }
    fun stop(){
        val mode=oldMode ?: return
        oldMode=null
        audio.unregisterAudioDeviceCallback(devices)
        handler.removeCallbacksAndMessages(null)
        runCatching {
            if(Build.VERSION.SDK_INT>=31) audio.clearCommunicationDevice()
            else {
                if(sco){ audio.isBluetoothScoOn=false; audio.stopBluetoothSco() }
                audio.isSpeakerphoneOn=oldSpeaker
            }
        }
        sco=false
        audio.mode=mode
        status.value=""
        frames.value=""
    }
    private fun kind(d:AudioDeviceInfo):Port?=when(d.type){
        7,26,27 -> Port.BT
        3,4,11,12,22 -> Port.WIRED
        15,2 -> Port.PHONE
        1 -> Port.EAR
        else -> null
    }
    private fun pick(list:List<AudioDeviceInfo>,p:Port):AudioDeviceInfo? {
        val order=if(p==Port.AUTO) listOf(Port.WIRED,Port.BT,Port.PHONE) else listOf(p,Port.PHONE)
        return order.firstNotNullOfOrNull { want -> list.firstOrNull{kind(it)==want} }
    }
    private fun applyDevices(){
        if(oldMode==null || !VoxlinkNative.isRunning()) return
        runCatching {
            audio.mode=AudioManager.MODE_IN_COMMUNICATION
            val inputs=audio.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()
            val outputs=audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            val comm=if(Build.VERSION.SDK_INT>=31) audio.availableCommunicationDevices else outputs
            val sink=pick((comm+outputs).distinctBy{it.id},output.value)
            val source=if (input.value==Port.AUTO && sink?.let(::kind)==Port.BT && inputs.none{kind(it)==Port.BT})
                null else pick(inputs,input.value)
            val out=sink?.let(::kind)
            val mic=source?.let(::kind) ?: if(out==Port.BT && input.value==Port.AUTO) Port.BT else null
            val bt=out==Port.BT || mic==Port.BT || (input.value==Port.BT && comm.any{kind(it)==Port.BT})
            val key="${source?.id}/${sink?.id}/${input.value}/${output.value}/$bt"
            if(key==last) return
            last=key
            val accepted=runCatching {
                if(Build.VERSION.SDK_INT>=31){
                    val target=comm.firstOrNull{kind(it)==if(bt) Port.BT else out}
                    if(target==null){audio.clearCommunicationDevice();false}
                    else audio.setCommunicationDevice(target)
                } else {
                    if(bt && !sco){ audio.startBluetoothSco();audio.isBluetoothScoOn=true;sco=true }
                    if(!bt && sco){audio.isBluetoothScoOn=false;audio.stopBluetoothSco();sco=false}
                    audio.isSpeakerphoneOn=out==Port.PHONE && !bt
                    true
                }
            }.getOrDefault(false)
            val mixed=bt && mic!=out
            val missing=(input.value!=Port.AUTO && input.value!=mic) || (output.value!=Port.AUTO && output.value!=out)
            status.value=listOfNotNull(mic?.label(true),out?.label(false)).joinToString(" → ") +
                when {
                    !accepted || missing -> " · Device unavailable or system fallback"
                    mixed -> " · Android may pair Bluetooth input and output"
                    else -> ""
                }
            handler.postDelayed({
                if(last==key && oldMode!=null && VoxlinkNative.isRunning())
                    VoxlinkNative.routePair(source?.id ?: 0,sink?.id ?: 0)
            },if(bt) 650L else 100L)
        }.onFailure { last="";status.value="Audio routing unavailable" }
    }
}

