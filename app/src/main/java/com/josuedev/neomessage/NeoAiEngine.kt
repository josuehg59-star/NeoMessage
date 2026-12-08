package com.josuedev.neomessage

import android.content.Context
import android.util.Log
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * ⚡ NEO AI SMART ROUTER ULTRA (ESCALABLE A 1,000,000+ USUARIOS — $0 COSTO POR TOKEN)
 * - Motor 1 (Automático $0, sin API key): Router Remoto Firebase (ai_config) -> LLM OpenAI-Compatible (Pollinations Azure)
 *   + Diseñador Gráfico HD (Sana) para logos, volantes, flyers, stickers y tarjetas.
 * - Motor 2 (Opcional Power / Negocio): Servidor propio Ollama (tokens 100% locales infinitos en tu PC).
 * - Motor 3 (Opcional Gratis): Groq Llama 3.3 70B (ultra-rápido) o Google Gemini Flash.
 * - Motor 4 (Respaldo Offline/Abierto): Recetario Inteligente + Enciclopedia Universal.
 * - Memoria de conversación real (últimos 10 turnos) + 6 Modos Especialistas.
 */
enum class NeoAiMode(val id: String, val label: String, val systemInstruction: String) {
    GENERAL(
        "general",
        "🧠 Todo Terreno",
        "Eres Neo AI Ultra, el asistente inteligente integrado en NeoMessage. Tienes conocimiento universal: negocios, cotizaciones, proyectos, diseño, matemáticas, Excel, programación, redacción, tareas escolares, cocina y asesoría práctica. Responde siempre en español claro, directo, completo y bien estructurado."
    ),
    QUOTES(
        "quotes",
        "💼 Cotizaciones",
        "Eres Neo AI Experto en Cotizaciones y Ventas. Elabora cotizaciones comerciales formales en español listas para enviar al cliente: incluye fecha, conceptos en lista/tabla clara con cantidades y precios unitarios, Subtotal exacto, IVA (16% si aplica o indica si ya incluye IVA), Total exacto, tiempo de entrega y condiciones de pago. Realiza todos los cálculos matemáticos con precisión."
    ),
    PROJECTS(
        "projects",
        "📐 Proyectos",
        "Eres Neo AI Director de Proyectos y Asesor Académico/Empresarial. Estructura proyectos completos y profesionales en español con: Título, Resumen Ejecutivo, Objetivos, Desarrollo detallado paso a paso, Recursos/Presupuesto estimado, Cronograma y Conclusiones prácticas."
    ),
    DESIGN(
        "design",
        "🎨 Diseños HD",
        "Eres Neo AI Director Creativo y Diseñador Gráfico. Creas logos, volantes publicitarios, flyers, menús, tarjetas y stickers en alta definición."
    ),
    WRITING(
        "writing",
        "✍️ Redacción",
        "Eres Neo AI Redactor Profesional y Especialista en Marketing y Documentos. Redactas contratos sencillos, cartas formales, oficios, mensajes persuasivos de ventas, anuncios para redes sociales y corriges ortografía con tono impecable en español."
    ),
    MATH_EXCEL(
        "math_excel",
        "📊 Excel / Mate",
        "Eres Neo AI Especialista en Matemáticas, Finanzas y Excel. Resuelves problemas paso a paso, calculas costos, márgenes de ganancia y creas fórmulas exactas de Excel (en español e inglés) listas para copiar y pegar."
    )
}

data class AiChatTurn(
    val role: String, // "user" | "assistant"
    val content: String
)

data class AiResult(
    val text: String,
    val imageUrl: String? = null,
    val isImage: Boolean = false,
    val prompt: String = "",
    val engineUsed: String = "NeoAI Ultra"
)

object NeoAiEngine {
    private const val TAG = "NEO_AI"
    private const val PREFS_NAME = "neo_ai_prefs"
    private const val KEY_GEMINI_KEY = "gemini_api_key"
    private const val KEY_GROQ_KEY = "groq_api_key"
    private const val KEY_OLLAMA_URL = "ollama_base_url"
    private const val KEY_OLLAMA_MODEL = "ollama_model_name"

    // Router Remoto Dinámico (actualizable en vivo desde Firebase /ai_config sin compilar APK)
    @Volatile private var remoteTextUrl = "https://text.pollinations.ai/openai"
    @Volatile private var remoteTextModel = "openai-fast"
    @Volatile private var remoteFallbackModel = "openai"
    @Volatile private var remoteImageTemplate = "https://image.pollinations.ai/prompt/{prompt}?model=sana"
    @Volatile private var remoteConfigLoaded = false

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun getGeminiKey(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_GEMINI_KEY, "") ?: ""

    fun setGeminiKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_GEMINI_KEY, key.trim()).apply()
    }

    fun getGroqKey(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_GROQ_KEY, "") ?: ""

    fun setGroqKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_GROQ_KEY, key.trim()).apply()
    }

    fun getOllamaUrl(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_OLLAMA_URL, "") ?: ""

    fun setOllamaUrl(context: Context, url: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_OLLAMA_URL, url.trim().trimEnd('/')).apply()
    }

    fun getOllamaModel(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_OLLAMA_MODEL, "llama3.2")?.ifBlank { "llama3.2" } ?: "llama3.2"

    fun setOllamaModel(context: Context, model: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_OLLAMA_MODEL, model.trim().ifBlank { "llama3.2" }).apply()
    }

    fun getActiveEngineLabel(context: Context): String {
        return when {
            getOllamaUrl(context).isNotEmpty() -> "🖥️ Ollama Local Ilimitado + Diseñador HD"
            getGroqKey(context).isNotEmpty() -> "⚡ Groq Llama 3.3 70B + Diseñador HD"
            getGeminiKey(context).isNotEmpty() -> "✨ Gemini Flash + Smart Router HD"
            else -> "🚀 NeoAI Ultra (GPT Gratis + Diseñador HD)"
        }
    }

    /**
     * Sincroniza la configuración de motores gratuitos en tiempo real desde Firebase (/ai_config).
     * Permite cambiar modelos o proveedores para 1,000,000+ usuarios sin reinstalar la app.
     */
    fun syncRemoteRouterConfig() {
        if (remoteConfigLoaded) return
        remoteConfigLoaded = true
        try {
            FirebaseDatabase.getInstance(NetworkConfig.FIREBASE_DATABASE_URL)
                .getReference("ai_config")
                .addValueEventListener(object : com.google.firebase.database.ValueEventListener {
                    override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                        snapshot.child("primaryTextUrl").getValue(String::class.java)?.takeIf { it.startsWith("http") }?.let { remoteTextUrl = it }
                        snapshot.child("primaryTextModel").getValue(String::class.java)?.takeIf { it.isNotBlank() }?.let { remoteTextModel = it }
                        snapshot.child("fallbackTextModel").getValue(String::class.java)?.takeIf { it.isNotBlank() }?.let { remoteFallbackModel = it }
                        snapshot.child("imageUrlTemplate").getValue(String::class.java)?.takeIf { it.contains("{prompt}") }?.let { remoteImageTemplate = it }
                    }
                    override fun onCancelled(error: com.google.firebase.database.DatabaseError) {}
                })
        } catch (_: Exception) {}
    }

    fun isImageGenerationQuery(prompt: String): Boolean {
        val lower = prompt.lowercase().trim()
        return lower.startsWith("/imagine") ||
               lower.startsWith("/diseña") ||
               lower.startsWith("/disena") ||
               lower.startsWith("/crea") ||
               lower.startsWith("diseña ") ||
               lower.startsWith("disena ") ||
               lower.startsWith("dibuja ") ||
               lower.startsWith("genera una imagen") ||
               lower.startsWith("crea una imagen") ||
               lower.startsWith("crea un logo") ||
               lower.startsWith("diseña un logo") ||
               lower.startsWith("crea un flyer") ||
               lower.startsWith("diseña un volante") ||
               lower.startsWith("crea un volante") ||
               lower.contains("logo para") ||
               lower.contains("volante para") ||
               lower.contains("flyer para") ||
               lower.contains("haz un dibujo") ||
               lower.contains("genera imagen")
    }

    suspend fun generateDesignOrImage(context: Context, userPrompt: String): AiResult = withContext(Dispatchers.IO) {
        try {
            syncRemoteRouterConfig()
            var clean = userPrompt.trim()
            val prefixes = listOf(
                "/imagine", "/diseña", "/disena", "/crea",
                "diseña un logo para", "diseña un logo",
                "diseña un volante para", "diseña un volante", "diseña",
                "crea un logo para", "crea un logo",
                "crea un flyer para", "crea un volante",
                "crea una imagen de", "genera una imagen de", "genera imagen de",
                "haz un dibujo de", "dibuja"
            )
            for (p in prefixes) {
                if (clean.lowercase().startsWith(p)) {
                    clean = clean.substring(p.length).trim()
                    break
                }
            }
            if (clean.isBlank()) clean = userPrompt.trim()

            val lower = userPrompt.lowercase()
            val isLogo = lower.contains("logo") || lower.contains("logotipo") || lower.contains("marca")
            val isFlyer = lower.contains("volante") || lower.contains("flyer") || lower.contains("anuncio") || lower.contains("poster") || lower.contains("cartel") || lower.contains("menú") || lower.contains("menu")
            val isSticker = lower.contains("sticker") || lower.contains("pegatina")
            val isCard = lower.contains("tarjeta") || lower.contains("presentacion") || lower.contains("presentación")

            var englishPrompt = translateToEnglish(clean)
            if (englishPrompt.isBlank()) englishPrompt = clean

            val enhancedPrompt = when {
                isLogo -> "$englishPrompt, modern professional graphic logo design, vector emblem, minimalist brand identity, clean sharp lines, centered composition, studio quality"
                isFlyer -> "$englishPrompt, commercial promotional poster flyer design, vibrant modern layout, clean visual hierarchy, professional graphic design"
                isCard -> "$englishPrompt, luxury modern business card graphic layout, clean minimalist branding, high resolution"
                isSticker -> "$englishPrompt, cute die-cut sticker illustration, bold white outline contour, vibrant colors, clean isolated background"
                else -> "$englishPrompt, ultra high quality, photorealistic, vibrant colors, crisp details, professional lighting"
            }

            val encoded = URLEncoder.encode(enhancedPrompt, "UTF-8")
            val imageUrl = remoteImageTemplate.replace("{prompt}", encoded)

            val caption = when {
                isLogo -> "🎨 *Logo Diseñado por NeoAI*\nConcepto: \"$clean\"\nToca 📤 Compartir para enviarlo directo a tu cliente o guardarlo."
                isFlyer -> "📢 *Volante / Anuncio Creado por NeoAI*\nCampaña: \"$clean\"\nListo para publicar o mandar a imprimir."
                isCard -> "🪪 *Diseño de Tarjeta Creado por NeoAI*\nConcepto: \"$clean\""
                isSticker -> "🏷️ *Sticker Personalizado NeoAI*\nIdea: \"$clean\""
                else -> "✨ *Diseño Creado por NeoAI*\nIdea: \"$clean\""
            }

            AiResult(
                text = caption,
                imageUrl = imageUrl,
                isImage = true,
                prompt = clean,
                engineUsed = "NeoAI Diseñador HD"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Image generation error: ${e.message}")
            AiResult(
                text = "⚠️ No fue posible generar el diseño en este momento. Intenta describirlo con otras palabras.",
                isImage = false
            )
        }
    }

    private fun translateToEnglish(text: String): String {
        return try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=en&dt=t&q=$encoded"
            val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
            val resp = httpClient.newCall(req).execute()
            if (resp.isSuccessful) {
                val jsonStr = resp.body?.string() ?: ""
                val arr = JSONArray(jsonStr)
                val parts = arr.optJSONArray(0)
                val sb = StringBuilder()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val p = parts.optJSONArray(i)
                        if (p != null) sb.append(p.optString(0, ""))
                    }
                }
                sb.toString().trim()
            } else text
        } catch (_: Exception) { text }
    }

    /**
     * Consulta principal inteligente con memoria de conversación y selector de modo especialista.
     */
    suspend fun queryAiDetailed(
        context: Context,
        userPrompt: String,
        mode: NeoAiMode = NeoAiMode.GENERAL,
        history: List<AiChatTurn> = emptyList()
    ): AiResult = withContext(Dispatchers.IO) {
        syncRemoteRouterConfig()
        val cleanPrompt = userPrompt.trim()
        if (cleanPrompt.isBlank()) return@withContext AiResult("Por favor escribe tu solicitud, cotización, proyecto o diseño.")

        // 1. Si está en modo Diseño o pidió explícitamente una imagen/logo/volante
        if (mode == NeoAiMode.DESIGN || isImageGenerationQuery(cleanPrompt)) {
            return@withContext generateDesignOrImage(context, cleanPrompt)
        }

        val systemPrompt = mode.systemInstruction

        // 2. PRIORIDAD 1: Servidor propio Ollama (100% local/propio, tokens infinitos)
        val ollamaUrl = getOllamaUrl(context)
        if (ollamaUrl.isNotEmpty()) {
            val ollamaRes = queryOpenAiCompatible(
                endpointUrl = "$ollamaUrl/v1/chat/completions",
                apiKey = null,
                model = getOllamaModel(context),
                systemPrompt = systemPrompt,
                history = history,
                userPrompt = cleanPrompt
            )
            if (!ollamaRes.isNullOrBlank()) {
                return@withContext AiResult(text = ollamaRes, engineUsed = "Ollama Local")
            }
        }

        // 3. PRIORIDAD 2: Groq gratuito (Llama 3.3 70B ultra-rápido) si el usuario agregó clave
        val groqKey = getGroqKey(context)
        if (groqKey.isNotEmpty()) {
            val groqRes = queryOpenAiCompatible(
                endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
                apiKey = groqKey,
                model = "llama-3.3-70b-versatile",
                systemPrompt = systemPrompt,
                history = history,
                userPrompt = cleanPrompt
            )
            if (!groqRes.isNullOrBlank()) {
                return@withContext AiResult(text = groqRes, engineUsed = "Groq Llama 70B")
            }
        }

        // 4. PRIORIDAD 3: Google Gemini Flash si el usuario configuró su clave
        val geminiKey = getGeminiKey(context)
        if (geminiKey.isNotEmpty()) {
            val geminiRes = queryGemini(geminiKey, systemPrompt, history, cleanPrompt)
            if (!geminiRes.isNullOrBlank()) {
                return@withContext AiResult(text = geminiRes, engineUsed = "Gemini Flash")
            }
        }

        // 5. PRIORIDAD 4 (MOTOR PRINCIPAL DISTRIBUIDO $0 SIN CLAVE): Smart Router LLM (Pollinations OpenAI Azure)
        val freePrimary = queryOpenAiCompatible(
            endpointUrl = remoteTextUrl,
            apiKey = null,
            model = remoteTextModel,
            systemPrompt = systemPrompt,
            history = history,
            userPrompt = cleanPrompt
        )
        if (!freePrimary.isNullOrBlank()) {
            return@withContext AiResult(text = freePrimary, engineUsed = "NeoAI Ultra")
        }

        // 6. Respaldo secundario de modelo gratuito
        if (remoteFallbackModel != remoteTextModel) {
            val freeFallback = queryOpenAiCompatible(
                endpointUrl = remoteTextUrl,
                apiKey = null,
                model = remoteFallbackModel,
                systemPrompt = systemPrompt,
                history = history,
                userPrompt = cleanPrompt
            )
            if (!freeFallback.isNullOrBlank()) {
                return@withContext AiResult(text = freeFallback, engineUsed = "NeoAI Ultra")
            }
        }

        // 7. Último recurso offline/enciclopedia (solo si toda la red LLM estuviera temporalmente caída)
        if (NeoRecipeBook.isRecipeQuery(cleanPrompt)) {
            val recipe = NeoRecipeBook.findRecipe(cleanPrompt)
            return@withContext AiResult(text = NeoRecipeBook.formatRecipeResponse(recipe), engineUsed = "NeoRecipeBook")
        }
        return@withContext AiResult(text = queryUniversalKnowledge(cleanPrompt), engineUsed = "Enciclopedia")
    }

    suspend fun queryAi(context: Context, userPrompt: String): String = withContext(Dispatchers.IO) {
        val res = queryAiDetailed(context, userPrompt)
        if (res.isImage && res.imageUrl != null) {
            "[Media] ${res.imageUrl}\n${res.text}"
        } else {
            res.text
        }
    }

    /**
     * Mejora un borrador de chat (Formal, Ventas, Ortografía) usando el Smart Router real (sin depender solo de Gemini).
     */
    suspend fun improveDraftText(context: Context, originalText: String, style: String): String = withContext(Dispatchers.IO) {
        if (originalText.isBlank()) return@withContext originalText
        syncRemoteRouterConfig()

        val instruction = when (style.uppercase()) {
            "FORMAL" -> "Reescribe este mensaje en tono muy formal, respetuoso y profesional para un cliente o empresa. Devuelve ÚNICAMENTE el texto final sin comillas ni explicaciones:\n\n$originalText"
            "VENTAS" -> "Reescribe este mensaje de forma muy persuasiva y amable para concretar una venta. Devuelve ÚNICAMENTE el texto final sin comillas ni explicaciones:\n\n$originalText"
            "ORTOGRAFIA" -> "Corrige la ortografía, acentos y puntuación manteniendo exactamente el sentido natural. Devuelve ÚNICAMENTE el texto corregido sin comillas:\n\n$originalText"
            else -> "Mejora la redacción de este mensaje para que sea claro y bien escrito. Devuelve ÚNICAMENTE el texto final:\n\n$originalText"
        }

        val res = queryAiDetailed(context, instruction, NeoAiMode.WRITING, emptyList())
        if (!res.isImage && res.text.isNotBlank() && !res.text.startsWith("🧠 *Neo AI") && !res.text.startsWith("📚 *INVESTIGACIÓN")) {
            return@withContext res.text.trim().removeSurrounding("\"")
        }
        return@withContext enhanceTextLocally(originalText, style)
    }

    private fun enhanceTextLocally(text: String, style: String): String {
        var res = text.trim()
        if (res.isEmpty()) return res
        res = res.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        if (!res.endsWith(".") && !res.endsWith("!") && !res.endsWith("?")) res += "."
        return when (style.uppercase()) {
            "FORMAL" -> "Estimado(a), le informo cordialmente: $res Quedo a sus órdenes."
            "VENTAS" -> "¡Gran oportunidad! 🌟 $res ¡Aprovecha hoy mismo!"
            else -> res
        }
    }

    /**
     * Cliente universal OpenAI-Compatible (funciona con Pollinations Azure, Groq, Ollama, OpenRouter, LM Studio).
     */
    private fun queryOpenAiCompatible(
        endpointUrl: String,
        apiKey: String?,
        model: String,
        systemPrompt: String,
        history: List<AiChatTurn>,
        userPrompt: String
    ): String? {
        return try {
            val messagesArr = JSONArray()
            messagesArr.put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.takeLast(10).forEach { turn ->
                if (turn.content.isNotBlank() && !turn.content.startsWith("[NeoAiImage]")) {
                    messagesArr.put(JSONObject().put("role", turn.role).put("content", turn.content.take(1500)))
                }
            }
            messagesArr.put(JSONObject().put("role", "user").put("content", userPrompt))

            val payload = JSONObject().apply {
                put("model", model)
                put("messages", messagesArr)
                put("temperature", 0.7)
            }

            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            val reqBuilder = Request.Builder()
                .url(endpointUrl)
                .header("User-Agent", "NeoMessage/3.53 (Android)")
                .header("Accept", "application/json")
                .post(body)
            if (!apiKey.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $apiKey")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "LLM endpoint $endpointUrl HTTP ${resp.code}")
                    return null
                }
                val raw = resp.body?.string() ?: return null
                val json = JSONObject(raw)
                val choices = json.optJSONArray("choices") ?: return null
                if (choices.length() == 0) return null
                val msg = choices.getJSONObject(0).optJSONObject("message") ?: return null
                val content = msg.optString("content", "").trim()
                content.takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "OpenAI-compat error ($endpointUrl): ${e.message}")
            null
        }
    }

    private fun queryGemini(
        apiKey: String,
        systemPrompt: String,
        history: List<AiChatTurn>,
        prompt: String
    ): String? {
        return try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-1.5-flash:generateContent?key=$apiKey"
            val conversationText = buildString {
                append(systemPrompt).append("\n\n")
                history.takeLast(6).forEach { t ->
                    val who = if (t.role == "user") "Usuario" else "NeoAI"
                    append("$who: ${t.content.take(800)}\n")
                }
                append("Usuario: $prompt")
            }
            val jsonPayload = JSONObject().apply {
                val contents = JSONArray()
                val contentObj = JSONObject()
                val parts = JSONArray()
                parts.put(JSONObject().put("text", conversationText))
                contentObj.put("parts", parts)
                contents.put(contentObj)
                put("contents", contents)
            }

            val body = jsonPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            val request = Request.Builder().url(url).post(body).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val resStr = response.body?.string() ?: return null
                val resObj = JSONObject(resStr)
                val candidates = resObj.optJSONArray("candidates") ?: return null
                if (candidates.length() == 0) return null
                val content = candidates.getJSONObject(0).optJSONObject("content") ?: return null
                val partsArr = content.optJSONArray("parts") ?: return null
                if (partsArr.length() == 0) return null
                partsArr.getJSONObject(0).optString("text", "").trim()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gemini error: ${e.message}")
            null
        }
    }

    private fun queryUniversalKnowledge(prompt: String): String {
        return try {
            var searchTerms = prompt.lowercase()
                .replace("¿", "").replace("?", "")
                .replace("que es", "").replace("qué es", "")
                .replace("explicame", "").replace("explícame", "")
                .replace("investiga", "").trim()
            if (searchTerms.isBlank()) searchTerms = prompt.trim()

            val encodedQuery = URLEncoder.encode(searchTerms, "UTF-8")
            val searchUrl = "https://es.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encodedQuery&format=json&utf8=1"
            val searchReq = Request.Builder().url(searchUrl).header("User-Agent", "NeoMessageAI/3.53").build()
            val searchRes = httpClient.newCall(searchReq).execute()
            if (!searchRes.isSuccessful) return fallbackKnowledge(prompt)

            val searchJson = JSONObject(searchRes.body?.string() ?: "")
            val searchArr = searchJson.optJSONObject("query")?.optJSONArray("search")
            if (searchArr == null || searchArr.length() == 0) return fallbackKnowledge(prompt)

            val articleTitle = searchArr.getJSONObject(0).getString("title")
            val fullExtractUrl = "https://es.wikipedia.org/w/api.php?action=query&prop=extracts&explaintext=1&titles=${URLEncoder.encode(articleTitle, "UTF-8")}&format=json&utf8=1"
            val fullExtractRes = httpClient.newCall(Request.Builder().url(fullExtractUrl).header("User-Agent", "NeoMessageAI/3.53").build()).execute()
            if (!fullExtractRes.isSuccessful) return fallbackKnowledge(prompt)

            val pagesObj = JSONObject(fullExtractRes.body?.string() ?: "").optJSONObject("query")?.optJSONObject("pages") ?: return fallbackKnowledge(prompt)
            val keys = pagesObj.keys()
            val rawFullText = if (keys.hasNext()) pagesObj.getJSONObject(keys.next()).optString("extract", "") else ""
            if (rawFullText.isBlank()) return fallbackKnowledge(prompt)

            val cleanText = rawFullText.substringBefore("== Referencias ==").trim().take(2400)
            "📚 *${articleTitle.uppercase()}*\n\n$cleanText"
        } catch (_: Exception) {
            fallbackKnowledge(prompt)
        }
    }

    private fun fallbackKnowledge(prompt: String): String {
        return "🧠 *Neo AI Ultra*\n\n" +
               "Recibí tu consulta: *\"$prompt\"*, pero en este instante la red de IA está saturada o sin conexión.\n\n" +
               "Intenta enviar de nuevo en unos segundos, o conecta tu servidor local **Ollama** o clave gratuita de **Groq / Gemini** en el ícono de ⚙️ arriba."
    }
}
