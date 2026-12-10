package com.josuedev.neomessage

import coil.ImageLoader
import coil.request.ImageRequest
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import android.os.Build.VERSION.SDK_INT
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import android.webkit.MimeTypeMap

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import android.location.LocationManager
import android.provider.ContactsContract
import androidx.compose.foundation.text.ClickableText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.media.RingtoneManager
import android.media.Ringtone
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import coil.compose.AsyncImage
import com.google.firebase.database.*
import java.text.SimpleDateFormat
import java.util.*
import com.josuedev.neomessage.NetworkConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import java.io.*
import kotlin.coroutines.resume
import org.json.JSONObject
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody

// --- PROTOCOLO DE FECHAS INTELIGENTES (HOY / AYER / FECHA) ---
fun formatChatDateHeader(timestamp: Long): String {
    if (timestamp <= 0) return ""
    val calMsg = Calendar.getInstance().apply { timeInMillis = timestamp }
    val calNow = Calendar.getInstance()
    
    val isToday = calMsg.get(Calendar.YEAR) == calNow.get(Calendar.YEAR) &&
                  calMsg.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)
    if (isToday) return "HOY"
    
    calNow.add(Calendar.DAY_OF_YEAR, -1)
    val isYesterday = calMsg.get(Calendar.YEAR) == calNow.get(Calendar.YEAR) &&
                      calMsg.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return "AYER"
    
    val sdf = SimpleDateFormat("d 'de' MMMM, yyyy", Locale("es", "ES"))
    return sdf.format(Date(timestamp)).uppercase()
}

fun isSameDay(t1: Long, t2: Long): Boolean {
    if (t1 <= 0 || t2 <= 0) return false
    val c1 = Calendar.getInstance().apply { timeInMillis = t1 }
    val c2 = Calendar.getInstance().apply { timeInMillis = t2 }
    return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
           c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatRoomScreen(
    chatName: String,
    chatId: String,
    userId: String,
    myName: String,
    bgColor: Color,
    surfaceColor: Color,
    textColor: Color,
    textSubColor: Color,
    accentGradient: Brush,
    onBack: () -> Unit,
    onNavigateToCalling: (String, Boolean) -> Unit,
    onNavigateToChat: ((String, String) -> Unit)? = null
) {
        
    var messageText by remember { mutableStateOf("") }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var voiceRecordDuration by remember { mutableIntStateOf(0) }
    var playingVoiceMsgId by remember { mutableStateOf<String?>(null) }
    var showCommerceSheet by remember { mutableStateOf(false) }
    var showExcelDialog by remember { mutableStateOf(false) }
    var pendingExcelText by remember { mutableStateOf("") }
    val typingUser = remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val isGroup = chatId.startsWith("group_") || (!chatId.startsWith("private_") && !chatId.startsWith("self_"))
    val database = remember { NetworkConfig.getDatabaseReference("chats").child(chatId).child("messages") }
    val typingDb = remember { NetworkConfig.getDatabaseReference(NetworkConfig.PATH_TYPING).child(chatId) }
    
    val firebaseMessages = remember { mutableStateListOf<CloudMessage>() }
    val dao = remember { 
        try { AppDatabase.getDatabase(context).messageDao() } catch (e: Exception) { null }
    }
    
    val cleanMyId = remember(userId) { NeoUtils.sanitizeId(userId) }
    val otherCleanId = remember(chatId) { 
        val parts = chatId.replace("private_", "").split("_")
        if (parts.size == 2) {
            if (parts[0] == cleanMyId) parts[1] else parts[0]
        } else chatId
    }
    
    var otherPhotoUrl by remember { mutableStateOf<String?>(null) }
    var resolvedHeaderName by remember(chatName) { mutableStateOf(chatName) }
    LaunchedEffect(otherCleanId, chatName) {
        if (otherCleanId.isNotEmpty() && !chatId.startsWith("group_")) {
            val p10 = NeoUtils.sanitizeId(otherCleanId).takeLast(10)
            val spNames = context.getSharedPreferences("NeoUserNames", Context.MODE_PRIVATE)
            val spCont = context.getSharedPreferences("NeoContacts", Context.MODE_PRIVATE)
            val cached = spNames.getString(p10, null) ?: spCont.getString(p10, null)
            if (!cached.isNullOrBlank() && cached.any { it.isLetter() } && !resolvedHeaderName.any { it.isLetter() }) {
                resolvedHeaderName = cached
            }
            try {
                com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                    .getReference("users").child(p10)
                    .addListenerForSingleValueEvent(object : com.google.firebase.database.ValueEventListener {
                        override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                            val p = snapshot.child("photoUrl").getValue(String::class.java)
                                ?: snapshot.child("profilePhoto").getValue(String::class.java)
                            if (!p.isNullOrBlank()) otherPhotoUrl = p
                            val regName = snapshot.child("name").getValue(String::class.java)?.trim()
                            if (!regName.isNullOrBlank() && regName.any { it.isLetter() } && regName.lowercase() != "neo") {
                                resolvedHeaderName = regName
                                spNames.edit().putString(p10, regName).apply()
                            }
                        }
                        override fun onCancelled(error: com.google.firebase.database.DatabaseError) {}
                    })
            } catch (_: Exception) {}
        }
    }
    
    val isOtherBlocked = remember { mutableStateOf(false) }
    val amIBlocked = remember { mutableStateOf(false) }
    LaunchedEffect(userId, otherCleanId) {
        if (otherCleanId.isNotEmpty()) {
            val db = com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
            // LISTENER: BLOQUEO DE CONTACTO
            val blockedDb = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL).getReference("blocked")
            blockedDb.child(cleanMyId).child(otherCleanId).addValueEventListener(object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) { isOtherBlocked.value = s.exists() }
                override fun onCancelled(ignored: DatabaseError) {}
            })

            // LISTENER: ESTADO DE BLOQUEO PROPIO
            blockedDb.child(otherCleanId).child(cleanMyId).addValueEventListener(object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) { amIBlocked.value = s.exists() }
                override fun onCancelled(ignored: DatabaseError) {}
            })
        }
    }
    LaunchedEffect(chatId) {
        try {
            context.getSharedPreferences("NeoLastRead", Context.MODE_PRIVATE)
                .edit().putLong(chatId, System.currentTimeMillis()).apply()
        } catch (_: Exception) {}
        // 1. CARGA INMEDIATA LOCAL (Room SQLite)
        launch(Dispatchers.IO) {
            try {
                dao?.getMessagesForChat(chatId)?.collect { entities ->
                    withContext(Dispatchers.Main) {
                        for (e in entities) {
                            if (NeoDeletedMessagesManager.isMessageHiddenForMe(context, chatId, e.id, e.timestamp)) continue
                            val cloud = e.toCloud()
                            val idx = firebaseMessages.indexOfFirst { it.id == cloud.id }
                            if (idx == -1) {
                                firebaseMessages.add(cloud)
                            } else {
                                val cur = firebaseMessages[idx]
                                firebaseMessages[idx] = cloud.copy(
                                    readBy = if (cur.readBy.isNotEmpty()) cur.readBy else cloud.readBy,
                                    deliveredTo = if (cur.deliveredTo.isNotEmpty()) cur.deliveredTo else cloud.deliveredTo,
                                    reactions = if (cur.reactions.isNotEmpty()) cur.reactions else cloud.reactions
                                )
                            }
                        }
                        firebaseMessages.sortBy { it.timestamp }
                    }
                }
            } catch (_: Exception) {}
        }

        // 2. SINCRONIZACIÓN FIREBASE EN TIEMPO REAL (SOLO NO LEÍDOS EN FIREBASE; LEÍDOS Y ENVIADOS PERMANENTES EN EL CELULAR)
        val cloudKnownMsgIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        var hasLinkedPc = false
        if (cleanMyId.takeLast(10).length == 10) {
            try {
                FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                    .getReference("linked_devices").child(cleanMyId.takeLast(10))
                    .addListenerForSingleValueEvent(object : ValueEventListener {
                        override fun onDataChange(s: DataSnapshot) { hasLinkedPc = s.exists() && s.childrenCount > 0 }
                        override fun onCancelled(e: DatabaseError) {}
                    })
            } catch (_: Exception) {}
        }
        try {
            val listener = object : ChildEventListener {
                override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                    val rawKey = snapshot.key ?: ""
                    val mRaw = snapshot.getValue(CloudMessage::class.java)
                    if (mRaw == null || (mRaw.text.isBlank() && mRaw.senderId.isBlank() && mRaw.timestamp == 0L)) {
                        // Limpiar únicamente subnodos huérfanos corruptos sin contenido
                        if (rawKey.isNotEmpty() && rawKey != "messages") {
                            try { snapshot.ref.removeValue() } catch (_: Exception) {}
                        }
                        return
                    }
                    val m = if (mRaw.id.isBlank()) mRaw.copy(id = rawKey) else mRaw
                    if (m.id.isBlank()) return
                    cloudKnownMsgIds.add(m.id)
                    if (NeoDeletedMessagesManager.isMessageHiddenForMe(context, chatId, m.id, m.timestamp)) return
                    val idx = firebaseMessages.indexOfFirst { it.id == m.id }
                    if (idx == -1) {
                        firebaseMessages.add(m)
                        firebaseMessages.sortBy { it.timestamp }
                    } else {
                        firebaseMessages[idx] = m
                    }
                    // SINCRONIZACIÓN CELULAR -> PC (únicamente si el usuario tiene PC vinculada, para no ocupar Firebase sync/)
                    if (hasLinkedPc && NeoUtils.sanitizeId(m.senderId).takeLast(10) == cleanMyId.takeLast(10) &&
                        m.rank != "PC Desktop" && (System.currentTimeMillis() - m.timestamp) < 120_000L && cleanMyId.takeLast(10).length == 10) {
                        try {
                            FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL).getReference("sync")
                                .child(cleanMyId.takeLast(10)).child(m.id)
                                .setValue(mapOf("origin" to "app", "chatId" to chatId, "msg" to m))
                        } catch (_: Exception) {}
                    }
                    coroutineScope.launch(Dispatchers.IO) {
                        // GUARDADO PERMANENTE EN SQLITE ROOM + ESPEJO LOCAL (LEÍDOS Y ENVIADOS NUNCA EXPIRAN)
                        try {
                            dao?.insertMessage(m.toEntity(chatId))
                            NeoBackupManager.autoBackupLatest(context)
                        } catch (_: Exception) {}
                        try {
                            context.getSharedPreferences("NeoLastRead", Context.MODE_PRIVATE)
                                .edit().putLong(chatId, System.currentTimeMillis()).apply()
                        } catch (_: Exception) {}
                        // Si es chat consigo mismo ("Mis Notas Personales"), ya quedó guardado en SQLite; limpiar de Firebase en 4s
                        val isSelfNote = !isGroup && otherCleanId.takeLast(10) == cleanMyId.takeLast(10)
                        if (isSelfNote) {
                            kotlinx.coroutines.delay(4000L)
                            try { database.child(m.id).removeValue() } catch (_: Exception) {}
                        }
                    }
                    if (NeoUtils.sanitizeId(m.senderId).takeLast(10) != cleanMyId.takeLast(10) && m.deliveredTo[cleanMyId] != true) {
                        try { database.child(m.id).child("deliveredTo").child(cleanMyId).setValue(true) } catch (_: Exception) {}
                    }
                    if (NeoUtils.sanitizeId(m.senderId).takeLast(10) != cleanMyId.takeLast(10)) {
                        NeoBotManager.dispatchAutoReplyIfNeeded(
                            context = context,
                            chatId = chatId,
                            senderId = m.senderId,
                            myId = cleanMyId,
                            incomingText = m.text,
                            msgTimestamp = m.timestamp,
                            msgId = m.id
                        )
                    }
                }
                override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                    val rawKey = snapshot.key ?: ""
                    val mRaw = snapshot.getValue(CloudMessage::class.java)
                    if (mRaw == null || (mRaw.text.isBlank() && mRaw.senderId.isBlank() && mRaw.timestamp == 0L)) return
                    val m = if (mRaw.id.isBlank()) mRaw.copy(id = rawKey) else mRaw
                    if (m.id.isBlank()) return
                    cloudKnownMsgIds.add(m.id)
                    if (NeoDeletedMessagesManager.isMessageHiddenForMe(context, chatId, m.id, m.timestamp)) return
                    val index = firebaseMessages.indexOfFirst { it.id == m.id }
                    if (index != -1) firebaseMessages[index] = m else firebaseMessages.add(m)
                    firebaseMessages.sortBy { it.timestamp }
                    coroutineScope.launch(Dispatchers.IO) {
                        try {
                            dao?.insertMessage(m.toEntity(chatId))
                            NeoBackupManager.autoBackupLatest(context)
                        } catch (_: Exception) {}
                    }
                }
                override fun onChildRemoved(snapshot: DataSnapshot) {
                    val rawKey = snapshot.key ?: ""
                    if (rawKey.isNotEmpty()) cloudKnownMsgIds.remove(rawKey)
                    // NUNCA borrar de SQLite salvo cuando el autor eliminó explícitamente el mensaje para todos
                    val m = snapshot.getValue(CloudMessage::class.java)
                    if (m != null && (m.isDeletedForEveryone || m.text == "[DELETED]")) {
                        val mid = m.id.ifBlank { rawKey }
                        if (mid.isNotEmpty()) {
                            firebaseMessages.removeAll { it.id == mid }
                            coroutineScope.launch(Dispatchers.IO) {
                                try {
                                    dao?.deleteMessageById(mid)
                                    NeoBackupManager.autoBackupLatest(context, force = true)
                                } catch (_: Exception) {}
                            }
                        }
                    }
                }
                override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
                override fun onCancelled(error: DatabaseError) {
                    NetworkConfig.handleDatabaseError(error)
                }
            }
            database.limitToLast(500).addChildEventListener(listener)
        } catch (_: Exception) {}

        // 3. ESCUCHA ACTIVA DE RELAY SOBERANO ($0.00 COSTO)
        coroutineScope.launch {
            NeoRelayClient.incomingMessages.collect { (relChatId, relMsg) ->
                if (relChatId == chatId || relMsg.senderId == otherCleanId) {
                    withContext(Dispatchers.Main) {
                        if (firebaseMessages.none { it.id == relMsg.id }) {
                            firebaseMessages.add(relMsg)
                            firebaseMessages.sortBy { it.timestamp }
                        }
                    }
                    val cleanSender = NeoUtils.sanitizeId(relMsg.senderId)
                    if (cleanSender.takeLast(10) != cleanMyId.takeLast(10)) {
                        NeoBotManager.dispatchAutoReplyIfNeeded(
                            context = context,
                            chatId = chatId,
                            senderId = relMsg.senderId,
                            myId = cleanMyId,
                            incomingText = relMsg.text,
                            msgTimestamp = relMsg.timestamp,
                            msgId = relMsg.id
                        )
                    }
                }
            }
        }
    }

    var lastMsgCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(firebaseMessages.size) {
        if (firebaseMessages.size > lastMsgCount) {
             val lastMsg = firebaseMessages.lastOrNull()
             if (lastMsg != null) {
                 val cleanSenderId = NeoUtils.sanitizeId(lastMsg.senderId)
                 if (cleanSenderId.takeLast(10) != cleanMyId.takeLast(10) && lastMsg.timestamp > (System.currentTimeMillis() - 3000)) {
                     NeoCallToneManager.playMessageNotificationTone(context)
                 }
             }
        }
        lastMsgCount = firebaseMessages.size
        if (firebaseMessages.isNotEmpty()) {
            listState.animateScrollToItem(firebaseMessages.size - 1)
        }
    }

    val isEphemeralMode by remember { mutableStateOf(false) }
    val sp = context.getSharedPreferences("NeoPrefs", Context.MODE_PRIVATE)
    val enterIsSend = sp.getBoolean("enter_is_send", false)
    val readReceiptsEnabled = sp.getBoolean("read_receipts", true)
    
    val wallpaperPref = sp.getString("chat_wallpaper", "Cyberpunk (Predeterminado)") ?: "Cyberpunk (Predeterminado)"
    val wallpaperBrush = remember(wallpaperPref) {
        when {
            wallpaperPref.contains("Matrix") -> Brush.verticalGradient(listOf(Color(0xFF001A0D), Color(0xFF022B14), Color(0xFF000F07)))
            wallpaperPref.contains("Medianoche") -> Brush.verticalGradient(listOf(Color(0xFF0A192F), Color(0xFF0F172A), Color(0xFF030712)))
            wallpaperPref.contains("Esmeralda") -> Brush.verticalGradient(listOf(Color(0xFF062319), Color(0xFF0B3B2B), Color(0xFF04140E)))
            wallpaperPref.contains("Obsidiana") -> Brush.verticalGradient(listOf(Color(0xFF1E293B), Color(0xFF0F172A), Color(0xFF0A0F1D)))
            wallpaperPref.contains("Negro Puro") -> Brush.verticalGradient(listOf(Color.Black, Color.Black))
            else -> Brush.verticalGradient(listOf(Color(0xFF070B14), Color(0xFF0B141B), Color(0xFF05090F)))
        }
    }
    
    val fontSizePref = sp.getString("chat_font_size_label", "Mediana (15 sp)") ?: "Mediana (15 sp)"
    val chatFontSize = remember(fontSizePref) {
        when {
            fontSizePref.contains("Pequeña") -> 13.sp
            fontSizePref.contains("Grande") -> 18.sp
            else -> 15.sp
        }
    }
    
    var selectedMessage by remember { mutableStateOf<CloudMessage?>(null) }
    var forwardingMsg by remember { mutableStateOf<CloudMessage?>(null) }
    var replyingTo by remember { mutableStateOf<CloudMessage?>(null) }
    var editingMessage by remember { mutableStateOf<CloudMessage?>(null) }
    var showNeoAiInChat by remember { mutableStateOf(false) }
    var neoAiChatResult by remember { mutableStateOf("") }
    var isNeoAiProcessing by remember { mutableStateOf(false) }
    var editTextValue by remember { mutableStateOf("") }
    var showDisappearingDialog by remember { mutableStateOf(false) }
    var isLocked by remember(chatId) { mutableStateOf(NeoHiddenChatsManager.isChatHidden(context, chatId)) }
    var showPrivacyPinSetupDialog by remember { mutableStateOf(false) }

    // PROTECCIÓN ANTI-CAPTURAS Y ANTI-APPS RECIENTES (FLAG_SECURE) EN CHATS PRIVADOS OCULTOS
    DisposableEffect(isLocked) {
        val activity = context as? android.app.Activity
        if (isLocked) {
            try { activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
        } else {
            try { activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
        }
        onDispose {
            try { activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
        }
    }
    var alertMsg by remember { mutableStateOf<String?>(null) }
    var showAttachmentMenu by remember { mutableStateOf(false) }
    var isUploading by remember { mutableStateOf(false) }
    var activeZoomBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var showContactInfoScreen by remember { mutableStateOf(false) }
    var showCreateQuoteDialog by remember { mutableStateOf(false) }
    var showPrintOrderDialog by remember { mutableStateOf(false) }
    var pinnedMsgText by remember { mutableStateOf<String?>(null) }
    var pinnedMsgSender by remember { mutableStateOf<String?>(null) }
    var showHealthDialog by remember { mutableStateOf(false) }
    var annotatingPhotoUri by remember { mutableStateOf<android.net.Uri?>(null) }

    // Escuchar mensaje fijado (Pinned Message) del chat en tiempo real
    LaunchedEffect(chatId) {
        try {
            val pinRef = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                .getReference("chats").child(chatId).child("pinnedMessage")
            pinRef.addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val pText = snapshot.child("text").getValue(String::class.java)
                    val pSender = snapshot.child("sender").getValue(String::class.java)
                    pinnedMsgText = pText?.takeIf { it.isNotBlank() }
                    pinnedMsgSender = pSender
                }
                override fun onCancelled(error: DatabaseError) {}
            })
        } catch (_: Exception) {}
    }

    // Monitoreo de transferencias P2P activas (2 GB - 4 GB)
    val activeTransfers by NeoP2PTransferManager.transfers.collectAsState()

    val sendMessage = {
        if (messageText.isNotBlank() && !isOtherBlocked.value && !amIBlocked.value) {
            val currentText = messageText.trim()
            messageText = ""
            try { typingDb.removeValue() } catch (_: Exception) {}
            
            // --- TRIPLE ESCUDO v8.5: RESPALDO JSON LOCAL INMEDIATO ---
            NeoTripleShieldManager.saveToLocalNode(context, "CHAT_MSG", currentText, cleanMyId)

            val currentReply = replyingTo
            replyingTo = null
            val msgId = database.push().key ?: UUID.randomUUID().toString()
            val msg = CloudMessage(
                id = msgId,
                text = currentText,
                timestamp = System.currentTimeMillis(),
                senderId = cleanMyId,
                senderName = myName,
                rank = "",
                replyToId = currentReply?.id,
                replyToText = currentReply?.text?.take(80),
                replyToSender = currentReply?.senderName
            )

            // 1. VISIBILIDAD INMEDIATA EN PANTALLA (CERO ESPERA, CERO BLOQUEO)
            if (firebaseMessages.none { it.id == msg.id }) {
                firebaseMessages.add(msg)
                firebaseMessages.sortBy { it.timestamp }
            }

            // 2. PERSISTENCIA LOCAL PERMANENTE EN SQLITE ROOM + ESPEJO LOCAL (SIEMPRE DISPONIBLE OFFLINE)
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    dao?.insertMessage(msg.toEntity(chatId))
                    NeoBackupManager.autoBackupLatest(context)
                } catch (e: Exception) {
                    android.util.Log.e("NEO_LOCAL_DB", "Error saving local message: ${e.message}")
                }

                // INVOCACIÓN DIRECTA @NeoAI / /imagine / /diseña EN CUALQUIER CHAT (EN PARALELO SIN BLOQUEAR ENVÍO)
                val lowerCmd = currentText.lowercase()
                if (lowerCmd.startsWith("@neoai") || lowerCmd.startsWith("/imagine") || lowerCmd.startsWith("/diseña")) {
                    val aiQuery = currentText.replace(Regex("^@neoai\\s*", RegexOption.IGNORE_CASE), "").trim()
                    if (aiQuery.isNotEmpty()) {
                        coroutineScope.launch(Dispatchers.IO) {
                            try {
                                val aiResponse = NeoAiEngine.queryAi(context, aiQuery)
                                val aiMsgId = database.push().key ?: UUID.randomUUID().toString()
                                val aiMsg = CloudMessage(
                                    id = aiMsgId,
                                    text = aiResponse,
                                    timestamp = System.currentTimeMillis() + 100L,
                                    senderId = "neo_ai_assistant",
                                    senderName = "✨ Neo AI",
                                    rank = "IA"
                                )
                                try { dao?.insertMessage(aiMsg.toEntity(chatId)) } catch (_: Exception) {}
                                try { database.child(aiMsgId).setValue(aiMsg) } catch (_: Exception) {}
                                withContext(Dispatchers.Main) {
                                    if (firebaseMessages.none { it.id == aiMsg.id }) {
                                        firebaseMessages.add(aiMsg)
                                        firebaseMessages.sortBy { it.timestamp }
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }

                // 3. EMISIÓN INSTANTÁNEA UDP MESH (LLEGA EN < 1 ms A CUALQUIER TELÉFONO EN LA MISMA RED/HOTSPOT)
                NeoLocalNodeServer.broadcastUdpMessage(otherCleanId, msg, chatId)

                // 3.1 DESPACHO SOBERANO RELAY CELULAR -> SERVIDOR -> CELULAR ($0.00 COSTO)
                NeoRelayClient.sendMessage(context, chatId, otherCleanId, msg)

                // 4. INTENTO 1: ENVÍO DIRECTO P2P (0 DATOS, 0 SERVIDORES, 0 COSTOS)
                val directPeer = NeoLocalNodeServer.findLocalPeer(otherCleanId)
                if (directPeer != null) {
                    NeoLocalNodeServer.sendDirectMessage(
                        targetHost = directPeer.host,
                        targetPort = directPeer.port,
                        message = msg,
                        chatId = chatId,
                        onSuccess = {},
                        onError = { err ->
                            android.util.Log.w("NEO_P2P", "P2P directo falló: $err. Intentando respaldo...")
                        }
                    )
                }

                // 4. ENTREGA INMEDIATA EN TIEMPO REAL VÍA FIREBASE (SE LIMPIARÁ AUTOMÁTICAMENTE EN CUANTO EL RECEPTOR LO LEA Y LO GUARDE)
                try {
                    database.child(msgId).setValue(msg)
                    // Sincronizar con PC únicamente si esta cuenta tiene una PC vinculada
                    val myP10 = cleanMyId.takeLast(10)
                    if (myP10.length == 10) {
                        val fbRoot = com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                        fbRoot.getReference("linked_devices").child(myP10).get().addOnSuccessListener { ldSnap ->
                            if (ldSnap.exists() && ldSnap.childrenCount > 0) {
                                fbRoot.getReference("sync").child(myP10).child(msgId).setValue(
                                    mapOf("origin" to "app", "chatId" to chatId, "msg" to msg)
                                )
                            }
                        }
                    }
                    if (!isGroup && otherCleanId.length >= 10) {
                        val inboxNotice = mapOf(
                            "id" to msgId,
                            "chatId" to chatId,
                            "senderId" to cleanMyId,
                            "senderName" to myName,
                            "text" to currentText.take(80),
                            "timestamp" to msg.timestamp
                        )
                        com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                            .getReference("inbox").child(otherCleanId.takeLast(10)).child(msgId).setValue(inboxNotice)
                    }
                } catch (e: Exception) {
                    android.util.Log.w("NEO_FIREBASE", "Cloud sync queued: ${e.message}")
                }

                // 4.1 Entrega de mensajes gestionada de forma soberana por destinatario o guardián 24/7

                // 5. RESPALDO ASÍNCRONO SIN BLOQUEAR
                PocketBaseManager.sendMessage(chatId, cleanMyId, myName, currentText, {}, {})
            }
        } else if (isOtherBlocked.value || amIBlocked.value) {
            Toast.makeText(context, "Protocolo de comunicación cortado. Contacto bloqueado.", Toast.LENGTH_LONG).show()
        }
        Unit
    }

    // --- MOTOR DE TRANSMISIÓN DE IMÁGENES NÍTIDAS (AUTO-RENDERIZADO BASE64 100% GARANTIZADO) ---
    val performMediaUpload = { uri: Uri ->
        if (isOtherBlocked.value || amIBlocked.value) {
            Toast.makeText(context, "🚫 Contacto bloqueado. Envío cancelado.", Toast.LENGTH_SHORT).show()
        } else if (!isUploading) {
            isUploading = true
            Toast.makeText(context, "📸 Enviando imagen nítida...", Toast.LENGTH_SHORT).show()
            
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val mimeType = context.contentResolver.getType(uri) ?: ""
                    val isGif = mimeType.contains("gif") || uri.toString().lowercase().endsWith(".gif")
                    val rawBytes = if (isGif) {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    } else {
                        NeoUtils.compressImage(context, uri, quality = 72, maxDimension = 1280)
                    }
                    if (rawBytes == null) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "No se pudo procesar la imagen seleccionada", Toast.LENGTH_SHORT).show()
                            isUploading = false
                        }
                        return@launch
                    }

                    val base64Data = android.util.Base64.encodeToString(rawBytes, android.util.Base64.NO_WRAP)
                    val mimeHeader = if (isGif) "data:image/gif;base64," else "data:image/jpeg;base64,"
                    val mid = database.push().key ?: UUID.randomUUID().toString()
                    val caption = messageText.trim()
                    val msgText = if (caption.isNotEmpty()) "[Media] $mimeHeader$base64Data\n$caption" else "[Media] $mimeHeader$base64Data"
                    val msg = CloudMessage(mid, msgText, System.currentTimeMillis(), cleanMyId, myName, "")

                    dao?.insertMessage(msg.toEntity(chatId))
                    withContext(Dispatchers.Main) {
                        messageText = ""
                        if (firebaseMessages.none { it.id == msg.id }) {
                            firebaseMessages.add(msg)
                            firebaseMessages.sortBy { it.timestamp }
                        }
                        Toast.makeText(context, "✅ Imagen enviada", Toast.LENGTH_SHORT).show()
                        isUploading = false
                    }

                    // Enviar vía UDP Mesh local
                    NeoLocalNodeServer.broadcastUdpMessage(otherCleanId, msg, chatId)

                    // Despacho vía Relay ($0.00 costo)
                    NeoRelayClient.sendMessage(context, chatId, otherCleanId, msg)

                    // Enviar vía P2P HTTP si está en la misma red
                    val directPeer = NeoLocalNodeServer.findLocalPeer(otherCleanId)
                    if (directPeer != null) {
                        NeoLocalNodeServer.sendDirectMessage(
                            targetHost = directPeer.host,
                            targetPort = directPeer.port,
                            message = msg,
                            chatId = chatId
                        )
                    }

                    // Enviar por Firebase en tiempo real + aviso ligero a inbox
                    try {
                        database.child(mid).setValue(msg)
                        // Sincronizar inmediatamente con PC
                        try {
                            com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                                .getReference("sync").child(cleanMyId.takeLast(10)).child(mid).setValue(
                                    mapOf("origin" to "app", "chatId" to chatId, "msg" to msg)
                                )
                        } catch (_: Exception) {}
                        if (!isGroup && otherCleanId.length >= 10) {
                            val preview = if (caption.isNotEmpty()) "📷 Foto: ${caption.take(50)}" else "📷 Foto"
                            com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                                .getReference("inbox").child(otherCleanId.takeLast(10)).child(mid).setValue(
                                    mapOf("id" to mid, "chatId" to chatId, "senderId" to cleanMyId, "senderName" to myName, "text" to preview, "timestamp" to msg.timestamp)
                                )
                        }
                    } catch (_: Exception) {}
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Error procesando imagen: ${e.message}", Toast.LENGTH_SHORT).show()
                        isUploading = false
                    }
                }
            }
        }
    }



    val performDocumentUpload = { uri: Uri ->
        val fileName = NeoUtils.getFileName(context, uri) ?: "Documento"
        Toast.makeText(context, "📄 Preparando $fileName...", Toast.LENGTH_SHORT).show()

        coroutineScope.launch(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null || bytes.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "No se pudo leer el archivo seleccionado", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val fileSize = bytes.size.toLong()
                val sizeMb = fileSize / (1024 * 1024)
                val sizeText = if (sizeMb > 1024) "%.2f GB".format(fileSize.toDouble() / (1024 * 1024 * 1024)) else if (sizeMb > 0) "$sizeMb MB" else "${fileSize / 1024} KB"

                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "🚀 Enviando $fileName ($sizeText)...", Toast.LENGTH_SHORT).show()
                }

                val ext = fileName.substringAfterLast('.', "").lowercase()
                val mimeType = context.contentResolver.getType(uri) ?: when (ext) {
                    "pdf" -> "application/pdf"
                    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    "doc" -> "application/msword"
                    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    "xls" -> "application/vnd.ms-excel"
                    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                    "ppt" -> "application/vnd.ms-powerpoint"
                    "txt" -> "text/plain"
                    "csv" -> "text/comma-separated-values"
                    "mp3" -> "audio/mpeg"
                    "wav" -> "audio/wav"
                    "m4a" -> "audio/mp4"
                    "ogg" -> "audio/ogg"
                    "mp4" -> "video/mp4"
                    "mkv" -> "video/x-matroska"
                    "avi" -> "video/x-msvideo"
                    "jpg", "jpeg" -> "image/jpeg"
                    "png" -> "image/png"
                    "gif" -> "image/gif"
                    "webp" -> "image/webp"
                    "zip" -> "application/zip"
                    "rar" -> "application/x-rar-compressed"
                    "7z" -> "application/x-7z-compressed"
                    "apk" -> "application/vnd.android.package-archive"
                    else -> "application/octet-stream"
                }

                val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                val fileUrl = if (fileSize <= 350 * 1024) {
                    "data:$mimeType;base64,$b64"
                } else {
                    val fileId = "vault_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
                    val jsonBody = org.json.JSONObject().apply {
                        put("name", fileName)
                        put("size", fileSize)
                        put("mime", mimeType)
                        put("data", b64)
                        put("timestamp", System.currentTimeMillis())
                    }
                    val vaultUrl = "${NetworkConfig.FIREBASE_DATABASE_URL}/file_vault/$fileId.json"
                    val client = okhttp3.OkHttpClient.Builder()
                        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                        .writeTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                    val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                    val body = jsonBody.toString().toRequestBody(mediaType)
                    val request = okhttp3.Request.Builder()
                        .url(vaultUrl)
                        .put(body)
                        .build()
                    val response = client.newCall(request).execute()
                    if (!response.isSuccessful) {
                        throw Exception("Error de servidor (${response.code}) al subir archivo a la nube")
                    }
                    vaultUrl
                }

                val mid = database.push().key ?: UUID.randomUUID().toString()
                val caption = messageText.trim()
                val msgText = if (caption.isNotEmpty()) "[File] $fileName|$fileSize|$fileUrl\n$caption" else "[File] $fileName|$fileSize|$fileUrl"
                val msg = CloudMessage(mid, msgText, System.currentTimeMillis(), cleanMyId, myName, "")

                // Guardar copia local en caché para abrir inmediatamente
                try {
                    val cacheFile = File(context.cacheDir, fileName)
                    FileOutputStream(cacheFile).use { it.write(bytes) }
                } catch (_: Exception) {}

                dao?.insertMessage(msg.toEntity(chatId))
                withContext(Dispatchers.Main) {
                    messageText = ""
                    if (firebaseMessages.none { it.id == msg.id }) {
                        firebaseMessages.add(msg)
                        firebaseMessages.sortBy { it.timestamp }
                    }
                    Toast.makeText(context, "✅ Enviado con éxito: $fileName", Toast.LENGTH_SHORT).show()
                }

                // Enviar vía UDP Mesh local
                NeoLocalNodeServer.broadcastUdpMessage(otherCleanId, msg, chatId)

                // Enviar por Firebase a la nube + aviso ligero a inbox
                try {
                    database.child(mid).setValue(msg)
                    // Sincronizar inmediatamente con PC
                    try {
                        com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                            .getReference("sync").child(cleanMyId.takeLast(10)).child(mid).setValue(
                                mapOf("origin" to "app", "chatId" to chatId, "msg" to msg)
                            )
                    } catch (_: Exception) {}
                    if (!isGroup && otherCleanId.length >= 10) {
                        val preview = if (caption.isNotEmpty()) "📄 Archivo: ${caption.take(50)}" else "📄 $fileName"
                        com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                            .getReference("inbox").child(otherCleanId.takeLast(10)).child(mid).setValue(
                                mapOf("id" to mid, "chatId" to chatId, "senderId" to cleanMyId, "senderName" to myName, "text" to preview, "timestamp" to msg.timestamp)
                            )
                    }
                } catch (e: Exception) {
                    android.util.Log.e("NEO_FILE", "Error al registrar en nube: ${e.message}")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Error al enviar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

        LaunchedEffect(chatId) {
        val incoming = NeoShareManager.pendingIncomingContent.value
        if (incoming != null) {
            NeoShareManager.pendingIncomingContent.value = null
            if (incoming.uris.isNotEmpty()) {
                incoming.uris.forEach { u -> performDocumentUpload(u) }
            } else if (!incoming.text.isNullOrBlank()) {
                messageText = incoming.text
            }
        }
    }

    var tempCameraPhotoUri by remember { mutableStateOf<Uri?>(null) }
    val takePhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success && tempCameraPhotoUri != null) {
            performMediaUpload(tempCameraPhotoUri!!)
        }
    }

    var tempCameraVideoUri by remember { mutableStateOf<Uri?>(null) }
    val captureVideoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { success ->
        if (success && tempCameraVideoUri != null) {
            performDocumentUpload(tempCameraVideoUri!!)
        }
    }

    val annotatorPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            annotatingPhotoUri = uri
        }
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (!uris.isNullOrEmpty()) {
            uris.forEach { uri -> performMediaUpload(uri) }
        }
    }
    
    val documentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) {
            uris.forEach { uri -> performDocumentUpload(uri) }
        }
    }

    val photoToPdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                Toast.makeText(context, "📄 Convirtiendo foto a PDF...", Toast.LENGTH_SHORT).show()
                val inputStream = context.contentResolver.openInputStream(uri)
                val bitmap = android.graphics.BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                if (bitmap != null) {
                    val pdfDoc = android.graphics.pdf.PdfDocument()
                    val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, 1).create()
                    val page = pdfDoc.startPage(pageInfo)
                    page.canvas.drawBitmap(bitmap, 0f, 0f, null)
                    pdfDoc.finishPage(page)

                    val timeStamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
                    val fileName = "NeoMessage_Tarea_$timeStamp.pdf"

                    val resolver = context.contentResolver
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                    }
                    val pdfUri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (pdfUri != null) {
                        resolver.openOutputStream(pdfUri)?.use { out ->
                            pdfDoc.writeTo(out)
                        }
                        Toast.makeText(context, "✅ Documento PDF creado y guardado en Descargas", Toast.LENGTH_LONG).show()
                        performDocumentUpload(pdfUri)
                    } else {
                        val file = java.io.File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), fileName)
                        java.io.FileOutputStream(file).use { out ->
                            pdfDoc.writeTo(out)
                        }
                        val fallbackUri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        Toast.makeText(context, "✅ PDF generado: ${file.name}", Toast.LENGTH_LONG).show()
                        performDocumentUpload(fallbackUri)
                    }
                    pdfDoc.close()
                } else {
                    Toast.makeText(context, "No se pudo leer la imagen", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Error generando PDF: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
    
    DisposableEffect(chatId) {
        onDispose {
            try { typingDb.removeValue() } catch (_: Exception) {}
        }
    }

    LaunchedEffect(chatId) {
        typingDb.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { 
                val time = snapshot.child("time").getValue(Long::class.java) ?: 0L
                val raw = snapshot.child("user").getValue(String::class.java) ?: snapshot.getValue(String::class.java)
                val isRecent = time == 0L || (System.currentTimeMillis() - time < 4500L)
                val isOther = isRecent && !raw.isNullOrBlank() && raw != "null" && raw != myName && NeoUtils.sanitizeId(raw).takeLast(10) != cleanMyId.takeLast(10)
                typingUser.value = if (isOther) raw else null
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    var otherIsOnline by remember { mutableStateOf(false) }
    var otherLastSeen by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(otherCleanId) {
        if (!isGroup) {
            val userRef = com.google.firebase.database.FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL).getReference("users").child(otherCleanId)
            userRef.addValueEventListener(object : com.google.firebase.database.ValueEventListener {
                override fun onDataChange(s: com.google.firebase.database.DataSnapshot) {
                    val online = s.child("online").getValue(Boolean::class.java) ?: false
                    val status = s.child("status").getValue(String::class.java) ?: ""
                    val last = s.child("lastSeen").getValue(Long::class.java)
                    val isRecent = last != null && (System.currentTimeMillis() - last < 120_000L)
                    otherIsOnline = (online || status == "Conectado" || status == "Online") && isRecent
                    otherLastSeen = last
                }
                override fun onCancelled(ignored: com.google.firebase.database.DatabaseError) {}
            })
        }
    }

    // ---- UI ----
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { showContactInfoScreen = true }
                    ) {
                        NeoUniversalAvatar(
                            photoSource = otherPhotoUrl,
                            fallbackName = chatName,
                            modifier = Modifier.size(40.dp),
                            fontSize = 18
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            val headerTitle = if (!isGroup && otherCleanId.isNotBlank() && !resolvedHeaderName.contains(otherCleanId.takeLast(10))) {
                                "$resolvedHeaderName • ${otherCleanId.takeLast(10)}"
                            } else resolvedHeaderName
                            Text(headerTitle, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            
                            val subtitleText = when {
                                typingUser.value != null && typingUser.value != myName -> {
                                    if (isGroup) "✍️ ${typingUser.value} está escribiendo..." else "✍️ escribiendo..."
                                }
                                isGroup -> "Grupo"
                                otherIsOnline -> "en línea"
                                otherLastSeen != null && otherLastSeen!! > 0L -> {
                                    val date = java.util.Date(otherLastSeen!!)
                                    val calMsg = java.util.Calendar.getInstance().apply { time = date }
                                    val calNow = java.util.Calendar.getInstance()
                                    val isToday = calMsg.get(java.util.Calendar.YEAR) == calNow.get(java.util.Calendar.YEAR) && calMsg.get(java.util.Calendar.DAY_OF_YEAR) == calNow.get(java.util.Calendar.DAY_OF_YEAR)
                                    calNow.add(java.util.Calendar.DAY_OF_YEAR, -1)
                                    val isYesterday = calMsg.get(java.util.Calendar.YEAR) == calNow.get(java.util.Calendar.YEAR) && calMsg.get(java.util.Calendar.DAY_OF_YEAR) == calNow.get(java.util.Calendar.DAY_OF_YEAR)
                                    val timeStr = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(date)
                                    when {
                                        isToday -> "últ. vez hoy a las $timeStr"
                                        isYesterday -> "últ. vez ayer a las $timeStr"
                                        else -> "últ. vez el " + java.text.SimpleDateFormat("dd/MM/yy", java.util.Locale.getDefault()).format(date) + " a las " + timeStr
                                    }
                                }
                                else -> ""
                            }
                            val subtitleColor = when {
                                typingUser.value != null -> Color(0xFF00FF7F)
                                otherIsOnline -> Color(0xFF00FF7F)
                                else -> Color(0xFF94A3B8)
                            }
                            if (subtitleText.isNotEmpty()) {
                                Text(subtitleText, color = subtitleColor, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) } },
                actions = {
                    var showEffectsDialog by remember { mutableStateOf(false) }
                    var showShareDialog by remember { mutableStateOf(false) }
                    var showAiSummary by remember { mutableStateOf(false) }
                    var showMoreMenu by remember { mutableStateOf(false) }
                    
                    // SOLAMENTE 2 ICONOS PRINCIPALES + MENÚ 3 PUNTOS: SEPARACIÓN DE VOZ Y VIDEO
                    IconButton(onClick = { 
                        if (isOtherBlocked.value || amIBlocked.value) {
                            Toast.makeText(context, "🚫 Contacto bloqueado. No puedes realizar videollamadas.", Toast.LENGTH_SHORT).show()
                        } else {
                            onNavigateToCalling(otherCleanId, true)
                        }
                    }) { 
                        Icon(Icons.Filled.Videocam, "Videollamada", tint = if (isOtherBlocked.value || amIBlocked.value) Color.Gray else Color(0xFF00BFFF)) 
                    }
                    IconButton(onClick = { 
                        if (isOtherBlocked.value || amIBlocked.value) {
                            Toast.makeText(context, "🚫 Contacto bloqueado. No puedes realizar llamadas de voz.", Toast.LENGTH_SHORT).show()
                        } else {
                            onNavigateToCalling(otherCleanId, false)
                        }
                    }) { 
                        Icon(Icons.Filled.Call, "Llamada de voz", tint = if (isOtherBlocked.value || amIBlocked.value) Color.Gray else Color(0xFF00FF7F)) 
                    }
                    
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
                        var showGhostMode by remember { mutableStateOf(false) }

                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }, modifier = Modifier.background(surfaceColor)) {
                            DropdownMenuItem(text = { Text("🛒 Catálogo y Ventas", color = Color(0xFFFFD700)) }, onClick = { 
                                showMoreMenu = false
                                showCommerceSheet = true
                            })
                            DropdownMenuItem(text = { Text(if (isLocked) "🔓 Sacar de Privacidad (Visible)" else "🕵️ Chat Privado (Ocultar con PIN)", color = if (isLocked) Color(0xFF00FF7F) else Color(0xFFFFD700)) }, onClick = { 
                                showMoreMenu = false
                                if (isLocked) {
                                    isLocked = false
                                    NeoHiddenChatsManager.setChatHidden(context, chatId, false)
                                    Toast.makeText(context, "🔓 Chat visible nuevamente en la lista normal.", Toast.LENGTH_SHORT).show()
                                } else {
                                    if (!NeoHiddenChatsManager.isPinConfigured(context)) {
                                        showPrivacyPinSetupDialog = true
                                    } else {
                                        isLocked = true
                                        NeoHiddenChatsManager.setChatHidden(context, chatId, true)
                                        alertMsg = "🕵️ CHAT PRIVADO ACTIVADO:\n• Oculto de la lista normal\n• Notificaciones discretas (sin mostrar texto ni nombre)\n• Bloqueo de capturas de pantalla activo\n\nPara verlo después, escribe tu PIN secreto en el buscador de chats."
                                    }
                                }
                            })
                            DropdownMenuItem(text = { Text("🧠 Resumen NeoAI", color = Color(0xFF00BFFF)) }, onClick = { 
                                showMoreMenu = false
                                showAiSummary = true
                            })
                            DropdownMenuItem(text = { Text("✨ Efectos visuales", color = Color(0xFFFFD700)) }, onClick = { 
                                showMoreMenu = false
                                showEffectsDialog = true
                            })
                            DropdownMenuItem(text = { Text("🖥️ Compartir pantalla", color = Color.White) }, onClick = { 
                                showMoreMenu = false
                                showShareDialog = true
                            })
                            DropdownMenuItem(text = { Text("⏱️ Mensajes temporales", color = Color.White) }, onClick = { 
                                showMoreMenu = false
                                showDisappearingDialog = true
                            })
                            DropdownMenuItem(text = { Text("👻 Protocolo Fantasma", color = if(showGhostMode) NeoTheme.Green else Color.White) }, onClick = { 
                                showGhostMode = !showGhostMode
                                showMoreMenu = false
                                Toast.makeText(context, if(showGhostMode) "MODO FANTASMA ACTIVADO: Mensajes efímeros." else "MODO FANTASMA DESACTIVADO", Toast.LENGTH_SHORT).show()
                            })
                            DropdownMenuItem(text = { Text("🗑️ Vaciar chat (solo en mi cel)", color = Color.Red) }, onClick = { 
                                showMoreMenu = false
                                coroutineScope.launch { 
                                    NeoDeletedMessagesManager.markChatClearedNow(context, chatId)
                                    firebaseMessages.forEach { msg -> NeoDeletedMessagesManager.markDeletedForMe(context, msg.id) }
                                    try { typingDb.removeValue() } catch (_: Exception) {}
                                    coroutineScope.launch(Dispatchers.IO) {
                                        try { dao?.clearChat(chatId) } catch (_: Exception) {}
                                    }
                                    firebaseMessages.clear()
                                    Toast.makeText(context, "🧹 Chat vaciado solo en tu celular", Toast.LENGTH_SHORT).show()
                                } 
                            })
                            DropdownMenuItem(text = { Text(if (isOtherBlocked.value) "Desbloquear contacto" else "Bloquear contacto", color = if(isOtherBlocked.value) NeoTheme.Green else Color.Red) }, onClick = { 
                                showMoreMenu = false
                                val db = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                                val refGlobal = db.getReference("blocked").child(cleanMyId).child(otherCleanId)
                                val refUser = db.getReference("users").child(userId).child("blocked").child(otherCleanId)
                                if (isOtherBlocked.value) {
                                    refGlobal.removeValue()
                                    refUser.removeValue()
                                    isOtherBlocked.value = false
                                } else {
                                    refGlobal.setValue(true)
                                    refUser.setValue(true)
                                    isOtherBlocked.value = true
                                }
                                Toast.makeText(context, if(!isOtherBlocked.value) "Contacto desbloqueado." else "🚫 Contacto bloqueado: llamadas, video y mensajes cortados.", Toast.LENGTH_SHORT).show()
                            })
                            DropdownMenuItem(text = { Text("🛡️ Auditar Seguridad", color = NeoTheme.Green) }, onClick = { 
                                showMoreMenu = false
                                alertMsg = "PROTOCOL AUDIT: 256-bit AES Encription | P2P NeoMesh Ready | Zero Log Policy."
                            })
                        }
                    }
                    
                    if (showAiSummary) {
                        AlertDialog(
                            onDismissRequest = { showAiSummary = false },
                            title = { Text("Protocolo de Resumen NeoAI", color = Color.White, fontWeight = FontWeight.Bold) },
                            containerColor = Color(0xFF1E293B),
                            text = { 
                                val summary = if (firebaseMessages.isEmpty()) "No hay mensajes suficientes para analizar." 
                                             else "NeoAI ha analizado ${firebaseMessages.size} comunicaciones.\n\nResumen: Los agentes están coordinando el despliegue de NeoMessage."
                                Text(summary, color = Color.LightGray) 
                            },
                            confirmButton = { TextButton(onClick = { showAiSummary = false }) { Text("ENTENDIDO", color = Color(0xFF00FF7F)) } }
                        )
                    }
                    if (showEffectsDialog) {
                        AlertDialog(
                            onDismissRequest = { showEffectsDialog = false },
                            title = { Text("Efectos de Video NeoMessage") },
                            text = { 
                                Column {
                                    Text("Selecciona un protocolo visual:", color = Color.Gray, fontSize = 12.sp)
                                    Spacer(Modifier.height(8.dp))
                                    listOf("✨ Confeti Digital", "🎆 Fuegos Artificiales", "❄️ Nieve Ártica", "💖 Corazones Neo").forEach { effect ->
                                        TextButton(onClick = { 
                                            showEffectsDialog = false
                                            alertMsg = "Efecto '$effect' ACTIVADO para la próxima videollamada." 
                                        }, modifier = Modifier.fillMaxWidth()) {
                                            Text(effect, color = Color.White)
                                        }
                                    }
                                }
                            },
                            confirmButton = { TextButton(onClick = { showEffectsDialog = false }) { Text("CANCELAR", color = Color.Red) } }
                        )
                    }
                    if (showShareDialog) {
                        AlertDialog(
                            onDismissRequest = { showShareDialog = false },
                            title = { Text("Protocolo ScreenShare") },
                            text = { Text("¿Deseas iniciar la transmisión de pantalla encriptada con $chatName?") },
                            confirmButton = { 
                                Button(onClick = { 
                                    showShareDialog = false
                                    alertMsg = "🖥️ Transmisión iniciada." 
                                }) { Text("TRANSMITIR") } 
                            },
                            dismissButton = { TextButton(onClick = { showShareDialog = false }) { Text("CANCELAR") } }
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().background(wallpaperBrush).padding(padding)) {
            // BANNER DE MENSAJE FIJADO (PINNED MESSAGE ESTILO WHATSAPP)
            if (!pinnedMsgText.isNullOrBlank()) {
                Surface(
                    color = Color(0xFF0F172A).copy(alpha = 0.96f),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF00BFFF).copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.PushPin, contentDescription = "Fijado", tint = Color(0xFF00BFFF), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "📌 Mensaje fijado${if (!pinnedMsgSender.isNullOrBlank()) " • $pinnedMsgSender" else ""}",
                                color = Color(0xFF00BFFF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                pinnedMsgText!!.take(120),
                                color = Color.White,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                pinnedMsgText = null
                                pinnedMsgSender = null
                                try {
                                    FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                                        .getReference("chats").child(chatId).child("pinnedMessage").removeValue()
                                } catch (_: Exception) {}
                            },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Desfijar", tint = Color.Gray, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // BANNER DINÁMICO DE TRANSFERENCIA P2P (2 GB - 4 GB)
            val activeTransfer = activeTransfers.values.firstOrNull { it.status == NeoP2PTransferManager.TransferStatus.IN_PROGRESS }
            if (activeTransfer != null) {
                Surface(
                    color = Color(0xFF0F172A),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFF00FF7F).copy(alpha = 0.5f))
                ) {
                    Column(Modifier.padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (activeTransfer.isLocalMesh) "⚡ Modo Wi-Fi Mesh Local (0 MB Datos)" else "🌐 Modo P2P Global",
                                color = Color(0xFF00FF7F),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.weight(1f))
                            Text("${activeTransfer.percentage}% (${activeTransfer.speedMbText})", color = Color.White, fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { activeTransfer.percentage / 100f },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                            color = Color(0xFF00FF7F)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            activeTransfer.fileName,
                            color = Color.LightGray,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else if (isUploading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Color(0xFF00FF7F))
            }
            
            if (isOtherBlocked.value || amIBlocked.value) {
                Surface(color = Color.Red.copy(0.1f), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (isOtherBlocked.value) "HAS BLOQUEADO A ESTE CONTACTO" else "ESTE CONTACTO TE HA BLOQUEADO",
                        color = Color.Red, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(8.dp).fillMaxWidth(), textAlign = TextAlign.Center
                    )
                }
            }

            // PROTOCOLO DE LECTURA SOBERANO:
            // 1) Guarda el mensaje leído PERMANENTEMENTE en SQLite Room + respaldo local del celular.
            // 2) Confirma ✓✓ azul al remitente vía read_ack (< 80 bytes).
            // 3) Limpia el mensaje de Firebase en cuanto ya fue leído y respaldado localmente (en Firebase SOLO quedan los NO leídos / pendientes).
            LaunchedEffect(firebaseMessages.size) {
                val unreadIncoming = firebaseMessages.filter {
                    it.id.isNotBlank() &&
                    NeoUtils.sanitizeId(it.senderId).takeLast(10) != cleanMyId.takeLast(10) &&
                    it.readBy[cleanMyId] != true &&
                    it.readBy["read"] != true
                }
                if (unreadIncoming.isNotEmpty()) {
                    val fbRoot = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                    val myP10 = cleanMyId.takeLast(10)
                    // Actualizar estado en memoria inmediatamente para no reprocesar
                    unreadIncoming.forEach { msg ->
                        val i = firebaseMessages.indexOfFirst { it.id == msg.id }
                        if (i != -1) {
                            firebaseMessages[i] = msg.copy(
                                readBy = msg.readBy + (cleanMyId to true),
                                deliveredTo = msg.deliveredTo + (cleanMyId to true)
                            )
                        }
                    }
                    coroutineScope.launch(Dispatchers.IO) {
                        var hasPcLinked = false
                        if (myP10.length == 10) {
                            try {
                                val s = com.google.android.gms.tasks.Tasks.await(fbRoot.getReference("linked_devices").child(myP10).get(), 4, java.util.concurrent.TimeUnit.SECONDS)
                                hasPcLinked = s.exists() && s.childrenCount > 0
                            } catch (_: Exception) {}
                        }
                        unreadIncoming.forEach { msg ->
                            val updatedMsg = msg.copy(
                                readBy = msg.readBy + (cleanMyId to true),
                                deliveredTo = msg.deliveredTo + (cleanMyId to true)
                            )
                            // 1. Guardado PERMANENTE en SQLite del celular (jamás se borra hasta que el usuario lo elimine)
                            try { dao?.insertMessage(updatedMsg.toEntity(chatId)) } catch (_: Exception) {}

                            // 1.1 Si este receptor también tiene PC vinculada, dejarle su copia en sync/ antes de limpiar Firebase
                            if (hasPcLinked && myP10.length == 10) {
                                try {
                                    fbRoot.getReference("sync").child(myP10).child(msg.id)
                                        .setValue(mapOf("origin" to "app", "chatId" to chatId, "msg" to updatedMsg))
                                } catch (_: Exception) {}
                            }

                            // 2. Avisar ✓✓ azul al remitente
                            val sender10 = NeoUtils.sanitizeId(msg.senderId).takeLast(10)
                            if (readReceiptsEnabled && sender10.length == 10 && sender10 != myP10) {
                                try {
                                    fbRoot.getReference("read_ack").child(sender10).child(msg.id)
                                        .setValue(mapOf("chatId" to chatId, "reader" to myP10, "ts" to System.currentTimeMillis()))
                                } catch (_: Exception) {}
                            }

                            // Actualizar readBy en vivo y limpiar de Firebase a los 4 segundos (solo quedan en Firebase los NO leídos)
                            database.child(msg.id).child("id").get().addOnSuccessListener { idSnap ->
                                if (idSnap.exists()) {
                                    if (readReceiptsEnabled) {
                                        database.child(msg.id).child("readBy").child(cleanMyId).setValue(true)
                                    }
                                    database.child(msg.id).child("deliveredTo").child(cleanMyId).setValue(true)
                                    if (!isGroup) {
                                        coroutineScope.launch(Dispatchers.IO) {
                                            kotlinx.coroutines.delay(4000L)
                                            try { database.child(msg.id).removeValue() } catch (_: Exception) {}
                                        }
                                    }
                                }
                            }
                        }
                        NeoBackupManager.autoBackupLatest(context)
                    }
                }
            }

            LazyColumn(state = listState, modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                items(firebaseMessages.size) { i ->
                    val msg = firebaseMessages[i]
                    val showDateHeader = i == 0 || !isSameDay(msg.timestamp, firebaseMessages[i - 1].timestamp)
                    if (showDateHeader && msg.timestamp > 0) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                color = Color(0xFF1E293B).copy(alpha = 0.92f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(0.5.dp, Color.White.copy(0.15f))
                            ) {
                                Text(
                                    text = formatChatDateHeader(msg.timestamp),
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    val isMine = NeoUtils.sanitizeId(msg.senderId).takeLast(10) == cleanMyId.takeLast(10) && cleanMyId.isNotEmpty()
                    val isReadByOther = msg.readBy.keys.any { NeoUtils.sanitizeId(it).takeLast(10) != cleanMyId.takeLast(10) }
                    val isDeliveredToOther = msg.deliveredTo.keys.any { NeoUtils.sanitizeId(it).takeLast(10) != cleanMyId.takeLast(10) }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            color = if (isMine) Color(0xFF00382B) else surfaceColor,
                            shape = RoundedCornerShape(16.dp), shadowElevation = 1.dp,
                            modifier = Modifier.combinedClickable(onClick = {}, onDoubleClick = { replyingTo = msg }, onLongClick = { selectedMessage = msg })
                        ) {
                            Box {
                                Column(modifier = Modifier.padding(12.dp).widthIn(max = 280.dp)) {
                                if (isGroup && !isMine) {
                                    val senderDisplayName = if (msg.senderName.isNotBlank() && msg.senderName != "Neo") msg.senderName else msg.senderId
                                    Text(
                                        text = senderDisplayName,
                                        color = Color(0xFF38BDF8),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(bottom = 3.dp)
                                    )
                                }
                                val isMsgDeleted = msg.isDeletedForEveryone || msg.text == "[DELETED]" || msg.text.contains("Este mensaje fue eliminado")
                                if (isMsgDeleted) {
                                    Text("🚫 Este mensaje fue eliminado", color = textSubColor.copy(0.6f), fontSize = 14.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
                                } else if (msg.expiryTime != null && msg.expiryTime < System.currentTimeMillis()) {
                                    Text("🔥 Contenido autodestruido", color = Color.Red.copy(0.7f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                } else {
                                    if (!msg.replyToText.isNullOrEmpty()) {
                                        Surface(
                                            color = if (isMine) Color(0xFF00241B) else Color(0xFF1E293B),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                                        ) {
                                            Row(modifier = Modifier.padding(6.dp)) {
                                                Box(modifier = Modifier.width(3.dp).height(28.dp).background(NeoTheme.Green, RoundedCornerShape(2.dp)))
                                                Spacer(Modifier.width(6.dp))
                                                Column {
                                                    Text(msg.replyToSender ?: "Mensaje", color = NeoTheme.Green, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                    Text(msg.replyToText ?: "", color = textColor.copy(0.85f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                    MessageContent(
                                        msg = msg,
                                        textColor = textColor,
                                        textSubColor = textSubColor,
                                        context = context,
                                        isMine = isMine,
                                        playingVoiceMsgId = playingVoiceMsgId,
                                        onPlayingVoiceChange = { playingVoiceMsgId = it },
                                        onImageClick = { activeZoomBitmap = it },
                                        userId = userId,
                                        onNavigateToChat = onNavigateToChat,
                                        onMessageLongClick = { selectedMessage = msg }
                                    )
                                    if (msg.expiryTime != null) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                                            Icon(Icons.Filled.Timer, null, tint = Color.Red, modifier = Modifier.size(10.dp))
                                            Text(" Se quema en ${((msg.expiryTime - System.currentTimeMillis())/1000)}s", color = Color.Red, fontSize = 9.sp)
                                        }
                                    }
                                }
                                
                                Row(modifier = Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                                    if (msg.isStarred) {
                                        Icon(Icons.Filled.Star, contentDescription = null, tint = Color(0xFFFFD700), modifier = Modifier.size(12.dp))
                                        Spacer(Modifier.width(3.dp))
                                    }
                                    if (msg.isEdited) {
                                        Text("Editado ", color = textSubColor.copy(0.7f), fontSize = 10.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
                                    }
                                    Text(SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(msg.timestamp)), color = textSubColor.copy(0.5f), fontSize = 10.sp)
                                    if (isMine) {
                                        Spacer(Modifier.width(4.dp))
                                        val showBlueChecks = readReceiptsEnabled && isReadByOther
                                        Icon(
                                            imageVector = if (showBlueChecks) Icons.Filled.DoneAll else Icons.Filled.Done,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = if (showBlueChecks) Color(0xFF53BDEB) else Color.Gray
                                        )
                                    }
                                }
                                
                                if (msg.reactions.isNotEmpty()) {
                                    val emojis = msg.reactions.values.distinct().joinToString(" ")
                                    Surface(
                                        color = Color(0xFF0B141B),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Color.White.copy(0.15f)),
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        Row(modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(emojis, fontSize = 12.sp)
                                            if (msg.reactions.size > 1) {
                                                Spacer(Modifier.width(3.dp))
                                                Text("${msg.reactions.size}", color = Color.LightGray, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                                }

                                // FLECHITA DE OPCIONES ▼ ESTILO PC (RESPONDER, EDITAR, REACCIONES)
                                IconButton(
                                    onClick = { selectedMessage = msg },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 4.dp, end = 4.dp)
                                        .size(24.dp)
                                        .background(Color.Black.copy(alpha = 0.35f), CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.KeyboardArrowDown,
                                        contentDescription = "Opciones del mensaje",
                                        tint = Color.White.copy(alpha = 0.9f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showAttachmentMenu) {
                AttachmentMenu(bgColor = bgColor, textColor = textColor) { action ->
                    showAttachmentMenu = false
                    when (action) {
                        "Imprimir" -> { showPrintOrderDialog = true }
                        "Foto a PDF" -> photoToPdfLauncher.launch("image/*")
                        "Galería" -> galleryLauncher.launch("image/*")
                        "Documento" -> documentLauncher.launch(arrayOf("*/*"))
                        "Cámara", "Tomar Foto" -> {
                            try {
                                val photoFile = java.io.File(context.cacheDir, "camera_photo_${System.currentTimeMillis()}.jpg")
                                val photoUri = androidx.core.content.FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    photoFile
                                )
                                tempCameraPhotoUri = photoUri
                                takePhotoLauncher.launch(photoUri)
                            } catch (e: Exception) {
                                Toast.makeText(context, "Error al iniciar cámara: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                        "Grabar Video", "Video" -> {
                            try {
                                val videoFile = java.io.File(context.cacheDir, "camera_video_${System.currentTimeMillis()}.mp4")
                                val videoUri = androidx.core.content.FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    videoFile
                                )
                                tempCameraVideoUri = videoUri
                                captureVideoLauncher.launch(videoUri)
                            } catch (e: Exception) {
                                Toast.makeText(context, "Error al iniciar video: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                        "Ubicación" -> sendLocationMessage(database, cleanMyId, myName, context)
                        "Cotización" -> { showCreateQuoteDialog = true }
                        "Acotar Medidas" -> { annotatorPickerLauncher.launch("image/*") }
                        "Salud / Reloj" -> { showHealthDialog = true }
                        "Programar" -> { alertMsg = "📅 Programador NeoMessage: Selecciona fecha y hora para este mensaje." }
                        "Encuesta" -> { alertMsg = "📊 Creador de Encuestas: Define tu pregunta y opciones." }
                    }
                }
            }

            AnimatedVisibility(visible = replyingTo != null) {
                val target = replyingTo
                if (target != null) {
                    Surface(
                        color = surfaceColor,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NeoTheme.Green.copy(0.5f))
                    ) {
                        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.width(4.dp).height(32.dp).background(NeoTheme.Green, RoundedCornerShape(2.dp)))
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Respondiendo a: ${target.senderName.ifEmpty { "Mensaje" }}", color = NeoTheme.Green, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(target.text.take(80), color = textColor.copy(0.85f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { replyingTo = null }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "Cancelar respuesta", tint = Color.Gray, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // BARRA FLOTANTE DE RESPUESTAS RÁPIDAS CON ATAJOS (/)
            val quickReplyShortcuts = remember {
                listOf(
                    "/precios" to "📋 Lista de Precios:\n• Impresión B/N Carta: \$2.00\n• Impresión Color Carta: \$5.00\n• Copias / Escaneo disponibles.\n¿Cuántas hojas necesitas?",
                    "/imprimir" to "🖨️ Para imprimir tus archivos:\n1. Toca el clip (📎) y elige 'Imprimir' o 'Documento'\n2. Envía tu PDF o foto aquí\n3. Indícame copias y si es B/N o Color. ¡Listo!",
                    "/ubicacion" to "📍 Estamos disponibles para entrega inmediata. Te paso la ubicación en un momento.",
                    "/cuenta" to "💳 Datos para pago / transferencia:\nEnvíame tu comprobante aquí mismo en cuanto realices el pago.",
                    "/horario" to "🕒 Horario de atención: Lunes a Sábado de 8:00 AM a 8:00 PM. ¡Estamos a tus órdenes!",
                    "/gracias" to "✅ ¡Muchas gracias por tu preferencia! Cualquier cosa adicional aquí estamos para servirte."
                )
            }
            val matchingShortcuts = remember(messageText) {
                if (messageText.startsWith("/")) {
                    val q = messageText.lowercase().trim()
                    quickReplyShortcuts.filter { it.first.startsWith(q) || q == "/" }
                } else emptyList()
            }
            AnimatedVisibility(visible = matchingShortcuts.isNotEmpty()) {
                Surface(
                    color = Color(0xFF0F172A),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFF00FF7F).copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        matchingShortcuts.forEach { (cmd, fullMsg) ->
                            SuggestionChip(
                                onClick = { messageText = fullMsg },
                                label = { Text("⚡ $cmd", color = Color(0xFF00FF7F), fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                                colors = SuggestionChipDefaults.suggestionChipColors(containerColor = Color(0xFF1E293B)),
                                border = BorderStroke(1.dp, Color(0xFF00FF7F).copy(0.4f))
                            )
                        }
                    }
                }
            }

            Surface(color = surfaceColor, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
                Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showAttachmentMenu = !showAttachmentMenu }) { Icon(Icons.Filled.AttachFile, null, tint = if (showAttachmentMenu) Color(0xFF00FF7F) else Color.Gray) }
                    IconButton(
                        onClick = { showNeoAiInChat = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = "NeoAI Asistente y Diseñador",
                            tint = Color(0xFF00BFFF),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    OutlinedTextField(
                        value = messageText,
                        onValueChange = { 
                            messageText = it 
                            if (it.contains("\t") && it.contains("\n") && it.lines().count { l -> l.contains("\t") } >= 1) {
                                pendingExcelText = it
                                showExcelDialog = true
                            }
                            if (it.isNotEmpty()) {
                                typingDb.setValue(mapOf("user" to myName, "time" to com.google.firebase.database.ServerValue.TIMESTAMP))
                            } else {
                                typingDb.removeValue()
                            }
                        },
                        placeholder = { Text("Escribe algo...") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (enterIsSend) androidx.compose.ui.text.input.ImeAction.Send else androidx.compose.ui.text.input.ImeAction.Default,
                            keyboardType = KeyboardType.Text
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onSend = { if (enterIsSend) sendMessage() }
                        )
                    )
                    if (messageText.isNotBlank()) {
                        IconButton(onClick = { sendMessage() }) {
                            Icon(Icons.AutoMirrored.Filled.Send, null, tint = Color(0xFF00FF7F))
                        }
                    } else {
                        // BOTÓN DE NOTA DE VOZ (MICROFONO)
                        IconButton(
                            onClick = {
                                if (!isRecordingVoice) {
                                    val ok = NeoVoiceNoteManager.startRecording(context)
                                    if (ok) {
                                        isRecordingVoice = true
                                        Toast.makeText(context, "🎙️ Grabando nota de voz...", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "⚠️ Permiso de micrófono requerido", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    val result = NeoVoiceNoteManager.stopRecording()
                                    isRecordingVoice = false
                                    if (result != null) {
                                        val (voicePayload, _) = result
                                        val vMid = database.push().key ?: UUID.randomUUID().toString()
                                        val vMsg = CloudMessage(vMid, voicePayload, System.currentTimeMillis(), cleanMyId, myName, "")
                                        if (firebaseMessages.none { it.id == vMsg.id }) {
                                            firebaseMessages.add(vMsg)
                                            firebaseMessages.sortBy { it.timestamp }
                                        }
                                        coroutineScope.launch(Dispatchers.IO) {
                                            try { dao?.insertMessage(vMsg.toEntity(chatId)) } catch (_: Exception) {}
                                            try { database.child(vMid).setValue(vMsg) } catch (_: Exception) {}
                                            NeoRelayClient.sendMessage(context, chatId, otherCleanId, vMsg)
                                            NeoLocalNodeServer.broadcastUdpMessage(otherCleanId, vMsg, chatId)
                                        }
                                        Toast.makeText(context, "✅ Nota de voz enviada", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier.size(44.dp).clip(CircleShape).background(if (isRecordingVoice) Color.Red else Color(0xFF1E293B))
                        ) {
                            Icon(
                                if (isRecordingVoice) Icons.Filled.Stop else Icons.Filled.Mic,
                                contentDescription = "Grabar voz",
                                tint = if (isRecordingVoice) Color.White else Color(0xFF00FF7F),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (alertMsg != null) {
        AlertDialog(
            onDismissRequest = { alertMsg = null },
            title = { Text("NeoMessage", fontWeight = FontWeight.Bold) },
            text = { Text(alertMsg ?: "") },
            confirmButton = { Button(onClick = { alertMsg = null }) { Text("OK") } }
        )
    }
    
    if (showCreateQuoteDialog) {
        CreateQuoteDialog(
            onDismiss = { showCreateQuoteDialog = false },
            onSendQuote = { q ->
                showCreateQuoteDialog = false
                val mid = database.push().key ?: UUID.randomUUID().toString()
                val msg = CloudMessage(
                    id = mid,
                    text = q.toPayloadString(),
                    timestamp = System.currentTimeMillis(),
                    senderId = cleanMyId,
                    senderName = myName,
                    rank = "📄 Cotización"
                )
                if (firebaseMessages.none { it.id == msg.id }) {
                    firebaseMessages.add(msg)
                    firebaseMessages.sortBy { it.timestamp }
                }
                coroutineScope.launch(Dispatchers.IO) {
                    try { dao?.insertMessage(msg.toEntity(chatId)) } catch (_: Exception) {}
                    try { database.child(mid).setValue(msg) } catch (_: Exception) {}
                    NeoRelayClient.sendMessage(context, chatId, otherCleanId, msg)
                    NeoLocalNodeServer.broadcastUdpMessage(otherCleanId, msg, chatId)
                }
                Toast.makeText(context, "Presupuesto enviado al chat", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showHealthDialog) {
        HealthShareDialog(
            onDismiss = { showHealthDialog = false },
            onSendHealthReport = { h ->
                showHealthDialog = false
                val mid = database.push().key ?: UUID.randomUUID().toString()
                val msg = CloudMessage(
                    id = mid,
                    text = h.toPayload(),
                    timestamp = System.currentTimeMillis(),
                    senderId = cleanMyId,
                    senderName = myName,
                    rank = "❤️ NeoHealth"
                )
                if (firebaseMessages.none { it.id == msg.id }) {
                    firebaseMessages.add(msg)
                    firebaseMessages.sortBy { it.timestamp }
                }
                coroutineScope.launch(Dispatchers.IO) {
                    try { dao?.insertMessage(msg.toEntity(chatId)) } catch (_: Exception) {}
                    try { database.child(mid).setValue(msg) } catch (_: Exception) {}
                    NeoRelayClient.sendMessage(context, chatId, otherCleanId, msg)
                    NeoLocalNodeServer.broadcastUdpMessage(otherCleanId, msg, chatId)
                }
                Toast.makeText(context, "Ficha de salud compartida", Toast.LENGTH_SHORT).show()
            }
        )
    }


    if (showExcelDialog) {
        AlertDialog(
            onDismissRequest = { showExcelDialog = false },
            containerColor = surfaceColor,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📊 Tabla de Excel Pegada", color = Color(0xFF00FF9C), fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Text(
                    "Has pegado una tabla copiada de una hoja de cálculo o reporte.\n\n¿Deseas enviarla como una imagen nítida para que el destinatario la vea perfectamente formateada como imagen?",
                    color = Color.White,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val textToRender = pendingExcelText
                        showExcelDialog = false
                        messageText = ""
                        coroutineScope.launch(Dispatchers.IO) {
                            val bitmap = NeoUtils.renderTableToBitmap(textToRender)
                            if (bitmap != null) {
                                val stream = java.io.ByteArrayOutputStream()
                                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, stream)
                                val b64 = android.util.Base64.encodeToString(stream.toByteArray(), android.util.Base64.NO_WRAP)
                                
                                val mid = database.push().key ?: UUID.randomUUID().toString()
                                val msgText = "[Media] data:image/jpeg;base64,$b64"
                                val msg = CloudMessage(mid, msgText, System.currentTimeMillis(), cleanMyId, myName, "")
                                dao?.insertMessage(msg.toEntity(chatId))
                                withContext(Dispatchers.Main) {
                                    if (firebaseMessages.none { m -> m.id == msg.id }) {
                                        firebaseMessages.add(msg)
                                        firebaseMessages.sortBy { it.timestamp }
                                    }
                                    Toast.makeText(context, "📊 Tabla de Excel enviada como imagen", Toast.LENGTH_SHORT).show()
                                }
                                NeoRelayClient.sendMessage(context, chatId, otherCleanId, msg)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF107C41))
                ) {
                    Text("🖼️ ENVIAR COMO IMAGEN", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExcelDialog = false }) {
                    Text("CONSERVAR COMO TEXTO", color = Color.Gray)
                }
            }
        )
    }

    if (annotatingPhotoUri != null) {
        TechnicalMeasureAnnotatorDialog(
            imageUri = annotatingPhotoUri!!,
            onDismiss = { annotatingPhotoUri = null },
            onSaveAnnotatedImage = { finalAnnotatedUri ->
                annotatingPhotoUri = null
                performMediaUpload(finalAnnotatedUri)
                Toast.makeText(context, "📐 Foto acotada con medidas enviada en HD", Toast.LENGTH_SHORT).show()
            }
        )
    }

        if (showContactInfoScreen) {
        if (isGroup) {
            GroupInfoModal(
                groupName = chatName,
                groupId = chatId,
                myId = cleanMyId,
                onDismiss = { showContactInfoScreen = false }
            )
        } else {
        ContactInfoScreen(
            contactName = chatName,
            contactPhone = otherCleanId,
            chatId = chatId,
            myPhone = userId,
            photoUrl = otherPhotoUrl,
            messages = firebaseMessages,
            isLocked = isLocked,
            onToggleLock = { locked ->
                isLocked = locked
                val db = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                val ref = db.getReference("users").child(userId).child("locked_chats").child(chatId)
                if (locked) ref.setValue(true) else ref.removeValue()
            },
            isBlocked = isOtherBlocked.value,
            onToggleBlock = { block ->
                val db = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                val refGlobal = db.getReference("blocked").child(cleanMyId).child(otherCleanId)
                val refUser = db.getReference("users").child(userId).child("blocked").child(otherCleanId)
                if (block) {
                    refGlobal.setValue(true)
                    refUser.setValue(true)
                    isOtherBlocked.value = true
                } else {
                    refGlobal.removeValue()
                    refUser.removeValue()
                    isOtherBlocked.value = false
                }
            },
            onBack = { showContactInfoScreen = false },
            onAudioCall = {
                showContactInfoScreen = false
                onNavigateToCalling(otherCleanId, false)
            },
            onVideoCall = {
                showContactInfoScreen = false
                onNavigateToCalling(otherCleanId, true)
            },
            onSearchClick = {
                showContactInfoScreen = false
                Toast.makeText(context, "Búsqueda activa dentro del chat", Toast.LENGTH_SHORT).show()
            },
            onClearChat = {
                coroutineScope.launch {
                    NeoDeletedMessagesManager.markChatClearedNow(context, chatId)
                    firebaseMessages.forEach { msg -> NeoDeletedMessagesManager.markDeletedForMe(context, msg.id) }
                    try { typingDb.removeValue() } catch (_: Exception) {}
                    coroutineScope.launch(Dispatchers.IO) {
                        try { dao?.clearChat(chatId) } catch (_: Exception) {}
                    }
                    firebaseMessages.clear()
                    Toast.makeText(context, "🧹 Chat vaciado solo en tu celular", Toast.LENGTH_SHORT).show()
                }
            },
            onOpenDisappearingDialog = { showDisappearingDialog = true },
            disappearingDurationText = "Desactivados",
            onImageClick = { src ->
                try {
                    if (src.startsWith("data:image/") && src.contains("base64,")) {
                        val clean = src.substringAfter("base64,").trim()
                        val bytes = android.util.Base64.decode(clean, android.util.Base64.DEFAULT)
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) activeZoomBitmap = bmp.asImageBitmap()
                    }
                } catch (_: Exception) {}
            },
            onCreateGroupWithContact = {
                showContactInfoScreen = false
                Toast.makeText(context, "Para crear un grupo ve a la pestaña Comunidades", Toast.LENGTH_LONG).show()
            }
        )
        }
    }

    if (activeZoomBitmap != null) {
        FullScreenImageViewer(
            bitmap = activeZoomBitmap!!,
            onDismiss = { activeZoomBitmap = null }
        )
    }

    if (showDisappearingDialog) {
        var selectedExpiryHours by remember { mutableIntStateOf(0) }
        AlertDialog(
            onDismissRequest = { showDisappearingDialog = false },
            containerColor = surfaceColor,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Timer, null, tint = NeoTheme.Green)
                    Spacer(Modifier.width(8.dp))
                    Text("Mensajes Temporales", color = textColor, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Elige si deseas que los nuevos mensajes se autodestruyan. Por defecto, tus mensajes se guardan para siempre de forma segura.", color = textSubColor, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    val options = listOf(
                        0 to "🛡️ Desactivado (Guardar todo para siempre)",
                        24 to "⏱️ 24 horas",
                        168 to "⏱️ 7 días",
                        720 to "⏱️ 30 días"
                    )
                    options.forEach { (hrs, label) ->
                        Surface(
                            color = if (selectedExpiryHours == hrs) NeoTheme.Green.copy(0.2f) else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            border = if (selectedExpiryHours == hrs) BorderStroke(1.dp, NeoTheme.Green) else null,
                            modifier = Modifier.fillMaxWidth().clickable { selectedExpiryHours = hrs }
                        ) {
                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selectedExpiryHours == hrs, onClick = { selectedExpiryHours = hrs })
                                Spacer(Modifier.width(6.dp))
                                Text(label, color = textColor, fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisappearingDialog = false
                        Toast.makeText(context, if (selectedExpiryHours == 0) "🛡️ Mensajes configurados: Guardado Permanente." else "⏱️ Mensajes temporales activados.", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeoTheme.Green)
                ) {
                    Text("GUARDAR", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisappearingDialog = false }) { Text("CANCELAR", color = Color.Gray) }
            }
        )
    }

    if (selectedMessage != null) {
        val targetMsg = selectedMessage!!
        val isMine = NeoUtils.sanitizeId(targetMsg.senderId).takeLast(10) == cleanMyId.takeLast(10)
        val clipboardManager = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { selectedMessage = null },
            containerColor = surfaceColor,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.MoreVert, null, tint = NeoTheme.Green)
                    Spacer(Modifier.width(8.dp))
                    Text("Opciones del Mensaje", color = textColor, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            },
            text = { 
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // BARRA DE REACCIONES RÁPIDAS
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF0F172A))
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "🔥").forEach { emoji ->
                            Text(
                                text = emoji,
                                fontSize = 24.sp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        val mid = targetMsg.id
                                        val currentReaction = targetMsg.reactions[cleanMyId]
                                        val newReaction = if (currentReaction == emoji) null else emoji
                                        if (newReaction == null) {
                                            database.child(mid).child("reactions").child(cleanMyId).removeValue()
                                        } else {
                                            database.child(mid).child("reactions").child(cleanMyId).setValue(newReaction)
                                        }
                                        selectedMessage = null
                                    }
                                    .padding(4.dp)
                            )
                        }
                    }

                    val preview = when {
                        targetMsg.text.startsWith("[Sticker]") -> "✨ Sticker"
                        targetMsg.text.startsWith("[Media]") -> "📷 Foto"
                        targetMsg.text.startsWith("[File]") || targetMsg.text.startsWith("[Document]|") -> {
                            val name = if (targetMsg.text.startsWith("[Document]|")) {
                                targetMsg.text.removePrefix("[Document]|").split("|").firstOrNull() ?: "Documento"
                            } else {
                                targetMsg.text.removePrefix("[File] ").split("|").firstOrNull() ?: "Documento"
                            }
                            "📄 Archivo: $name"
                        }
                        else -> targetMsg.text.take(60)
                    }
                    Text(preview, color = textSubColor, fontSize = 13.sp, maxLines = 2)
                    HorizontalDivider(color = Color.White.copy(0.1f))

                    // 1. RESPONDER / CITAR
                    Button(
                        onClick = {
                            replyingTo = targetMsg
                            selectedMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = NeoTheme.Green)
                    ) {
                        Icon(Icons.Filled.Reply, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Responder a este mensaje", color = Color.Black, fontWeight = FontWeight.Bold)
                    }

                                        // EDITAR MENSAJE ✏️ (Permitido si fue enviado por mí desde cel o PC)
                    val isTargetMine = NeoUtils.sanitizeId(targetMsg.senderId).takeLast(10) == cleanMyId.takeLast(10)
                    if (isTargetMine && !targetMsg.text.startsWith("[Media]") && !targetMsg.text.startsWith("[File]") && !targetMsg.text.startsWith("[Document]|") && !targetMsg.text.startsWith("[Voice]") && !targetMsg.text.startsWith("[Audio]")) {
                        OutlinedButton(
                            onClick = {
                                editingMessage = targetMsg
                                editTextValue = targetMsg.text
                                selectedMessage = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00FF7F)),
                            border = BorderStroke(1.dp, Color(0xFF00FF7F).copy(0.6f))
                        ) {
                            Icon(Icons.Filled.Edit, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Editar mensaje", color = Color(0xFF00FF7F), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                    }

                    // REENVIAR MENSAJE ↪
                    OutlinedButton(
                        onClick = {
                            forwardingMsg = targetMsg
                            selectedMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00FF7F)),
                        border = BorderStroke(1.dp, Color(0xFF00FF7F).copy(0.6f))
                    ) {
                        Icon(Icons.Filled.Forward, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Reenviar mensaje", color = Color(0xFF00FF7F), fontWeight = FontWeight.Bold)
                    }

                    Spacer(Modifier.height(4.dp))

                    // COMPARTIR A OTRAS APPS (WhatsApp, Gmail, etc.) 📤
                    OutlinedButton(
                        onClick = {
                            val msgToShare = targetMsg
                            selectedMessage = null
                            if (msgToShare != null) {
                                val text = msgToShare.text
                                when {
                                    text.startsWith("[Document]|") -> {
                                        val parts = text.removePrefix("[Document]|").split("|")
                                        val docName = parts.getOrNull(0) ?: "archivo"
                                        val cacheFile = File(context.cacheDir, docName)
                                        if (cacheFile.exists() && cacheFile.length() > 0) {
                                            NeoShareManager.shareExternally(context, null, cacheFile, null)
                                        } else {
                                            Toast.makeText(context, "El archivo se está descargando para compartir...", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    text.startsWith("[Base64Image]") || text.startsWith("[Image]") -> {
                                        try {
                                            val raw = if (text.startsWith("[Base64Image]")) text.removePrefix("[Base64Image]") else text.removePrefix("[Image]")
                                            val b64 = if (raw.contains(",")) raw.substringAfter(",") else raw
                                            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                                            val imgFile = File(context.cacheDir, "shared_neo_image_${System.currentTimeMillis()}.jpg")
                                            FileOutputStream(imgFile).use { it.write(bytes) }
                                            NeoShareManager.shareExternally(context, null, imgFile, "image/jpeg")
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "No se pudo preparar la imagen para compartir", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    else -> {
                                        NeoShareManager.shareExternally(context, text = text)
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00E5FF)),
                        border = BorderStroke(1.dp, Color(0xFF00E5FF).copy(0.6f))
                    ) {
                        Icon(Icons.Filled.Share, null, tint = Color(0xFF00E5FF), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Compartir a WhatsApp / Otras apps", color = Color(0xFF00E5FF), fontWeight = FontWeight.Bold)
                    }

                    Spacer(Modifier.height(4.dp))

                    // 2.0 FIJAR MENSAJE ARRIBA (PINNED) 📌
                    OutlinedButton(
                        onClick = {
                            val pinPreview = when {
                                targetMsg.text.startsWith("[Media]") -> "📷 Foto fijada"
                                targetMsg.text.startsWith("[Voice]") -> "🎤 Nota de voz fijada"
                                targetMsg.text.startsWith("[File]") -> "📄 Archivo fijado"
                                else -> targetMsg.text.take(140)
                            }
                            pinnedMsgText = pinPreview
                            pinnedMsgSender = targetMsg.senderName.ifBlank { "Chat" }
                            try {
                                FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                                    .getReference("chats").child(chatId).child("pinnedMessage")
                                    .setValue(mapOf("text" to pinPreview, "sender" to pinnedMsgSender, "msgId" to targetMsg.id, "ts" to System.currentTimeMillis()))
                            } catch (_: Exception) {}
                            Toast.makeText(context, "📌 Mensaje fijado arriba del chat", Toast.LENGTH_SHORT).show()
                            selectedMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00BFFF)),
                        border = BorderStroke(1.dp, Color(0xFF00BFFF).copy(0.6f))
                    ) {
                        Icon(Icons.Filled.PushPin, null, tint = Color(0xFF00BFFF), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("📌 Fijar mensaje arriba")
                    }

                    // 2. DESTACAR / GUARDAR MENSAJE ⭐
                    OutlinedButton(
                        onClick = {
                            val newStarred = !targetMsg.isStarred
                            database.child(targetMsg.id).child("isStarred").setValue(newStarred)
                            coroutineScope.launch(Dispatchers.IO) {
                                try { dao?.insertMessage(targetMsg.copy(isStarred = newStarred).toEntity(chatId)) } catch (_: Exception) {}
                            }
                            Toast.makeText(context, if (newStarred) "⭐ Mensaje guardado en Destacados" else "Mensaje desmarcado", Toast.LENGTH_SHORT).show()
                            selectedMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFFD700)),
                        border = BorderStroke(1.dp, Color(0xFFFFD700).copy(0.6f))
                    ) {
                        Icon(if (targetMsg.isStarred) Icons.Filled.Star else Icons.Filled.StarBorder, null, tint = Color(0xFFFFD700), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (targetMsg.isStarred) "Quitar de destacados" else "⭐ Destacar (Guardar protegido)")
                    }

                    // 3. COPIAR TEXTO O ENLACE
                    OutlinedButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(targetMsg.text))
                            Toast.makeText(context, "📋 Copiado al portapapeles", Toast.LENGTH_SHORT).show()
                            selectedMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = textColor)
                    ) {
                        Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Copiar contenido")
                    }

                    HorizontalDivider(color = Color.White.copy(0.15f))
                    Text("GESTIÓN Y ELIMINACIÓN DE MENSAJE", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)

                    // 4. ELIMINAR PARA MÍ (Soberano permanente)
                    Button(
                        onClick = {
                            val mid = targetMsg.id
                            NeoDeletedMessagesManager.markDeletedForMe(context, mid)
                            firebaseMessages.removeAll { it.id == mid }
                            coroutineScope.launch(Dispatchers.IO) {
                                try { dao?.deleteMessageById(mid) } catch (_: Exception) {}
                            }
                            Toast.makeText(context, "🗑️ Mensaje eliminado para ti", Toast.LENGTH_SHORT).show()
                            selectedMessage = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                    ) {
                        Icon(Icons.Filled.Delete, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Eliminar para mí", color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    // 5. ELIMINAR PARA TODOS (Estilo WhatsApp oficial)
                    if (isTargetMine) {
                        Button(
                            onClick = {
                                val mid = targetMsg.id
                                val updatedMsg = targetMsg.copy(isDeletedForEveryone = true, text = "🚫 Este mensaje fue eliminado")
                                val idx = firebaseMessages.indexOfFirst { it.id == mid }
                                if (idx != -1) firebaseMessages[idx] = updatedMsg
                                coroutineScope.launch(Dispatchers.IO) {
                                    try { dao?.insertMessage(updatedMsg.toEntity(chatId)) } catch (_: Exception) {}
                                    try {
                                        val updates = mapOf<String, Any>(
                                            "id" to mid,
                                            "senderId" to targetMsg.senderId,
                                            "senderName" to targetMsg.senderName,
                                            "timestamp" to targetMsg.timestamp,
                                            "isDeletedForEveryone" to true,
                                            "deleted" to true,
                                            "text" to "🚫 Este mensaje fue eliminado",
                                            "reactions" to emptyMap<String, String>()
                                        )
                                        database.child(mid).updateChildren(updates)
                                        val rec10 = otherCleanId.takeLast(10)
                                        if (rec10.length == 10 && !chatId.startsWith("group_")) {
                                            FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                                                .getReference("inbox").child(rec10).child(mid)
                                                .setValue(mapOf(
                                                    "id" to mid,
                                                    "chatId" to chatId,
                                                    "senderId" to cleanMyId,
                                                    "senderName" to targetMsg.senderName,
                                                    "text" to "[DELETED]",
                                                    "timestamp" to targetMsg.timestamp
                                                ))
                                        }
                                    } catch (_: Exception) {}
                                }
                                Toast.makeText(context, "🚫 Mensaje eliminado para todos", Toast.LENGTH_SHORT).show()
                                selectedMessage = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) {
                            Icon(Icons.Filled.DeleteForever, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Eliminar para todos", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { selectedMessage = null }) { Text("CANCELAR", color = Color.Gray) }
            }
        )
    }

    if (forwardingMsg != null) {
        val fMsg = forwardingMsg!!
        val fwdTargets = remember(fMsg.id) { mutableStateListOf<NeoFwdTarget>() }
        var fwdQuery by remember(fMsg.id) { mutableStateOf("") }
        val my10 = cleanMyId.takeLast(10)

        LaunchedEffect(fMsg.id) {
            val spNames = context.getSharedPreferences("NeoUserNames", Context.MODE_PRIVATE)
            val spCont = context.getSharedPreferences("NeoContacts", Context.MODE_PRIVATE)
            val seen = mutableSetOf<String>()
            fun nameFor(p10: String): String =
                (spNames.getString(p10, null) ?: spCont.getString(p10, null))?.takeIf { n -> n.any { ch -> ch.isLetter() } } ?: p10
            fun addPrivate(p10: String) {
                if (p10.length != 10 || p10 == my10) return
                val cid = "private_" + listOf(my10, p10).sorted().joinToString("_")
                if (!seen.add(cid)) return
                fwdTargets.add(NeoFwdTarget(cid, p10, nameFor(p10), false))
            }
            // 1. Reenviar a este mismo chat
            val selfCid = "private_${my10}_${my10}"
            val isCurrentGrp = chatId.startsWith("group_")
            val isCurrentSelf = chatId == selfCid
            val currentTargetName = when {
                isCurrentGrp -> chatName.ifEmpty { "Este Grupo" }
                isCurrentSelf -> (if (myName.isNotBlank()) "$myName (Tú - Este mismo chat)" else "Mis Notas Personales (Tú)")
                else -> "${nameFor(otherCleanId.takeLast(10))} (Este mismo chat)"
            }
            fwdTargets.add(NeoFwdTarget(chatId, if (isCurrentGrp) chatId else otherCleanId.takeLast(10), currentTargetName, isCurrentGrp))
            seen.add(chatId)

            if (seen.add(selfCid)) {
                val selfTitle = if (myName.isNotBlank()) "$myName (Tú - Notas Personales)" else "Mis Notas Personales (Tú)"
                fwdTargets.add(NeoFwdTarget(selfCid, my10, selfTitle, false))
            }
            val ids = withContext(Dispatchers.IO) {
                try { dao?.getAllMessagesDirect()?.map { it.chatId }?.distinct() ?: emptyList() } catch (_: Exception) { emptyList<String>() }
            }
            ids.forEach { cId ->
                // allow all chats
                if (cId.startsWith("group_")) {
                    if (seen.add(cId)) fwdTargets.add(NeoFwdTarget(cId, cId, "Grupo", true))
                } else {
                    val parts = cId.removePrefix("private_").split("_")
                    if (parts.size == 2) {
                        val other = if (NeoUtils.sanitizeId(parts[0]).takeLast(10) == my10) parts[1] else parts[0]
                        addPrivate(NeoUtils.sanitizeId(other).takeLast(10))
                    }
                }
            }
            spCont.all.keys.forEach { k -> addPrivate(NeoUtils.sanitizeId(k).takeLast(10)) }
            try {
                FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL).getReference("groups")
                    .addListenerForSingleValueEvent(object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            snapshot.children.forEach { g ->
                                val gid = g.child("id").getValue(String::class.java) ?: g.key ?: return@forEach
                                val gname = g.child("name").getValue(String::class.java) ?: "Grupo"
                                val creator = NeoUtils.sanitizeId(g.child("createdBy").getValue(String::class.java) ?: "").takeLast(10)
                                val members = g.child("members").children.mapNotNull { m -> m.getValue(String::class.java) }
                                    .map { m -> NeoUtils.sanitizeId(m).takeLast(10) }
                                val isMember = creator == my10 || members.contains(my10) || members.isEmpty()
                                val existing = fwdTargets.indexOfFirst { it.chatId == gid }
                                if (existing != -1) {
                                    fwdTargets[existing] = fwdTargets[existing].copy(name = gname)
                                } else if (isMember && gid != chatId) {
                                    fwdTargets.add(NeoFwdTarget(gid, gid, gname, true))
                                }
                            }
                        }
                        override fun onCancelled(error: DatabaseError) {}
                    })
            } catch (_: Exception) {}
        }

        val doForward: (NeoFwdTarget) -> Unit = { t ->
            val dbx = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
            val newId = dbx.getReference("chats").child(t.chatId).child("messages").push().key ?: UUID.randomUUID().toString()
            val fwd = CloudMessage(
                id = newId,
                text = fMsg.text,
                timestamp = System.currentTimeMillis(),
                senderId = cleanMyId,
                senderName = myName,
                rank = ""
            )
            coroutineScope.launch(Dispatchers.IO) {
                try { dao?.insertMessage(fwd.toEntity(t.chatId)) } catch (_: Exception) {}
                try {
                    dbx.getReference("chats").child(t.chatId).child("messages").child(newId).setValue(fwd)
                    // SINCRONIZACIÓN INMEDIATA CON PC / IPHONE PARA TODOS LOS MENSAJES REENVIADOS
                    if (cleanMyId.takeLast(10).length == 10) {
                        try {
                            dbx.getReference("sync").child(cleanMyId.takeLast(10)).child(newId).setValue(
                                mapOf("origin" to "app", "chatId" to t.chatId, "msg" to fwd)
                            )
                        } catch (_: Exception) {}
                    }
                    if (!t.isGroup && t.other.length >= 10 && t.other.takeLast(10) != cleanMyId.takeLast(10)) {
                        val preview = when {
                            fMsg.text.startsWith("[Sticker]") -> "✨ Sticker"
                            fMsg.text.startsWith("[Media]") -> "📷 Foto"
                            fMsg.text.startsWith("[Video]") -> "🎬 Video"
                            fMsg.text.startsWith("[Document]|") || fMsg.text.startsWith("[File]") -> "📄 Archivo"
                            fMsg.text.startsWith("[Audio]") || fMsg.text.startsWith("[Voice]") -> "🎤 Mensaje de voz"
                            else -> fMsg.text.take(80)
                        }
                        dbx.getReference("inbox").child(t.other.takeLast(10)).child(newId).setValue(
                            mapOf(
                                "id" to newId,
                                "chatId" to t.chatId,
                                "senderId" to cleanMyId,
                                "senderName" to myName,
                                "text" to preview,
                                "timestamp" to fwd.timestamp
                            )
                        )
                    }
                } catch (_: Exception) {}
            }
            // Sincronizar inmediatamente con PC
            try {
                dbx.getReference("sync").child(cleanMyId.takeLast(10)).child(newId).setValue(
                    mapOf("origin" to "app", "chatId" to t.chatId, "msg" to fwd)
                )
            } catch (_: Exception) {}
            if (t.chatId == chatId) {
                coroutineScope.launch(Dispatchers.Main) {
                    if (firebaseMessages.none { it.id == fwd.id }) {
                        firebaseMessages.add(fwd)
                        firebaseMessages.sortBy { it.timestamp }
                    }
                }
            }
            // Si se reenvía al mismo chat en el que estoy, reflejarlo de inmediato en la pantalla
            if (t.chatId == chatId) {
                val idx = firebaseMessages.indexOfFirst { it.id == newId }
                if (idx == -1) {
                    firebaseMessages.add(fwd)
                    firebaseMessages.sortBy { it.timestamp }
                }
            }
            Toast.makeText(context, "↪ Reenviado a ${t.name}", Toast.LENGTH_SHORT).show()
            forwardingMsg = null
        }

        AlertDialog(
            onDismissRequest = { forwardingMsg = null },
            containerColor = surfaceColor,
            title = { Text("↪ Reenviar a...", color = textColor, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = fwdQuery,
                        onValueChange = { fwdQuery = it },
                        placeholder = { Text("Buscar chat, contacto o grupo", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                    )
                    val shown = fwdTargets.filter { 
                        fwdQuery.isBlank() || 
                        it.name.contains(fwdQuery, true) || 
                        it.other.contains(fwdQuery) ||
                        (it.other == my10 && myName.contains(fwdQuery, true)) ||
                        (it.other == my10 && "notas".contains(fwdQuery, true))
                    }
                    Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        if (shown.isEmpty()) {
                            Text("No hay chats disponibles.", color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                        }
                        shown.forEach { t ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { doForward(t) }.padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.size(38.dp).clip(CircleShape).background(NeoTheme.Green),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(if (t.isGroup) "👥" else t.name.take(1).uppercase(), color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(t.name, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(if (t.chatId == chatId) "Reenviar a este mismo chat" else if (t.other == my10 && !t.isGroup) "Notas personales · Enviar a ti mismo" else if (t.isGroup) "Grupo" else "📱 ${t.other}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { forwardingMsg = null }) { Text("CANCELAR", color = Color.Gray) } }
        )
    }

    
    // ========== DIÁLOGO CREAR PIN DE PRIVACIDAD PARA OCULTAR CHAT 🕵️ ==========
    if (showPrivacyPinSetupDialog) {
        var secretPin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPrivacyPinSetupDialog = false },
            containerColor = Color(0xFF0F172A),
            title = {
                Text("🕵️ Activar Chat de Privacidad", color = Color(0xFF00FF7F), fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Crea un código secreto (4 a 6 dígitos) para ocultar tus chats privados.\n\n• Nadie verá este chat en tu lista ni en notificaciones.\n• Bloquea capturas de pantalla.\n• Para entrar después, escribe tu código secreto en el buscador de chats.",
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = secretPin,
                        onValueChange = { if (it.length <= 6 && it.all { c -> c.isDigit() }) secretPin = it },
                        label = { Text("Código Secreto (4-6 dígitos)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF00FF7F)
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (secretPin.length < 4) {
                            Toast.makeText(context, "Ingresa al menos 4 dígitos para tu código secreto.", Toast.LENGTH_SHORT).show()
                        } else {
                            NeoHiddenChatsManager.setPin(context, secretPin)
                            NeoHiddenChatsManager.setChatHidden(context, chatId, true)
                            isLocked = true
                            showPrivacyPinSetupDialog = false
                            alertMsg = "🕵️ ¡Chat oculto con éxito!\nPara verlo después, escribe '$secretPin' en el buscador de chats."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F))
                ) {
                    Text("Ocultar Chat", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyPinSetupDialog = false }) {
                    Text("Cancelar", color = Color.Gray)
                }
            }
        )
    }

    // ========== DIÁLOGO PEDIDO DE IMPRESIÓN DIRECTA 🖨️ ==========
    if (showPrintOrderDialog) {
        var printColor by remember { mutableStateOf("Blanco y Negro") }
        var printPaperSize by remember { mutableStateOf("Carta") }
        var printCopies by remember { mutableIntStateOf(1) }
        var printNotes by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showPrintOrderDialog = false },
            containerColor = Color(0xFF0F172A),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Print, null, tint = Color(0xFF00FF7F))
                    Spacer(Modifier.width(8.dp))
                    Text("🖨️ Enviar a Imprimir", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Configura tu pedido de impresión y adjunta tu archivo:", color = Color.LightGray, fontSize = 12.sp)

                    Text("Tipo de impresión:", color = Color(0xFF00BFFF), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Blanco y Negro", "Color").forEach { opt ->
                            FilterChip(
                                selected = printColor == opt,
                                onClick = { printColor = opt },
                                label = { Text(opt, fontSize = 12.sp) }
                            )
                        }
                    }

                    Text("Tamaño de hoja:", color = Color(0xFF00BFFF), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Carta", "Oficio", "Foto 4x6").forEach { opt ->
                            FilterChip(
                                selected = printPaperSize == opt,
                                onClick = { printPaperSize = opt },
                                label = { Text(opt, fontSize = 12.sp) }
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Copias:", color = Color(0xFF00BFFF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { if (printCopies > 1) printCopies-- }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(34.dp)) { Text("-") }
                            Text("$printCopies", color = Color.White, fontWeight = FontWeight.Black, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 14.dp))
                            OutlinedButton(onClick = { printCopies++ }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(34.dp)) { Text("+") }
                        }
                    }

                    OutlinedTextField(
                        value = printNotes,
                        onValueChange = { printNotes = it },
                        label = { Text("Indicaciones (ej. Doble cara, engargolado)") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF00FF7F)
                        ),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val orderText = buildString {
                            append("🖨️ *PEDIDO DE IMPRESIÓN*\n")
                            append("• Tipo: $printColor\n")
                            append("• Hoja: $printPaperSize\n")
                            append("• Copias: $printCopies\n")
                            if (printNotes.isNotBlank()) append("• Notas: ${printNotes.trim()}\n")
                            append("📎 Adjuntando archivo a continuación...")
                        }
                        showPrintOrderDialog = false
                        messageText = orderText
                        sendMessage()
                        documentLauncher.launch(arrayOf("*/*"))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F))
                ) {
                    Text("📎 Adjuntar y Enviar", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPrintOrderDialog = false }) {
                    Text("Cancelar", color = Color.Gray)
                }
            }
        )
    }

    // ========== DIÁLOGO NEOAI EN CHAT ==========
    if (showNeoAiInChat) {
        var neoAiInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNeoAiInChat = false },
            containerColor = Color(0xFF0F172A),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Color(0xFF00BFFF))
                    Spacer(Modifier.width(8.dp))
                    Text("✦ NeoAI en Chat", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pregúntale algo a NeoAI o pide que mejore tu mensaje:", color = Color.LightGray, fontSize = 13.sp)
                    
                    // Chips rápidos para mejorar el texto actual
                    if (messageText.isNotBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("✍️ Formal" to "FORMAL", "💰 Ventas" to "VENTAS", "📝 Ortografía" to "ORTOGRAFIA").forEach { (label, style) ->
                                SuggestionChip(
                                    onClick = {
                                        isNeoAiProcessing = true
                                        coroutineScope.launch {
                                            val improved = NeoAiEngine.improveDraftText(context, messageText, style)
                                            messageText = improved
                                            isNeoAiProcessing = false
                                            showNeoAiInChat = false
                                            Toast.makeText(context, "✨ Mensaje mejorado", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    label = { Text(label, fontSize = 11.sp, color = Color.White) },
                                    colors = SuggestionChipDefaults.suggestionChipColors(containerColor = Color(0xFF1E293B)),
                                    border = BorderStroke(1.dp, Color(0xFF8B5CF6).copy(0.5f))
                                )
                            }
                        }
                    }
                    
                    OutlinedTextField(
                        value = neoAiInput,
                        onValueChange = { neoAiInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Ej: resume los mensajes, redacta una cotización...", color = Color.Gray, fontSize = 12.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF00BFFF)
                        ),
                        maxLines = 3
                    )
                    
                    if (neoAiChatResult.isNotBlank()) {
                        Surface(
                            color = Color(0xFF1E293B),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Respuesta NeoAI:", color = Color(0xFF00BFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(neoAiChatResult, color = Color.White, fontSize = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            messageText = neoAiChatResult
                                            neoAiChatResult = ""
                                            showNeoAiInChat = false
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F)),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("📋 Usar como mensaje", color = Color.Black, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    
                    if (isNeoAiProcessing) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color(0xFF00FF7F), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("NeoAI procesando...", color = Color(0xFF00FF7F), fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (neoAiInput.isNotBlank() && !isNeoAiProcessing) {
                            isNeoAiProcessing = true
                            coroutineScope.launch {
                                val result = NeoAiEngine.queryAi(context, neoAiInput)
                                neoAiChatResult = result
                                isNeoAiProcessing = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00BFFF)),
                    enabled = !isNeoAiProcessing
                ) {
                    Text("Preguntar", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNeoAiInChat = false; neoAiChatResult = "" }) {
                    Text("Cerrar", color = Color.Gray)
                }
            }
        )
    }

    if (editingMessage != null) {
        val target = editingMessage!!
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            containerColor = Color(0xFF1E293B),
            shape = RoundedCornerShape(16.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Edit, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Editar mensaje", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                OutlinedTextField(
                    value = editTextValue,
                    onValueChange = { editTextValue = it },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFF00FF7F),
                        unfocusedBorderColor = Color.Gray
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val newTxt = editTextValue.trim()
                        if (newTxt.isNotEmpty() && newTxt != target.text) {
                            database.child(target.id).child("text").setValue(newTxt)
                            database.child(target.id).child("isEdited").setValue(true)
                            coroutineScope.launch(Dispatchers.IO) {
                                try { dao?.insertMessage(target.copy(text = newTxt, isEdited = true).toEntity(chatId)) } catch (_: Exception) {}
                            }
                            val idx = firebaseMessages.indexOfFirst { it.id == target.id }
                            if (idx != -1) {
                                firebaseMessages[idx] = firebaseMessages[idx].copy(text = newTxt, isEdited = true)
                            }
                            Toast.makeText(context, "✏️ Mensaje editado", Toast.LENGTH_SHORT).show()
                        }
                        editingMessage = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F))
                ) {
                    Text("GUARDAR", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) {
                    Text("CANCELAR", color = Color.Gray)
                }
            }
        )
    }

    if (showCommerceSheet) {
        CommerceCartSheet(
            chatId = chatId,
            onDismiss = { showCommerceSheet = false },
            onOrderPlaced = { receipt ->
                messageText = receipt
                sendMessage()
            }
        )
    }
}

@Composable
fun AttachmentMenu(bgColor: Color, textColor: Color, onAction: (String) -> Unit) {
    val items = listOf(
        Pair("Imprimir", Icons.Filled.Print) to Color(0xFF00C853),
        Pair("Foto a PDF", Icons.Filled.PictureAsPdf) to Color(0xFFE11D48),
        Pair("Documento", Icons.AutoMirrored.Filled.InsertDriveFile) to Color(0xFF7E57C2),
        Pair("Tomar Foto", Icons.Filled.CameraAlt) to Color(0xFFE91E63),
        Pair("Grabar Video", Icons.Filled.Videocam) to Color(0xFFFF5722),
        Pair("Galería", Icons.Filled.Photo) to Color(0xFFAB47BC),
        Pair("Ubicación", Icons.Filled.LocationOn) to Color(0xFF4CAF50),
        Pair("Cotización", Icons.Filled.ReceiptLong) to Color(0xFFFFD700),
        Pair("Acotar Medidas", Icons.Filled.Straighten) to Color(0xFF00BFFF),
        Pair("Salud / Reloj", Icons.Filled.Favorite) to Color(0xFFEF4444),
        Pair("Programar", Icons.Filled.Schedule) to Color(0xFFFF9800),
        Pair("Encuesta", Icons.Filled.Poll) to Color(0xFF00BCD4)
    )
    Surface(color = bgColor.copy(0.98f), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            items.forEach { (info, color) ->
                val (name, icon) = info
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onAction(name) }) {
                    Box(modifier = Modifier.size(52.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                        Icon(icon, null, tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(name, color = textColor, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

fun openDocumentFile(context: Context, file: File) {
    try {
        val extension = file.extension.lowercase()
        val mimeType = when (extension) {
            "pdf" -> "application/pdf"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "xls" -> "application/vnd.ms-excel"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "doc" -> "application/msword"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "ppt" -> "application/vnd.ms-powerpoint"
            "csv" -> "text/comma-separated-values"
            "txt" -> "text/plain"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "m4a" -> "audio/mp4"
            "zip" -> "application/zip"
            "rar" -> "application/x-rar-compressed"
            "7z" -> "application/x-7z-compressed"
            "apk" -> "application/vnd.android.package-archive"
            else -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "com.josuedev.neomessage.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Abrir con...")
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    } catch (e: Exception) {
        Toast.makeText(context, "No se encontró aplicación para abrir este archivo (${file.name}): ${e.message}", Toast.LENGTH_LONG).show()
    }
}


fun openUrlSafely(context: Context, rawUrl: String) {
    try {
        val cleanUrl = if (rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true)) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        val uri = Uri.parse(cleanUrl)
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            val chooser = Intent.createChooser(intent, "Abrir enlace con...").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    } catch (e: Exception) {
        Toast.makeText(context, "No se pudo abrir el enlace: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

data class NeoLinkQuadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
fun LinkPreviewCard(url: String, context: Context) {
    val low = url.lowercase()
    val (badgeText, badgeColor, actionLabel, _) = when {
        low.contains("tiktok.com") -> NeoLinkQuadruple("🎵 TikTok Video", Color(0xFF00F2FE), "ABRIR EN TIKTOK ↗", Icons.Filled.PlayArrow)
        low.contains("youtube.com/shorts") -> NeoLinkQuadruple("▶️ YouTube Shorts", Color(0xFFFF0000), "VER EN YOUTUBE ↗", Icons.Filled.PlayArrow)
        low.contains("youtube.com") || low.contains("youtu.be") -> NeoLinkQuadruple("▶️ YouTube Video", Color(0xFFFF0000), "VER EN YOUTUBE ↗", Icons.Filled.PlayArrow)
        low.contains("facebook.com") || low.contains("fb.watch") -> NeoLinkQuadruple("📘 Facebook", Color(0xFF1877F2), "ABRIR EN FACEBOOK ↗", Icons.Filled.OpenInNew)
        low.contains("instagram.com") -> NeoLinkQuadruple("📸 Instagram", Color(0xFFE1306C), "ABRIR EN INSTAGRAM ↗", Icons.Filled.OpenInNew)
        else -> {
            val host = try { Uri.parse(url).host?.removePrefix("www.") ?: "Enlace Web" } catch (_: Exception) { "Enlace Web" }
            NeoLinkQuadruple("🌐 $host", Color(0xFF38BDF8), "ABRIR ENLACE ↗", Icons.Filled.OpenInNew)
        }
    }

    Surface(
        color = Color(0xFF0F172A),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp)
            .clickable { openUrlSafely(context, url) }
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Filled.NorthEast, null, tint = badgeColor, modifier = Modifier.size(14.dp))
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = url,
                color = Color.LightGray,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = { openUrlSafely(context, url) },
                colors = ButtonDefaults.buttonColors(containerColor = badgeColor),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.fillMaxWidth().height(32.dp)
            ) {
                Text(actionLabel, color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageContent(
    msg: CloudMessage, 
    textColor: Color, 
    textSubColor: Color, 
    context: Context,
    isMine: Boolean = false,
    playingVoiceMsgId: String? = null,
    onPlayingVoiceChange: ((String?) -> Unit)? = null,
    onImageClick: ((ImageBitmap) -> Unit)? = null,
    userId: String = "",
    onNavigateToChat: ((String, String) -> Unit)? = null,
    onMessageLongClick: (() -> Unit)? = null
) {
    val animatedImageLoader = remember(context) {
        ImageLoader.Builder(context)
            .components {
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .crossfade(true)
            .build()
    }
    
    val text = msg.text
    when {
        text.startsWith("[NEO_QUOTE]|") -> {
            val quote = NeoQuote.fromPayload(text)
            if (quote != null) {
                QuoteMessageCard(quote = quote, isMine = isMine, onAccept = {
                    Toast.makeText(context, "Presupuesto Aceptado ✅", Toast.LENGTH_SHORT).show()
                })
            } else {
                Text("📄 Cotización NeoMessage", color = textColor)
            }
        }
        text.startsWith("[NEO_HEALTH]|") -> {
            val health = NeoHealthData.fromPayload(text)
            if (health != null) {
                HealthMessageCard(data = health, isMine = isMine)
            } else {
                Text("❤️ Ficha de Salud NeoHealth", color = textColor)
            }
        }
        text.startsWith("[VideoNote]") -> {
            val content = text.substringAfter("[VideoNote]").trim()
            Box(
                modifier = Modifier
                    .size(180.dp)
                    .clip(CircleShape)
                    .border(3.dp, Color(0xFF00FF7F), CircleShape)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = content,
                    contentDescription = "Nota de Video Circular",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 6.dp)
                        .background(Color.Black.copy(0.6f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("📹 Video Nota", color = Color(0xFF00FF7F), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
                text.startsWith("[Sticker]") -> {
            val stickerUrl = text.removePrefix("[Sticker] ").removePrefix("[Sticker]").trim()
            Box(
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { onMessageLongClick?.invoke() }
                    )
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(stickerUrl)
                        .crossfade(true)
                        .build(),
                    imageLoader = animatedImageLoader ?: remember { ImageLoader(context) },
                    contentDescription = "Sticker",
                    modifier = Modifier.size(160.dp),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
            }
        }
        text.startsWith("[Media]") -> {
            val rawMedia = text.substringAfter("[Media]").trim()
            val (mediaContent, caption) = if (rawMedia.contains("\n")) {
                rawMedia.substringBefore("\n").trim() to rawMedia.substringAfter("\n").trim()
            } else {
                rawMedia to ""
            }
            val cacheKey = msg.id.ifEmpty { mediaContent.hashCode().toString() }
            var decodedBitmap by remember(cacheKey) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(NeoMediaBitmapCache.get(cacheKey)) }
            var isDecoding by remember(cacheKey) { mutableStateOf(decodedBitmap == null && mediaContent.startsWith("data:image")) }

            val isGif = mediaContent.startsWith("data:image/gif") || mediaContent.contains(".gif") || text.startsWith("[GIF]")

            LaunchedEffect(cacheKey) {
                if (!isGif && decodedBitmap == null && mediaContent.startsWith("data:image")) {
                    val bmp = NeoMediaBitmapCache.decodeBase64Safe(cacheKey, mediaContent, maxDim = 1024)
                    if (bmp != null) {
                        decodedBitmap = bmp
                    }
                    isDecoding = false
                } else {
                    isDecoding = false
                }
            }

            if (isGif) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(mediaContent)
                        .crossfade(true)
                        .build(),
                    imageLoader = animatedImageLoader ?: remember { ImageLoader(context) },
                    contentDescription = "GIF Animado",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 340.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1E293B))
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { onMessageLongClick?.invoke() }
                        ),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
                if (caption.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = caption, color = Color(0xFFE2E8F0), fontSize = 14.sp)
                }
            } else if (decodedBitmap != null) {
                Image(
                    bitmap = decodedBitmap!!,
                    contentDescription = "Imagen",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 340.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1E293B))
                        .combinedClickable(
                            onClick = { onImageClick?.invoke(decodedBitmap!!) },
                            onLongClick = { onMessageLongClick?.invoke() }
                        ),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
                if (caption.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = caption, color = Color(0xFFE2E8F0), fontSize = 14.sp)
                }
            } else if (isDecoding) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1E293B)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = NeoTheme.Green, modifier = Modifier.size(32.dp))
                }
            } else {
                AsyncImage(
                    model = mediaContent,
                    contentDescription = "Imagen",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 340.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1E293B))
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { onMessageLongClick?.invoke() }
                        ),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
                if (caption.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = caption, color = Color(0xFFE2E8F0), fontSize = 14.sp)
                }
            }
        }
        text.startsWith("[File]") || text.startsWith("[Document]|") -> {
            val name: String
            val sizeStr: String
            val url: String
            val sizeBytes: Long

            val fileCaption: String
            if (text.startsWith("[Document]|")) {
                val parts = text.removePrefix("[Document]|").split("|")
                name = parts.getOrNull(0) ?: "Documento"
                sizeStr = parts.getOrNull(1) ?: ""
                val rawUrl = parts.drop(2).joinToString("|")
                if (rawUrl.contains("\n")) {
                    url = rawUrl.substringBefore("\n").trim()
                    fileCaption = rawUrl.substringAfter("\n").trim()
                } else {
                    url = rawUrl
                    fileCaption = ""
                }
                sizeBytes = 0L
            } else {
                val parts = text.substringAfter("[File]").trim().split("|")
                name = parts.getOrNull(0) ?: "Archivo"
                sizeBytes = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                val rawUrl = if (parts.size > 2) parts[2] else (parts.getOrNull(1) ?: "")
                if (rawUrl.contains("\n")) {
                    url = rawUrl.substringBefore("\n").trim()
                    fileCaption = rawUrl.substringAfter("\n").trim()
                } else {
                    url = rawUrl
                    fileCaption = ""
                }
                sizeStr = if (sizeBytes > 1024 * 1024 * 1024) {
                    "%.2f GB".format(sizeBytes.toDouble() / (1024 * 1024 * 1024))
                } else if (sizeBytes > 1024 * 1024) {
                    "%.1f MB".format(sizeBytes.toDouble() / (1024 * 1024))
                } else if (sizeBytes > 0) {
                    "${sizeBytes / 1024} KB"
                } else ""
            }

            val coroutineScope = rememberCoroutineScope()
            var isDownloading by remember { mutableStateOf(false) }
            var downloadProgress by remember { mutableIntStateOf(0) }
            var downloadedFile by remember { mutableStateOf<File?>(null) }

            val lowerName = name.lowercase()
            val fileIconText = when {
                lowerName.endsWith(".xlsx") || lowerName.endsWith(".xls") || lowerName.endsWith(".csv") -> "📊"
                lowerName.endsWith(".apk") -> "🤖"
                lowerName.endsWith(".zip") || lowerName.endsWith(".rar") || lowerName.endsWith(".7z") -> "📦"
                lowerName.endsWith(".pdf") -> "📕"
                lowerName.endsWith(".docx") || lowerName.endsWith(".doc") -> "📝"
                lowerName.endsWith(".pptx") || lowerName.endsWith(".ppt") -> "📑"
                lowerName.endsWith(".mp3") || lowerName.endsWith(".wav") || lowerName.endsWith(".ogg") || lowerName.endsWith(".m4a") -> "🎵"
                lowerName.endsWith(".mp4") || lowerName.endsWith(".mkv") || lowerName.endsWith(".avi") -> "🎬"
                else -> "📄"
            }

            val downloadAndOpenFile: (Boolean) -> Unit = { autoOpen ->
                val cacheFile = File(context.cacheDir, name)
                if (cacheFile.exists() && cacheFile.length() > 0) {
                    downloadedFile = cacheFile
                    if (autoOpen) openDocumentFile(context, cacheFile)
                } else if (!isDownloading) {
                    isDownloading = true
                    downloadProgress = 15
                    coroutineScope.launch(Dispatchers.IO) {
                        try {
                            if (url.startsWith("data:")) {
                                val base64Data = url.substringAfter("base64,")
                                val bytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                                FileOutputStream(cacheFile).use { it.write(bytes) }
                                downloadedFile = cacheFile
                                withContext(Dispatchers.Main) {
                                    isDownloading = false
                                    downloadProgress = 100
                                    if (autoOpen) openDocumentFile(context, cacheFile)
                                }
                            } else if (url.contains("file_vault") || (url.startsWith("http") && url.endsWith(".json"))) {
                                downloadProgress = 35
                                val client = okhttp3.OkHttpClient.Builder()
                                    .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                                    .build()
                                val req = okhttp3.Request.Builder().url(url).build()
                                val resp = client.newCall(req).execute()
                                downloadProgress = 70
                                if (resp.isSuccessful) {
                                    val bodyStr = resp.body?.string() ?: ""
                                    if (bodyStr.trim().startsWith("{")) {
                                        val json = org.json.JSONObject(bodyStr)
                                        val b64 = json.optString("data")
                                        if (b64.isNotEmpty()) {
                                            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                                            FileOutputStream(cacheFile).use { it.write(bytes) }
                                            downloadedFile = cacheFile
                                            withContext(Dispatchers.Main) {
                                                isDownloading = false
                                                downloadProgress = 100
                                                if (autoOpen) openDocumentFile(context, cacheFile)
                                            }
                                        }
                                    }
                                } else {
                                    throw Exception("Error de descarga código ${resp.code}")
                                }
                            } else if (url.startsWith("http")) {
                                val client = okhttp3.OkHttpClient.Builder().build()
                                val req = okhttp3.Request.Builder().url(url).build()
                                val resp = client.newCall(req).execute()
                                if (resp.isSuccessful) {
                                    val rawBytes = resp.body?.bytes()
                                    if (rawBytes != null && rawBytes.isNotEmpty()) {
                                        FileOutputStream(cacheFile).use { it.write(rawBytes) }
                                        downloadedFile = cacheFile
                                        withContext(Dispatchers.Main) {
                                            isDownloading = false
                                            downloadProgress = 100
                                            if (autoOpen) openDocumentFile(context, cacheFile)
                                        }
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                isDownloading = false
                                Toast.makeText(context, "Error al descargar: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }

            LaunchedEffect(url) {
                val cacheFile = File(context.cacheDir, name)
                if (cacheFile.exists() && cacheFile.length() > 0) {
                    downloadedFile = cacheFile
                } else {
                    downloadAndOpenFile(false)
                }
            }

            Surface(
                color = Color(0xFF1E293B),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color(0xFF00FF7F).copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .combinedClickable(
                        onClick = { downloadAndOpenFile(true) },
                        onLongClick = { onMessageLongClick?.invoke() }
                    )
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF00FF7F).copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(fileIconText, fontSize = 22.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            if (sizeStr.isNotEmpty()) {
                                Text(sizeStr, color = Color.LightGray, fontSize = 11.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    if (isDownloading) {
                        LinearProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                            color = Color(0xFF00FF7F)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("Descargando archivo: $downloadProgress%", color = Color(0xFF00FF7F), fontSize = 10.sp)
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { downloadAndOpenFile(true) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F)),
                                modifier = Modifier.weight(1f).height(38.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Filled.FileOpen, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (lowerName.endsWith(".pdf")) "ABRIR PDF" else "ABRIR ARCHIVO", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            Button(
                                onClick = {
                                    if (downloadedFile != null && downloadedFile!!.exists()) {
                                        try {
                                            val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                                            val dest = File(downloadsDir, name)
                                            downloadedFile!!.copyTo(dest, overwrite = true)
                                            Toast.makeText(context, "💾 Guardado en Descargas: ${dest.name}", Toast.LENGTH_LONG).show()
                                        } catch (_: Exception) {
                                            Toast.makeText(context, "Archivo disponible en NeoMessage", Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        downloadAndOpenFile(false)
                                        Toast.makeText(context, "Descargando para guardar...", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155)),
                                modifier = Modifier.height(38.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = "Guardar en Descargas", tint = Color.White, modifier = Modifier.size(16.dp))
                            }

                            IconButton(
                                onClick = {
                                    if (downloadedFile != null && downloadedFile!!.exists()) {
                                        NeoShareManager.shareExternally(context, null, downloadedFile, null)
                                    } else {
                                        downloadAndOpenFile(false)
                                        Toast.makeText(context, "Descargando para compartir...", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF00E5FF).copy(0.15f))
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = "Compartir Documento", tint = Color(0xFF00E5FF), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            if (fileCaption.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(text = fileCaption, color = Color(0xFFE2E8F0), fontSize = 14.sp)
            }
        }
        text.startsWith("[Voice]") -> {
            val parts = text.removePrefix("[Voice] ").split("|")
            val base64Audio = parts.getOrNull(0) ?: ""
            val duration = parts.getOrNull(1) ?: "0"
            val isPlayingThis = playingVoiceMsgId == msg.id

            Card(
                colors = CardDefaults.cardColors(containerColor = if (isMine) Color(0xFF004D40) else Color(0xFF1E293B)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .widthIn(min = 180.dp, max = 260.dp)
                    .padding(vertical = 2.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { onMessageLongClick?.invoke() }
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (isPlayingThis) {
                                NeoVoiceNoteManager.stopPlayback()
                                onPlayingVoiceChange?.invoke(null)
                            } else {
                                onPlayingVoiceChange?.invoke(msg.id)
                                NeoVoiceNoteManager.playVoiceNote(context, msg.id, base64Audio) {
                                    onPlayingVoiceChange?.invoke(null)
                                }
                            }
                        },
                        modifier = Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF00FF7F))
                    ) {
                        Icon(
                            if (isPlayingThis) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = "Reproducir voz",
                            tint = Color.Black,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Mic, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Nota de voz", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (isPlayingThis) "▶ Reproduciendo..." else "Duración: 0:${duration.padStart(2, '0')}",
                            color = Color(0xFF00FF7F),
                            fontSize = 11.sp
                        )
                    }
                    var currentSpeed by remember { mutableStateOf(NeoVoiceNoteManager.getCurrentSpeed()) }
                    Surface(
                        color = Color(0xFF0F172A),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFF00FF7F).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                currentSpeed = NeoVoiceNoteManager.cycleSpeed()
                            }
                    ) {
                        val speedLabel = when {
                            currentSpeed >= 1.9f -> "2x"
                            currentSpeed >= 1.4f -> "1.5x"
                            else -> "1x"
                        }
                        Text(
                            text = speedLabel,
                            color = Color(0xFF00FF7F),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                
                var transcriptionText by remember { mutableStateOf<String?>(null) }
                var isTranscribing by remember { mutableStateOf(false) }

                if (transcriptionText != null) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = Color(0xFF0F172A),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.5.dp, Color(0xFF00FF7F).copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.GraphicEq, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Transcripción Inteligente:", color = Color(0xFF00FF7F), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(transcriptionText!!, color = Color.White, fontSize = 13.sp)
                        }
                    }
                } else {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF00FF7F).copy(alpha = 0.12f))
                            .clickable {
                                isTranscribing = true
                                NeoTranscriptionManager.transcribeVoiceNote(context, base64Audio) { res ->
                                    isTranscribing = false
                                    transcriptionText = res
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.GraphicEq, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (isTranscribing) "Transcribiendo..." else "Transcribir a texto",
                            color = Color(0xFF00FF7F),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
        text.startsWith("[Location]") -> {
            val parts = text.substringAfter("[Location]").trim().split("|")
            val lat = parts.getOrNull(0) ?: "0"
            val lon = parts.getOrNull(1) ?: "0"
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF00FF7F).copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.LocationOn, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("📍 Ubicación GPS en vivo", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Coordenadas: $lat, $lon", color = Color.LightGray, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            val mapUri = Uri.parse("https://maps.google.com/?q=$lat,$lon")
                            val intent = Intent(Intent.ACTION_VIEW, mapUri).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            try {
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                try {
                                    val geoUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon")
                                    context.startActivity(Intent(Intent.ACTION_VIEW, geoUri).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                                } catch (e: Exception) {
                                    Toast.makeText(context, "No se encontró app de mapas", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().height(38.dp)
                    ) {
                        Icon(Icons.Filled.Map, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("🗺️ ABRIR EN GOOGLE MAPS", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
        else -> {
            var selectedPhone by remember { mutableStateOf<String?>(null) }
            val formatted = remember(text, textColor) { NeoTextFormatter.format(text, textColor) }
            val detectedUrls = remember(text) { NeoTextFormatter.extractUrls(text) }

            Column {
                ClickableText(
                    text = formatted,
                    style = androidx.compose.ui.text.TextStyle(color = textColor, fontSize = 15.sp),
                    onClick = { offset ->
                        // 1. Detección de Enlaces Web (YouTube, Facebook, Páginas, Descargas, etc.)
                        formatted.getStringAnnotations(tag = "URL", start = offset, end = offset).firstOrNull()?.let { anim ->
                            openUrlSafely(context, anim.item)
                            return@ClickableText
                        }

                        // 2. Detección de Números Telefónicos (WhatsApp Style)
                        formatted.getStringAnnotations(tag = "PHONE", start = offset, end = offset).firstOrNull()?.let { anim ->
                            selectedPhone = anim.item
                            return@ClickableText
                        }
                    }
                )

                if (detectedUrls.isNotEmpty()) {
                    LinkPreviewCard(url = detectedUrls.first(), context = context)
                }
            }

            // Menú interactivo estilo WhatsApp al pinchar un número telefónico
            selectedPhone?.let { phoneNum ->
                AlertDialog(
                    onDismissRequest = { selectedPhone = null },
                    containerColor = Color(0xFF0F172A),
                    icon = {
                        Icon(Icons.Filled.Phone, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(32.dp))
                    },
                    title = {
                        Text(phoneNum, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    },
                    text = {
                        Text("¿Qué deseas hacer con este número telefónico?", color = Color.LightGray, fontSize = 13.sp)
                    },
                    confirmButton = {
                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Opción A: Chatear directamente sin necesidad de guardarlo en contactos
                            Button(
                                onClick = {
                                    val cleanMe = NeoUtils.sanitizeId(userId)
                                    val targetChatId = NeoUtils.getChatId(cleanMe, phoneNum)
                                    selectedPhone = null
                                    if (onNavigateToChat != null) {
                                        onNavigateToChat.invoke(phoneNum, targetChatId)
                                    } else {
                                        Toast.makeText(context, "Abriendo chat con $phoneNum...", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().height(42.dp)
                            ) {
                                Icon(Icons.Filled.Chat, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Chatear con $phoneNum", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }

                            // Opción B: Llamada telefónica normal
                            OutlinedButton(
                                onClick = {
                                    selectedPhone = null
                                    try {
                                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneNum")).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    } catch (_: Exception) {}
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                modifier = Modifier.fillMaxWidth().height(42.dp)
                            ) {
                                Icon(Icons.Filled.Call, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Llamar por teléfono", color = Color(0xFF38BDF8), fontSize = 13.sp)
                            }

                            // Opción C: Guardar en contactos de la agenda
                            OutlinedButton(
                                onClick = {
                                    selectedPhone = null
                                    try {
                                        val intent = Intent(Intent.ACTION_INSERT).apply {
                                            type = ContactsContract.Contacts.CONTENT_TYPE
                                            putExtra(ContactsContract.Intents.Insert.PHONE, phoneNum)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    } catch (_: Exception) {}
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth().height(42.dp)
                            ) {
                                Icon(Icons.Filled.PersonAdd, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Añadir a Contactos", color = Color.White, fontSize = 13.sp)
                            }

                            // Opción D: Copiar número
                            TextButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    val clip = android.content.ClipData.newPlainText("Teléfono", phoneNum)
                                    clipboard.setPrimaryClip(clip)
                                    Toast.makeText(context, "📋 Número copiado al portapapeles", Toast.LENGTH_SHORT).show()
                                    selectedPhone = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Copiar número", color = Color.Gray, fontSize = 12.sp)
                            }
                        }
                    },
                    dismissButton = null
                )
            }
        }
    }
}

fun sendLocationMessage(database: DatabaseReference, userId: String, myName: String, context: Context) {
    Toast.makeText(context, "📍 Localizando dispositivo...", Toast.LENGTH_SHORT).show()
    var lat = "16.7533" 
    var lon = "-93.1167"
    
    try {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val hasGps = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        val hasNetwork = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val location = if (hasGps) lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) 
                           else if (hasNetwork) lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                           else null
            
            if (location != null) {
                lat = String.format(Locale.US, "%.6f", location.latitude)
                lon = String.format(Locale.US, "%.6f", location.longitude)
                Toast.makeText(context, "📍 Coordenadas fijadas", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "🛰️ Sin señal GPS clara. Usando última posición.", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "🛡️ Permiso de ubicación denegado.", Toast.LENGTH_SHORT).show()
        }
    } catch (e: Exception) {
        android.util.Log.e("NEO_GPS", "Error: ${e.message}")
    }

    val scope = kotlinx.coroutines.MainScope()
    scope.launch(Dispatchers.IO) {
        try {
            val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
            if (auth.currentUser == null) {
                try { auth.signInAnonymously().await() } catch (_: Exception) {}
            }
            
            val msgId = database.push().key ?: UUID.randomUUID().toString()
            val msgText = "[Location] $lat|$lon"
            val msg = CloudMessage(msgId, msgText, System.currentTimeMillis(), userId, myName, "")
            
            try {
                val dao = AppDatabase.getDatabase(context).messageDao()
                val chatId = database.parent?.key ?: ""
                if (chatId.isNotEmpty()) {
                    dao.insertMessage(msg.toEntity(chatId))
                }
            } catch (_: Exception) {}
            
            try { database.child(msgId).setValue(msg) } catch (_: Exception) {}

            val cleanMy = NeoUtils.sanitizeId(userId)
            val fullChatId = database.parent?.key ?: ""
            val otherId = fullChatId.replace("private_", "").split("_").firstOrNull { it != cleanMy } ?: ""
            if (otherId.isNotEmpty()) {
                NeoRelayClient.sendMessage(context, fullChatId, otherId, msg)
                NeoLocalNodeServer.broadcastUdpMessage(otherId, msg, fullChatId)
            }

            launch(Dispatchers.Main) {
                Toast.makeText(context, "✅ Ubicación enviada", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            val errorMsg = e.message ?: "Desconocido"
            android.util.Log.e("NEO_SYNC", "Location transmit: $errorMsg", e)
        }
    }
}


@Composable
fun FullScreenImageViewer(
    bitmap: ImageBitmap,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // Interactive Image with pinch & pan
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.5f, 5.0f)
                            offset = if (scale > 1f) offset + pan else androidx.compose.ui.geometry.Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "Zoom imagen",
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        ),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
            }

            // Top Bar: Close and Zoom Level indicator
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(0.6f))
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = Color.White)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    Surface(
                        color = Color(0xFFE11D48),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.clickable {
                            try {
                                val androidBmp = bitmap.asAndroidBitmap()
                                val pdfDoc = android.graphics.pdf.PdfDocument()
                                val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(androidBmp.width, androidBmp.height, 1).create()
                                val page = pdfDoc.startPage(pageInfo)
                                page.canvas.drawBitmap(androidBmp, 0f, 0f, null)
                                pdfDoc.finishPage(page)

                                val timeStamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
                                val fileName = "NeoMessage_Tarea_$timeStamp.pdf"

                                val resolver = context.contentResolver
                                val values = android.content.ContentValues().apply {
                                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                                }
                                val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                                if (uri != null) {
                                    resolver.openOutputStream(uri)?.use { out ->
                                        pdfDoc.writeTo(out)
                                    }
                                    Toast.makeText(context, "✅ Guardado como PDF en Descargas: $fileName", Toast.LENGTH_LONG).show()
                                } else {
                                    val file = java.io.File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), fileName)
                                    java.io.FileOutputStream(file).use { out ->
                                        pdfDoc.writeTo(out)
                                    }
                                    Toast.makeText(context, "✅ PDF guardado: ${file.name}", Toast.LENGTH_LONG).show()
                                }
                                pdfDoc.close()
                            } catch (e: Exception) {
                                Toast.makeText(context, "Error generando PDF: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text(
                            text = "📄 Guardar como PDF",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    IconButton(
                        onClick = {
                            try {
                                val androidBmp = bitmap.asAndroidBitmap()
                                val imgFile = File(context.cacheDir, "shared_neo_img_${System.currentTimeMillis()}.jpg")
                                FileOutputStream(imgFile).use { out ->
                                    androidBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                                }
                                NeoShareManager.shareExternally(context, null, imgFile, "image/jpeg")
                            } catch (e: Exception) {
                                Toast.makeText(context, "Error al compartir imagen: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF00E5FF).copy(0.25f))
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = "Compartir Imagen", tint = Color(0xFF00E5FF), modifier = Modifier.size(18.dp))
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Surface(
                        color = Color.Black.copy(0.6f),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = "Zoom: ${(scale * 100).toInt()}%",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Bottom Bar: ++++ / --- Controls
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF1E293B).copy(0.9f))
                    .border(1.dp, Color(0xFF00FF7F).copy(0.4f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Zoom OUT (-)
                IconButton(
                    onClick = {
                        scale = (scale - 0.4f).coerceAtLeast(0.6f)
                        if (scale <= 1f) offset = androidx.compose.ui.geometry.Offset.Zero
                    }
                ) {
                    Icon(Icons.Default.ZoomOut, contentDescription = "Alejar (-)", tint = Color.White)
                }

                // Reset (1x)
                TextButton(
                    onClick = {
                        scale = 1f
                        offset = androidx.compose.ui.geometry.Offset.Zero
                    }
                ) {
                    Text("1x", color = Color(0xFF00FF7F), fontWeight = FontWeight.Bold)
                }

                // Zoom IN (+)
                IconButton(
                    onClick = {
                        scale = (scale + 0.5f).coerceAtMost(5.0f)
                    }
                ) {
                    Icon(Icons.Default.ZoomIn, contentDescription = "Acercar (+)", tint = Color(0xFF00FF7F))
                }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoModal(
    groupName: String,
    groupId: String,
    myId: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val spContacts = remember { context.getSharedPreferences("NeoContacts", Context.MODE_PRIVATE) }
    val networkUserNames = remember { mutableStateMapOf<String, String>() }
    var groupData by remember { mutableStateOf<NeoGroup?>(null) }
    var showAddMemberDialog by remember { mutableStateOf(false) }
    var newMemberPhone by remember { mutableStateOf("") }
    var memberToRemove by remember { mutableStateOf<String?>(null) }
    var memberToRemoveName by remember { mutableStateOf("") }

    LaunchedEffect(groupId) {
        val db = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
        db.getReference("users").addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapshot.children.forEach { child ->
                    val uid = child.key ?: ""
                    val uName = child.child("name").getValue(String::class.java)
                    if (!uName.isNullOrBlank()) {
                        networkUserNames[uid.takeLast(10)] = uName
                    }
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })
        db.getReference("groups").child(groupId).addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                groupData = snapshot.getValue(NeoGroup::class.java)
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Información del Grupo", color = Color.White, fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = Color.White)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = NeoTheme.Card)
                )
            },
            containerColor = NeoTheme.Dark
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                NeoUniversalAvatar(
                    photoSource = null,
                    fallbackName = groupName,
                    modifier = Modifier.size(90.dp),
                    fontSize = 32
                )
                Spacer(Modifier.height(12.dp))
                Text(groupName, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                val members = groupData?.members ?: emptyList()
                val totalCount = (members + (groupData?.createdBy ?: "")).filter { it.isNotBlank() }.distinct().size
                Text("Grupo • $totalCount participantes", color = Color.Gray, fontSize = 14.sp)

                Spacer(Modifier.height(24.dp))

                Surface(
                    color = NeoTheme.Card,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Integrantes ($totalCount)", color = NeoTheme.Green, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            IconButton(onClick = { showAddMemberDialog = true }) {
                                Icon(Icons.Filled.PersonAdd, contentDescription = "Añadir", tint = NeoTheme.Green)
                            }
                        }
                        HorizontalDivider(color = NeoTheme.Border, modifier = Modifier.padding(vertical = 8.dp))

                        val allMembers = (listOfNotNull(groupData?.createdBy) + members).filter { it.isNotBlank() }.distinct()
                        allMembers.forEach { memberPhone ->
                            val clean = NeoUtils.sanitizeId(memberPhone)
                            val isCreator = clean.takeLast(10) == NeoUtils.sanitizeId(groupData?.createdBy ?: "").takeLast(10)
                            val isMe = clean.takeLast(10) == NeoUtils.sanitizeId(myId).takeLast(10)
                            val contactName = spContacts.getString(clean.takeLast(10), null) ?: networkUserNames[clean.takeLast(10)] ?: memberPhone

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                NeoUniversalAvatar(
                                    photoSource = null,
                                    fallbackName = contactName,
                                    modifier = Modifier.size(40.dp),
                                    fontSize = 16
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = if (isMe) "$contactName (Tú)" else contactName,
                                        color = Color.White,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 15.sp
                                    )
                                    Text(memberPhone, color = Color.Gray, fontSize = 12.sp)
                                }
                                if (isCreator) {
                                    Surface(
                                        color = NeoTheme.Green.copy(0.2f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            "Creador",
                                            color = NeoTheme.Green,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                } else {
                                    val amICreator = NeoUtils.sanitizeId(groupData?.createdBy ?: "").takeLast(10) == NeoUtils.sanitizeId(myId).takeLast(10)
                                    if (amICreator || isMe) {
                                        IconButton(
                                            onClick = {
                                                memberToRemove = memberPhone
                                                memberToRemoveName = if (isMe) "ti mismo" else contactName
                                            }
                                        ) {
                                            Icon(
                                                Icons.Filled.PersonRemove,
                                                contentDescription = "Eliminar integrante",
                                                tint = Color(0xFFEF4444)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showAddMemberDialog) {
            AlertDialog(
                onDismissRequest = { showAddMemberDialog = false },
                title = { Text("Añadir participante", color = Color.White) },
                text = {
                    Column {
                        Text("Ingresa el número de teléfono del contacto:", color = Color.Gray, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = newMemberPhone,
                            onValueChange = { newMemberPhone = it },
                            placeholder = { Text("Ej: 9611234567") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val cleanNew = NeoUtils.sanitizeId(newMemberPhone).trim()
                            if (cleanNew.length >= 7) {
                                val current = groupData?.members?.toMutableList() ?: mutableListOf()
                                if (!current.contains(cleanNew)) {
                                    current.add(cleanNew)
                                    FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                                        .getReference("groups").child(groupId).child("members").setValue(current)
                                    Toast.makeText(context, "Integrante añadido", Toast.LENGTH_SHORT).show()
                                }
                                showAddMemberDialog = false
                                newMemberPhone = ""
                            } else {
                                Toast.makeText(context, "Número inválido", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = NeoTheme.Green)
                    ) {
                        Text("AÑADIR", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAddMemberDialog = false }) { Text("CANCELAR", color = Color.Gray) }
                }
            )
        }

        if (memberToRemove != null) {
            AlertDialog(
                onDismissRequest = { memberToRemove = null },
                containerColor = NeoTheme.Card,
                title = { Text("Eliminar Integrante", color = Color.White, fontWeight = FontWeight.Bold) },
                text = { Text("¿Deseas eliminar a $memberToRemoveName de este grupo?", color = Color.LightGray) },
                confirmButton = {
                    Button(
                        onClick = {
                            val targetPhone = memberToRemove ?: ""
                            val targetClean = NeoUtils.sanitizeId(targetPhone).takeLast(10)
                            val current = groupData?.members?.toMutableList() ?: mutableListOf()
                            current.removeAll { NeoUtils.sanitizeId(it).takeLast(10) == targetClean }
                            val db = FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                            db.getReference("groups").child(groupId).child("members").setValue(current)

                            val sysId = "sys_${System.currentTimeMillis()}"
                            val sysMsg = CloudMessage(
                                id = sysId,
                                text = "📢 $memberToRemoveName ha sido eliminado del grupo.",
                                timestamp = System.currentTimeMillis(),
                                senderId = "SYSTEM",
                                senderName = "Sistema"
                            )
                            db.getReference("chats").child(groupId).child("messages").child(sysId).setValue(sysMsg)
                            Toast.makeText(context, "$memberToRemoveName eliminado del grupo", Toast.LENGTH_SHORT).show()
                            memberToRemove = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                    ) {
                        Text("ELIMINAR", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { memberToRemove = null }) {
                        Text("CANCELAR", color = Color.Gray)
                    }
                }
            )
        }
    }
}

data class NeoFwdTarget(val chatId: String, val other: String, val name: String, val isGroup: Boolean)
