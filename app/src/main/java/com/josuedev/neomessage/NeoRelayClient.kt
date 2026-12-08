package com.josuedev.neomessage

import android.content.Context
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * 🌍 NEOGRID MULTI-NODO RELAY CLIENT (ESCALABLE DE 1 PC 1TB HASTA MILLONES DE USUARIOS)
 * - Escucha en vivo /server_config/relay_public_url (túnel Cloudflare HTTPS sin IP fija de tu PC 1TB).
 * - Escucha /nodes_directory para Sharding automático por teléfono (hash(phone) % nodos_activos).
 * - Si tu PC cambia de IP o reinicia el módem, detecta la nueva URL HTTPS y reconecta sola sin reiniciar la app.
 */
object NeoRelayClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private var streamCall: Call? = null
    private var streamJob: Job? = null
    @Volatile private var currentUserId: String = ""
    @Volatile private var discoveredPublicUrl: String = ""
    @Volatile private var discoveryStarted = false
    private val activeShardNodes = CopyOnWriteArrayList<String>()

    private val _incomingMessages = MutableSharedFlow<Pair<String, CloudMessage>>(extraBufferCapacity = 64)
    val incomingMessages = _incomingMessages.asSharedFlow()

    /**
     * Activa el radar dinámico de nodos en Firebase (túnel Cloudflare de PC 1TB + clúster Multi-Nodo).
     */
    fun startNodeDiscovery(context: Context) {
        if (discoveryStarted) return
        discoveryStarted = true
        try {
            val db = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)

            // 1. Escuchar URL pública HTTPS del túnel Cloudflare de tu PC 1TB
            db.getReference("server_config").addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val pubUrl = snapshot.child("relay_public_url").getValue(String::class.java)?.trim()?.trimEnd('/') ?: ""
                    val updatedMs = snapshot.child("updated_ms").getValue(Long::class.java) ?: 0L
                    val isRecent = updatedMs == 0L || (System.currentTimeMillis() - updatedMs) < 10 * 60 * 1000L
                    if (pubUrl.startsWith("https://") && isRecent) {
                        val changed = pubUrl != discoveredPublicUrl
                        discoveredPublicUrl = pubUrl
                        if (changed && currentUserId.isNotEmpty()) {
                            android.util.Log.i("NEO_RELAY", "🌐 Nuevo túnel HTTPS detectado sin IP fija: $pubUrl -> Reconectando...")
                            disconnect()
                            connectInternal(context.applicationContext, currentUserId)
                        }
                    }
                    // Si hay Ollama público publicado en tu PC 1TB y el usuario no configuró uno manual, guardarlo como respaldo
                    val ollamaUrl = snapshot.child("ollama_public_url").getValue(String::class.java)?.trim()?.trimEnd('/') ?: ""
                    if (ollamaUrl.startsWith("https://") && isRecent && NeoAiEngine.getOllamaUrl(context).isEmpty()) {
                        NeoAiEngine.setOllamaUrl(context, ollamaUrl)
                    }
                }
                override fun onCancelled(error: DatabaseError) {}
            })

            // 2. Escuchar directorio Multi-Nodo para Sharding a escala de millones de usuarios
            db.getReference("nodes_directory").addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val list = mutableListOf<String>()
                    snapshot.children.forEach { nodeSnap ->
                        val active = nodeSnap.child("active").getValue(Boolean::class.java) ?: false
                        val url = nodeSnap.child("url").getValue(String::class.java)?.trim()?.trimEnd('/') ?: ""
                        val lastSeen = nodeSnap.child("lastSeen").getValue(Long::class.java) ?: 0L
                        val isFresh = lastSeen == 0L || (System.currentTimeMillis() - lastSeen) < 15 * 60 * 1000L
                        if (active && url.startsWith("http") && isFresh) {
                            list.add(url)
                        }
                    }
                    list.sort()
                    activeShardNodes.clear()
                    activeShardNodes.addAll(list)
                }
                override fun onCancelled(error: DatabaseError) {}
            })
        } catch (_: Exception) {}
    }

    /**
     * Selecciona el nodo óptimo para un usuario específico usando Sharding Determinístico (Consistent Hashing).
     */
    fun getRelayUrlForUser(context: Context, userPhone: String): String {
        val sp = context.getSharedPreferences("NeoPrefs", Context.MODE_PRIVATE)
        val manual = sp.getString("custom_relay_url", "")?.trim()?.trimEnd('/') ?: ""
        if (manual.startsWith("http")) return manual

        val nodes = activeShardNodes.toList()
        if (nodes.isNotEmpty()) {
            val clean = NeoUtils.sanitizeId(userPhone)
            val idx = if (clean.isNotEmpty()) abs(clean.hashCode()) % nodes.size else 0
            return nodes[idx]
        }
        if (discoveredPublicUrl.startsWith("http")) return discoveredPublicUrl
        return NetworkConfig.NEO_RELAY_URL
    }

    fun getRelayUrl(context: Context): String = getRelayUrlForUser(context, currentUserId)

    fun setCustomRelayUrl(context: Context, url: String) {
        val sp = context.getSharedPreferences("NeoPrefs", Context.MODE_PRIVATE)
        sp.edit().putString("custom_relay_url", url.trim().trimEnd('/')).apply()
    }

    fun connect(context: Context, userId: String) {
        startNodeDiscovery(context.applicationContext)
        val cleanUser = NeoUtils.sanitizeId(userId)
        if (cleanUser.isEmpty()) return
        if (cleanUser == currentUserId && streamCall != null && !streamCall!!.isCanceled()) return
        currentUserId = cleanUser
        connectInternal(context.applicationContext, cleanUser)
    }

    private fun connectInternal(context: Context, cleanUser: String) {
        disconnect()
        streamJob?.cancel()
        streamJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive && currentUserId == cleanUser) {
                val baseUrl = getRelayUrlForUser(context, cleanUser)
                val streamUrl = "$baseUrl/stream?user=$cleanUser"
                try {
                    val request = Request.Builder()
                        .url(streamUrl)
                        .header("Accept", "text/event-stream")
                        .build()

                    val call = client.newCall(request)
                    streamCall = call
                    val response = call.execute()

                    if (response.isSuccessful) {
                        android.util.Log.i("NEO_RELAY", "🟢 Conectado a NeoGrid Relay ($baseUrl) para $cleanUser")
                        val reader = BufferedReader(InputStreamReader(response.body?.byteStream() ?: return@launch))
                        var line: String? = reader.readLine()
                        while (line != null && isActive) {
                            if (line.startsWith("data:")) {
                                val jsonStr = line.substring(5).trim()
                                if (jsonStr.isNotEmpty()) {
                                    handleIncomingRelayPayload(context, jsonStr)
                                }
                            }
                            line = reader.readLine()
                        }
                    }
                } catch (_: Exception) {
                    // Silencioso: si la PC secundaria está apagada, Firebase respalda al 100%
                }
                delay(15000)
            }
        }
    }

    fun disconnect() {
        try {
            streamCall?.cancel()
            streamCall = null
        } catch (_: Exception) {}
    }

    private fun handleIncomingRelayPayload(context: Context, jsonStr: String) {
        try {
            val obj = JSONObject(jsonStr)
            val chatId = obj.optString("chatId")
            val msgObj = obj.optJSONObject("message") ?: return

            val msg = CloudMessage(
                id = msgObj.optString("id"),
                text = msgObj.optString("text"),
                timestamp = msgObj.optLong("timestamp", System.currentTimeMillis()),
                senderId = msgObj.optString("senderId"),
                senderName = msgObj.optString("senderName"),
                rank = msgObj.optString("rank", "")
            )

            val localDb = AppDatabase.getDatabase(context)
            CoroutineScope(Dispatchers.IO).launch {
                localDb.messageDao().insertMessage(msg.toEntity(chatId))
            }

            _incomingMessages.tryEmit(chatId to msg)

            val cleanSender = NeoUtils.sanitizeId(msg.senderId)
            if (cleanSender.takeLast(10) != currentUserId.takeLast(10)) {
                NeoNotificationHelper.showNotification(
                    context = context,
                    title = msg.senderName.ifEmpty { "Nuevo mensaje" },
                    message = msg.text,
                    messageId = msg.id,
                    chatId = chatId,
                    otherPhone = cleanSender
                )
            }

            NeoBotManager.dispatchAutoReplyIfNeeded(
                context = context,
                chatId = chatId,
                senderId = msg.senderId,
                myId = currentUserId,
                incomingText = msg.text,
                msgTimestamp = msg.timestamp,
                msgId = msg.id
            )
        } catch (e: Exception) {
            android.util.Log.e("NEO_RELAY", "Error procesando payload de Relay: ${e.message}")
        }
    }

    fun sendMessage(
        context: Context,
        chatId: String,
        recipientPhone: String,
        message: CloudMessage,
        onSuccess: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val cleanTo = NeoUtils.sanitizeId(recipientPhone)
                val baseUrl = getRelayUrlForUser(context, cleanTo)
                val sendUrl = "$baseUrl/send"

                val payload = JSONObject().apply {
                    put("to", cleanTo)
                    put("chatId", chatId)
                    val msgObj = JSONObject().apply {
                        put("id", message.id)
                        put("text", message.text)
                        put("timestamp", message.timestamp)
                        put("senderId", message.senderId)
                        put("senderName", message.senderName)
                        put("rank", message.rank)
                    }
                    put("message", msgObj)
                }

                val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
                val request = Request.Builder().url(sendUrl).post(body).build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        withContext(Dispatchers.Main) { onSuccess?.invoke() }
                    } else {
                        withContext(Dispatchers.Main) { onError?.invoke("Código ${response.code}") }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onError?.invoke(e.message ?: "Error desconocido") }
            }
        }
    }
}
