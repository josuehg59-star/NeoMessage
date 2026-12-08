package com.josuedev.neomessage

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URL

data class NeoAiUiMessage(
    val text: String,
    val isUser: Boolean,
    val imageUrl: String? = null,
    val engineTag: String = "NeoAI Ultra"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NeoAiScreen(
    onBack: () -> Unit,
    bgColor: Color,
    surfaceColor: Color,
    textColor: Color,
    textSubColor: Color
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        NeoAiEngine.syncRemoteRouterConfig()
    }

    var selectedMode by remember { mutableStateOf(NeoAiMode.GENERAL) }
    var inputText by remember { mutableStateOf("") }
    var engineStatusLabel by remember { mutableStateOf(NeoAiEngine.getActiveEngineLabel(context)) }
    val messages = remember {
        mutableStateListOf(
            NeoAiUiMessage(
                text = "¡Hola! 👋 Soy **Neo AI Ultra** con memoria de conversación y conocimiento universal:\n\n" +
                    "💼 **Cotizaciones:** Cálculos con subtotal, IVA y totales listos para clientes.\n" +
                    "📐 **Proyectos y Tareas:** Estructuras completas paso a paso.\n" +
                    "🎨 **Diseñador Gráfico HD:** Logos, volantes, flyers, tarjetas y stickers.\n" +
                    "✍️ **Redacción:** Contratos, cartas formales y anuncios de venta.\n" +
                    "📊 **Excel / Mate:** Fórmulas exactas y costos.\n\n" +
                    "Elige un modo arriba o escríbeme directamente lo que necesites.",
                isUser = false,
                engineTag = "NeoAI Ultra"
            )
        )
    }
    var isTyping by remember { mutableStateOf(false) }
    var showConfigDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF8B5CF6), Color(0xFF00BFFF), Color(0xFF00FF7F))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, tint = Color.Black, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Neo AI Ultra", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Color.White)
                            Text(
                                engineStatusLabel,
                                color = Color(0xFF00FF7F),
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = textColor)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        messages.clear()
                        messages.add(
                            NeoAiUiMessage(
                                text = "🧹 Conversación reiniciada. Memoria limpia en modo **${selectedMode.label}**. ¿Qué creamos ahora?",
                                isUser = false
                            )
                        )
                    }) {
                        Icon(Icons.Default.CleaningServices, contentDescription = "Nuevo Chat", tint = Color(0xFF94A3B8))
                    }
                    IconButton(onClick = { showConfigDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Motores IA", tint = Color(0xFF00BFFF))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = bgColor, titleContentColor = textColor)
            )
        },
        containerColor = bgColor
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            // SELECTOR DE 6 MODOS ESPECIALISTAS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surfaceColor.copy(alpha = 0.7f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NeoAiMode.entries.forEach { mode ->
                    val isSelected = selectedMode == mode
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedMode = mode },
                        label = {
                            Text(
                                mode.label,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.Black else Color.White
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF00FF7F),
                            containerColor = Color(0xFF1E293B)
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) Color(0xFF00FF7F) else Color(0xFF8B5CF6).copy(alpha = 0.45f)
                        )
                    )
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                items(messages) { msg ->
                    if (!msg.isUser && !msg.imageUrl.isNullOrBlank()) {
                        AiImageBubble(
                            imageUrl = msg.imageUrl,
                            caption = msg.text,
                            textColor = textColor,
                            onShareImage = {
                                Toast.makeText(context, "📤 Preparando diseño HD para compartir...", Toast.LENGTH_SHORT).show()
                                coroutineScope.launch(Dispatchers.IO) {
                                    try {
                                        val bytes = URL(msg.imageUrl).openStream().use { it.readBytes() }
                                        val imgFile = File(context.cacheDir, "neo_ai_design_${System.currentTimeMillis()}.jpg")
                                        FileOutputStream(imgFile).use { it.write(bytes) }
                                        withContext(Dispatchers.Main) {
                                            NeoShareManager.shareExternally(context, msg.text, imgFile, "image/jpeg")
                                        }
                                    } catch (e: Exception) {
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(context, "⚠️ Error descargando diseño: ${e.message}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        )
                    } else {
                        AiMessageBubble(
                            text = msg.text,
                            isUser = msg.isUser,
                            engineTag = msg.engineTag,
                            textColor = textColor,
                            onCopy = {
                                clipboardManager.setText(AnnotatedString(msg.text))
                                Toast.makeText(context, "📋 Copiado al portapapeles", Toast.LENGTH_SHORT).show()
                            },
                            onShare = {
                                NeoShareManager.shareExternally(context, msg.text, null, "text/plain")
                            }
                        )
                    }
                }
                if (isTyping) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp, top = 8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color(0xFF00FF7F),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (selectedMode == NeoAiMode.DESIGN) "🎨 Neo AI está diseñando tu imagen HD..." else "🧠 Neo AI Ultra está pensando...",
                                color = Color(0xFF00FF7F),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // PLANTILLAS RÁPIDAS SEGÚN EL MODO SELECCIONADO
            val modePrompts = remember(selectedMode) {
                when (selectedMode) {
                    NeoAiMode.QUOTES -> listOf(
                        "💼 Cotizar impresiones" to "Hazme una cotización formal de 100 copias a color (\$5 c/u) y 2 lonas de 2x1m (\$180 c/u) con subtotal, IVA 16% y total.",
                        "📦 Cotizar servicio" to "Elabora una cotización profesional de servicio técnico con mano de obra, refacciones, garantía y condiciones de pago."
                    )
                    NeoAiMode.PROJECTS -> listOf(
                        "📐 Proyecto negocio" to "Estructura un proyecto completo para abrir una papelería y centro de impresiones con presupuesto y plan de ventas.",
                        "🎓 Proyecto escolar" to "Desarrolla un proyecto escolar completo bien estructurado sobre energías renovables con objetivos y conclusiones."
                    )
                    NeoAiMode.DESIGN -> listOf(
                        "🎨 Logo moderno" to "/imagine logo moderno profesional para centro de impresiones y diseño",
                        "📢 Volante 2x1" to "/imagine volante publicitario colorido de promocion de impresiones y copias",
                        "🏷️ Sticker" to "/imagine sticker divertido con estilo moderno"
                    )
                    NeoAiMode.WRITING -> listOf(
                        "📄 Contrato sencillo" to "Redacta un contrato sencillo de prestación de servicios con fecha, obligaciones, precio y firmas.",
                        "📣 Anuncio Facebook" to "Redacta un anuncio muy llamativo para Facebook ofreciendo servicio de impresiones rápidas por WhatsApp y NeoMessage."
                    )
                    NeoAiMode.MATH_EXCEL -> listOf(
                        "📊 Fórmula Excel" to "Dame la fórmula de Excel para calcular precio con 16% de IVA y 30% de margen de ganancia.",
                        "💰 Calcular ganancia" to "Si invierto \$1,500 en material y vendo 120 piezas a \$25 cada una, calcula mi ganancia neta y porcentaje."
                    )
                    else -> listOf(
                        "💼 Cotización" to "Hazme una cotización profesional de ",
                        "📐 Proyecto" to "Crea un proyecto completo sobre ",
                        "🎨 Diseñar Logo" to "/imagine logo moderno para ",
                        "✍️ Redactar" to "Redacta formalmente: "
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                modePrompts.forEach { (label, promptText) ->
                    SuggestionChip(
                        onClick = { inputText = promptText },
                        label = { Text(label, fontSize = 11.sp, color = Color.White) },
                        colors = SuggestionChipDefaults.suggestionChipColors(containerColor = Color(0xFF1E293B)),
                        border = BorderStroke(1.dp, Color(0xFF00BFFF).copy(0.45f))
                    )
                }
            }

            // BARRA DE ENTRADA INFERIOR
            Surface(
                color = surfaceColor,
                tonalElevation = 8.dp,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                when (selectedMode) {
                                    NeoAiMode.DESIGN -> "Describe tu logo, volante o imagen..."
                                    NeoAiMode.QUOTES -> "Describe productos, cantidades y precios..."
                                    NeoAiMode.PROJECTS -> "Describe el tema o proyecto a armar..."
                                    else -> "Pregunta, cotiza, diseña o crea..."
                                },
                                color = textSubColor,
                                fontSize = 14.sp
                            )
                        },
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = textColor,
                            unfocusedTextColor = textColor,
                            focusedBorderColor = Color(0xFF00FF7F),
                            unfocusedBorderColor = textSubColor.copy(0.3f)
                        ),
                        maxLines = 4
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            if (inputText.isNotBlank() && !isTyping) {
                                val userPrompt = inputText.trim()
                                // Construir historial de conversación real para memoria
                                val historyTurns = messages.drop(1).map {
                                    AiChatTurn(role = if (it.isUser) "user" else "assistant", content = it.text)
                                }
                                messages.add(NeoAiUiMessage(text = userPrompt, isUser = true))
                                inputText = ""
                                isTyping = true

                                coroutineScope.launch {
                                    val result = NeoAiEngine.queryAiDetailed(
                                        context = context,
                                        userPrompt = userPrompt,
                                        mode = selectedMode,
                                        history = historyTurns
                                    )
                                    messages.add(
                                        NeoAiUiMessage(
                                            text = result.text,
                                            isUser = false,
                                            imageUrl = if (result.isImage) result.imageUrl else null,
                                            engineTag = result.engineUsed
                                        )
                                    )
                                    isTyping = false
                                }
                            }
                        },
                        colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0xFF00FF7F)),
                        enabled = !isTyping && inputText.isNotBlank()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, null, tint = Color.Black)
                    }
                }
            }
        }
    }

    // DIÁLOGO MULTI-MOTOR PRO (OLLAMA LOCAL / GROQ 70B / GEMINI — TODO OPCIONAL)
    if (showConfigDialog) {
        var ollamaUrl by remember { mutableStateOf(NeoAiEngine.getOllamaUrl(context)) }
        var ollamaModel by remember { mutableStateOf(NeoAiEngine.getOllamaModel(context)) }
        var groqKey by remember { mutableStateOf(NeoAiEngine.getGroqKey(context)) }
        var geminiKey by remember { mutableStateOf(NeoAiEngine.getGeminiKey(context)) }

        AlertDialog(
            onDismissRequest = { showConfigDialog = false },
            containerColor = Color(0xFF0F172A),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, null, tint = Color(0xFF00BFFF))
                    Spacer(Modifier.width(8.dp))
                    Text("Motores NeoAI Smart Router", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "✅ Por defecto NeoAI Ultra ya funciona 100% GRATIS sin claves para todos los usuarios.\n\nOpcionalmente puedes conectar motores Pro con tokens ilimitados:",
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = ollamaUrl,
                        onValueChange = { ollamaUrl = it },
                        label = { Text("🖥️ URL Ollama (tu PC / Túnel - Ilimitado)") },
                        placeholder = { Text("http://192.168.1.50:11434") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF00FF7F))
                    )
                    if (ollamaUrl.isNotBlank()) {
                        OutlinedTextField(
                            value = ollamaModel,
                            onValueChange = { ollamaModel = it },
                            label = { Text("Modelo Ollama (ej. llama3.2, qwen2.5)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF00FF7F))
                        )
                    }
                    OutlinedTextField(
                        value = groqKey,
                        onValueChange = { groqKey = it },
                        label = { Text("⚡ Clave Groq Gratis (Llama 3.3 70B)") },
                        placeholder = { Text("gsk_... (console.groq.com)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF00BFFF))
                    )
                    OutlinedTextField(
                        value = geminiKey,
                        onValueChange = { geminiKey = it },
                        label = { Text("✨ Clave Gemini API (Opcional)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF8B5CF6))
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        NeoAiEngine.setOllamaUrl(context, ollamaUrl)
                        NeoAiEngine.setOllamaModel(context, ollamaModel)
                        NeoAiEngine.setGroqKey(context, groqKey)
                        NeoAiEngine.setGeminiKey(context, geminiKey)
                        engineStatusLabel = NeoAiEngine.getActiveEngineLabel(context)
                        showConfigDialog = false
                        Toast.makeText(context, "✅ Configuración NeoAI guardada", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F))
                ) {
                    Text("Guardar", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfigDialog = false }) {
                    Text("Cerrar", color = Color.Gray)
                }
            }
        )
    }
}

@Composable
fun AiImageBubble(
    imageUrl: String,
    caption: String,
    textColor: Color,
    onShareImage: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Surface(
            color = Color(0xFF0F172A),
            shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 2.dp),
            border = BorderStroke(1.dp, Color(0xFF8B5CF6).copy(0.45f))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFF00BFFF)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.AutoAwesome, null, tint = Color.Black, modifier = Modifier.size(12.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Neo AI Diseñador HD 🎨", color = Color(0xFF00BFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                AsyncImage(
                    model = imageUrl,
                    contentDescription = "Diseño generado por NeoAI",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 360.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop
                )
                if (caption.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(text = caption, color = textColor, fontSize = 13.sp, lineHeight = 19.sp)
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onShareImage,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF7F)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Share, null, tint = Color.Black, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Compartir / Enviar Diseño HD", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun AiMessageBubble(
    text: String,
    isUser: Boolean,
    engineTag: String = "NeoAI Ultra",
    textColor: Color,
    onCopy: () -> Unit = {},
    onShare: () -> Unit = {}
) {
    val bubbleColor = if (isUser) Color(0xFF1E293B) else Color(0xFF0F172A)
    val alignment = if (isUser) Alignment.End else Alignment.Start
    val shape = if (isUser)
        RoundedCornerShape(16.dp, 16.dp, 2.dp, 16.dp)
    else
        RoundedCornerShape(16.dp, 16.dp, 16.dp, 2.dp)

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalAlignment = alignment
    ) {
        Surface(
            color = bubbleColor,
            shape = shape,
            border = if (!isUser) BorderStroke(1.dp, Color(0xFF8B5CF6).copy(0.4f)) else null
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                if (!isUser) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFF00BFFF)))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, tint = Color.Black, modifier = Modifier.size(12.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(engineTag, color = Color(0xFF00BFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    text = text,
                    color = textColor,
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                )
                if (!isUser) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable { onCopy() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.ContentCopy, null, tint = Color(0xFF00FF7F), modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copiar", color = Color(0xFF00FF7F), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable { onShare() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Share, null, tint = Color(0xFF00BFFF), modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Enviar / Compartir", color = Color(0xFF00BFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
