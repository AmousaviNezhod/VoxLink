package com.example.core

import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.*
import java.io.*

/** Local, bounded request/reply channel. Voice frames never wait on this socket. */
class RoomControl(private val scope: CoroutineScope,
                  private val receive: (String, JSONObject) -> Boolean) {
    private val port = 42890
    private var listener: Job? = null

    fun listen() {
        if (listener?.isActive == true) return
        listener = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    ServerSocket().use { server ->
                        server.reuseAddress = true
                        server.bind(InetSocketAddress(port), 16)
                        server.soTimeout = 500
                        while (isActive) {
                            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                            launch {
                                socket.use {
                                    try {
                                        it.soTimeout = 2500
                                        val request = JSONObject(DataInputStream(it.getInputStream()).readUTF())
                                        val remote = it.inetAddress.hostAddress ?: return@use
                                        val accepted = withContext(Dispatchers.Main.immediate) { receive(remote,request) }
                                        DataOutputStream(it.getOutputStream()).writeBoolean(accepted)
                                    } catch (_: Exception) { /* peer left or invalid frame */ }
                                }
                            }
                        }
                    }
                } catch (_: IOException) { delay(500) }
            }
        }
    }

    fun close() { listener?.cancel(); listener = null }

    suspend fun send(ip: String, data: JSONObject): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use {
                it.connect(InetSocketAddress(ip,port),1000)
                it.soTimeout = 5000
                DataOutputStream(it.getOutputStream()).writeUTF(data.toString())
                DataInputStream(it.getInputStream()).readBoolean()
            }
        } catch (_: IOException) { false }
    }
}
