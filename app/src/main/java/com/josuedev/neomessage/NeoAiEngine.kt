package com.josuedev.neomessage

import android.content.Context
import android.util.Log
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
import java.util.regex.Pattern

/**
 * ⚡ MOTOR DE IA SOBERANA PARA INVESTIGACIÓN, DISEÑO Y TAREAS (ESTILO META AI SUPERIOR)
 * - 100% Gratuito, Cero publicidad, Cero costo por tokens.
 * - Modo Diseño Gráfico: Logos, Volantes/Flyers, Stickers e Imágenes con Sana/Flux.
 * - Modo Redacción Mágica: Mejora de mensajes (Formal, Ventas, Ortografía).
 * - Modo Conocimiento Universal: Wikipedia Full Extracts Engine + Recetario Inteligente.
 * - Modo Gemini Flash: Razonamiento avanzado libre con Google AI Studio.
 */
data class AiResult(
    val text: String,
    val imageUrl: String? = null,
    val isImage: Boolean = false,
    val prompt: String = ""
)

object NeoAiEngine {
    private const val TAG = "NEO_AI"
    private const val PREFS_NAME = "neo_ai_prefs"
    private const val KEY_GEMINI_KEY = "gemini_api_key"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun getGeminiKey(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GEMINI_KEY, "") ?: ""
    }

    fun setGeminiKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GEMINI_KEY, key.trim())
            .apply()
    }

    fun isImageGenerationQuery(prompt: String): Boolean {
        val lower = prompt.lowercase().trim()
        return lower.startsWith("/imagine") ||
               lower.startsWith("/diseña") ||
               lower.startsWith("/crea") ||
               lower.startsWith("diseña") ||
               lower.startsWith("dibuja") ||
               lower.startsWith("genera una imagen") ||
               lower.startsWith("crea una imagen") ||
               lower.startsWith("crea un logo") ||
               lower.startsWith("diseña un logo") ||
               lower.startsWith("crea un flyer") ||
               lower.startsWith("diseña un volante") ||
               lower.contains("logo para") ||
               lower.contains("volante para") ||
               lower.contains("flyer para") ||
               lower.contains("haz un dibujo") ||
               lower.contains("genera imagen")
    }

    suspend fun generateDesignOrImage(context: Context, userPrompt: String): AiResult = withContext(Dispatchers.IO) {
        try {
            var clean = userPrompt.trim()
            val prefixes = listOf(
                "/imagine", "/diseña", "/crea", 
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

            val isLogo = userPrompt.lowercase().contains("logo")
            val isFlyer = userPrompt.lowercase().contains("volante") || userPrompt.lowercase().contains("flyer") || userPrompt.lowercase().contains("anuncio") || userPrompt.lowercase().contains("poster")
            val isSticker = userPrompt.lowercase().contains("sticker") || userPrompt.lowercase().contains("pegatina")

            // 1. Traducir al inglés para máxima precisión de generación
            var englishPrompt = translateToEnglish(clean)
            if (englishPrompt.isBlank()) englishPrompt = clean

            // 2. Enriquecer con directivas de diseño gráfico profesional
            val enhancedPrompt = when {
                isLogo -> "$englishPrompt, modern graphic logo design, vector art, minimalist iconic brand, sharp clean lines, 8k resolution, professional branding"
                isFlyer -> "$englishPrompt, commercial advertising poster flyer design, bold typography, eye-catching layout, high resolution graphic design"
                isSticker -> "$englishPrompt, cute die-cut sticker, bold outline contour, vibrant colors, clean isolated background, vector illustration"
                else -> "$englishPrompt, ultra high quality, photorealistic, vibrant colors, detailed, 8k resolution"
            }

            val encoded = URLEncoder.encode(enhancedPrompt, "UTF-8")
            val imageUrl = "https://image.pollinations.ai/prompt/$encoded?model=sana"

            val caption = when {
                isLogo -> "🎨 *Logo Diseñado por NeoAI*\nConcepto: \"$clean\"\nListo para compartir o usar en tu marca."
                isFlyer -> "📢 *Volante Publicitario Creado por NeoAI*\nCampaña: \"$clean\"\nListo para imprimir o publicar en redes."
                isSticker -> "🏷️ *Sticker Personalizado NeoAI*\nIdea: \"$clean\""
                else -> "✨ *Diseño Creado por NeoAI*\nIdea: \"$clean\""
            }

            AiResult(
                text = caption,
                imageUrl = imageUrl,
                isImage = true,
                prompt = clean
            )
        } catch (e: Exception) {
            Log.e(TAG, "Image generation error: ${e.message}")
            AiResult(
                text = "⚠️ No fue posible generar la imagen en este momento. Por favor intenta con otra descripción.",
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
                val sb = java.lang.StringBuilder()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val p = parts.optJSONArray(i)
                        if (p != null) {
                            sb.append(p.optString(0, ""))
                        }
                    }
                }
                sb.toString().trim()
            } else {
                text
            }
        } catch (e: Exception) {
            text
        }
    }

    suspend fun improveDraftText(context: Context, originalText: String, style: String): String = withContext(Dispatchers.IO) {
        if (originalText.isBlank()) return@withContext originalText

        val geminiKey = getGeminiKey(context)
        val instruction = when (style.uppercase()) {
            "FORMAL" -> "Reescribe el siguiente mensaje en tono muy formal, elegante, respetuoso y profesional para un cliente o jefe importante: \"$originalText\". Devuelve ÚNICAMENTE el texto final redactado, sin explicaciones, sin saludos extras, ni comillas."
            "VENTAS" -> "Reescribe el siguiente mensaje como un experto en ventas y persuasión comercial (llamativo, convincente, que invite a la compra inmediata): \"$originalText\". Devuelve ÚNICAMENTE el texto final redactado, sin explicaciones ni comillas."
            "ORTOGRAFIA" -> "Corrige la ortografía, acentuación, puntuación y gramática del siguiente mensaje manteniendo exactamente la misma idea natural: \"$originalText\". Devuelve ÚNICAMENTE el texto corregido sin explicaciones ni comillas."
            else -> "Mejora la redacción de este mensaje para que sea muy claro, amigable y bien escrito: \"$originalText\". Devuelve ÚNICAMENTE el texto mejorado sin comillas."
        }

        if (geminiKey.isNotEmpty()) {
            val res = queryGeminiRaw(geminiKey, instruction)
            if (!res.isNullOrBlank()) return@withContext res.trim()
        }

        return@withContext enhanceTextLocally(originalText, style)
    }

    private fun enhanceTextLocally(text: String, style: String): String {
        var res = text.trim()
        if (res.isEmpty()) return res
        // Capitalizar primera letra
        res = res.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        // Asegurar punto final
        if (!res.endsWith(".") && !res.endsWith("!") && !res.endsWith("?")) res += "."

        return when (style.uppercase()) {
            "FORMAL" -> "Estimado(a), le informo cordialmente: $res Quedo a sus órdenes para cualquier detalle."
            "VENTAS" -> "¡Gran oportunidad! 🌟 $res ¡Aprovecha hoy mismo antes de que se agote!"
            "ORTOGRAFIA" -> res
            else -> res
        }
    }

    suspend fun queryAiDetailed(context: Context, userPrompt: String): AiResult = withContext(Dispatchers.IO) {
        val cleanPrompt = userPrompt.trim()
        if (cleanPrompt.isBlank()) return@withContext AiResult("Por favor escribe una consulta o tema para investigar.")

        // 1. Detectar si el usuario pide diseñar o crear una imagen/logo/volante
        if (isImageGenerationQuery(cleanPrompt)) {
            return@withContext generateDesignOrImage(context, cleanPrompt)
        }

        // 2. Detectar si el usuario está pidiendo una receta de cocina
        if (NeoRecipeBook.isRecipeQuery(cleanPrompt)) {
            val geminiKey = getGeminiKey(context)
            if (geminiKey.isNotEmpty()) {
                val geminiRecipe = queryGemini(geminiKey, "Dame la receta completa y auténtica de: $cleanPrompt. Incluye: 1. Tiempo y porciones, 2. Lista completa de ingredientes con cantidades exactas, 3. Preparación paso a paso numerada y muy detallada, 4. Consejos y secretos del chef para el mejor sabor.")
                if (!geminiRecipe.isNullOrBlank()) {
                    return@withContext AiResult(geminiRecipe)
                }
            }
            val recipe = NeoRecipeBook.findRecipe(cleanPrompt)
            return@withContext AiResult(NeoRecipeBook.formatRecipeResponse(recipe))
        }

        val geminiKey = getGeminiKey(context)

        // 3. Si el usuario configuró su clave gratuita de Gemini, usamos Gemini Flash
        if (geminiKey.isNotEmpty()) {
            val geminiResult = queryGemini(geminiKey, cleanPrompt)
            if (geminiResult != null && geminiResult.isNotBlank()) {
                return@withContext AiResult(geminiResult)
            }
        }

        // 4. Si no hay clave de Gemini o falló, usamos el motor enciclopédico de investigación COMPLETA
        return@withContext AiResult(queryUniversalKnowledge(cleanPrompt))
    }

    suspend fun queryAi(context: Context, userPrompt: String): String = withContext(Dispatchers.IO) {
        val res = queryAiDetailed(context, userPrompt)
        if (res.isImage && res.imageUrl != null) {
            "[Media] ${res.imageUrl}\n${res.text}"
        } else {
            res.text
        }
    }

    fun queryGeminiRaw(apiKey: String, instruction: String): String? {
        return try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-1.5-flash:generateContent?key=$apiKey"
            val jsonPayload = JSONObject().apply {
                val contents = JSONArray()
                val contentObj = JSONObject()
                val parts = JSONArray()
                val partObj = JSONObject()
                partObj.put("text", instruction)
                parts.put(partObj)
                contentObj.put("parts", parts)
                contents.put(contentObj)
                put("contents", contents)
            }

            val body = jsonPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            val request = Request.Builder().url(url).post(body).build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) return null

            val resStr = response.body?.string() ?: return null
            val resObj = JSONObject(resStr)
            val candidates = resObj.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return null
            val partsArr = content.optJSONArray("parts") ?: return null
            if (partsArr.length() == 0) return null
            partsArr.getJSONObject(0).optString("text", "")
        } catch (e: Exception) {
            Log.e(TAG, "Gemini raw error: ${e.message}")
            null
        }
    }

    /**
     * Consulta el modelo Gemini 1.5 Flash de Google AI Studio (Capa gratuita oficial)
     */
    private fun queryGemini(apiKey: String, prompt: String): String? {
        return try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-1.5-flash:generateContent?key=$apiKey"
            val jsonPayload = JSONObject().apply {
                val contents = JSONArray()
                val contentObj = JSONObject()
                val parts = JSONArray()
                val partObj = JSONObject()
                partObj.put("text", "Eres Neo AI, un asistente de inteligencia artificial avanzado para educación, tareas escolares, ciencia, historia, redacción y resolución de dudas. Responde en español de forma completa, exhaustiva, muy clara y estructurada con viñetas y títulos en negritas cuando sea conveniente.\n\nPregunta: $prompt")
                parts.put(partObj)
                contentObj.put("parts", parts)
                contents.put(contentObj)
                put("contents", contents)
            }

            val body = jsonPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            val request = Request.Builder().url(url).post(body).build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) return null

            val resStr = response.body?.string() ?: return null
            val resObj = JSONObject(resStr)
            val candidates = resObj.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return null
            val partsArr = content.optJSONArray("parts") ?: return null
            if (partsArr.length() == 0) return null
            partsArr.getJSONObject(0).optString("text", "")
        } catch (e: Exception) {
            Log.e(TAG, "Gemini error: ${e.message}")
            null
        }
    }

    /**
     * Motor de investigación enciclopédica COMPLETA y exhaustiva
     * Extrae el contenido completo, antecedentes, desarrollo y conclusiones.
     */
    private fun queryUniversalKnowledge(prompt: String): String {
        try {
            // Limpiar palabras comunes de pregunta
            var searchTerms = prompt.lowercase()
                .replace("¿", "")
                .replace("?", "")
                .replace("que es", "")
                .replace("qué es", "")
                .replace("quien fue", "")
                .replace("quién fue", "")
                .replace("quien era", "")
                .replace("quién era", "")
                .replace("como funciona", "")
                .replace("cómo funciona", "")
                .replace("explicame", "")
                .replace("explícame", "")
                .replace("dime sobre", "")
                .replace("investiga", "")
                .replace("investigacion de", "")
                .replace("investigación de", "")
                .replace("historia de", "")
                .replace("significado de", "")
                .trim()

            if (searchTerms.isBlank()) searchTerms = prompt.trim()

            // 1. Buscar títulos relevantes en Wikipedia
            val encodedQuery = URLEncoder.encode(searchTerms, "UTF-8")
            val searchUrl = "https://es.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encodedQuery&format=json&utf8=1"
            val searchReq = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "NeoMessageAI/2.0 (Android; Sovereign)")
                .build()

            val searchRes = httpClient.newCall(searchReq).execute()
            if (!searchRes.isSuccessful) return fallbackKnowledge(prompt)

            val searchJson = JSONObject(searchRes.body?.string() ?: "")
            val queryObj = searchJson.optJSONObject("query")
            val searchArr = queryObj?.optJSONArray("search")

            if (searchArr == null || searchArr.length() == 0) {
                return fallbackKnowledge(prompt)
            }

            // Tomar el mejor resultado
            val topHit = searchArr.getJSONObject(0)
            val articleTitle = topHit.getString("title")

            // 2. OBTENER EXTRACTO COMPLETO Y EXHAUSTIVO (prop=extracts&explaintext=1)
            val fullExtractUrl = "https://es.wikipedia.org/w/api.php?action=query&prop=extracts&explaintext=1&titles=${URLEncoder.encode(articleTitle, "UTF-8")}&format=json&utf8=1"
            val fullExtractReq = Request.Builder()
                .url(fullExtractUrl)
                .header("User-Agent", "NeoMessageAI/2.0 (Android; Sovereign)")
                .build()

            val fullExtractRes = httpClient.newCall(fullExtractReq).execute()
            if (!fullExtractRes.isSuccessful) {
                return fallbackKnowledge(prompt)
            }

            val fullJson = JSONObject(fullExtractRes.body?.string() ?: "")
            val pagesObj = fullJson.optJSONObject("query")?.optJSONObject("pages") ?: return fallbackKnowledge(prompt)

            var rawFullText = ""
            val keys = pagesObj.keys()
            if (keys.hasNext()) {
                val pageKey = keys.next()
                rawFullText = pagesObj.getJSONObject(pageKey).optString("extract", "")
            }

            if (rawFullText.isBlank()) {
                val rawSnippet = topHit.optString("snippet", "").replace("<[^>]*>".toRegex(), "")
                return "📚 *${articleTitle}*\n\n$rawSnippet"
            }

            // 3. PROCESAR Y ESTRUCTURAR EL TEXTO COMPLETO
            val structuredContent = processFullArticle(articleTitle, rawFullText)
            return structuredContent

        } catch (e: Exception) {
            Log.e(TAG, "Knowledge search error: ${e.message}")
            return fallbackKnowledge(prompt)
        }
    }

    /**
     * Procesa y limpia el extracto completo en una investigación estructurada y completa
     */
    private fun processFullArticle(title: String, rawText: String): String {
        var text = rawText

        // Descartar apéndices irrelevantes de referencias y enlaces externos
        val stopSections = listOf(
            "== Véase también ==",
            "== Referencias ==",
            "== Enlaces externos ==",
            "== Bibliografía ==",
            "== Notas =="
        )
        for (stop in stopSections) {
            if (text.contains(stop)) {
                text = text.substringBefore(stop)
            }
        }

        // Formatear encabezados de subsecciones: === Subsección === -> 🔹 **Subsección**
        text = text.replace("===\\s*([^=]+?)\\s*===".toRegex(), "\n🔹 **$1**\n")

        // Formatear encabezados principales: == Sección == -> 📌 **Sección**
        text = text.replace("==\\s*([^=]+?)\\s*==".toRegex(), "\n\n📌 **$1**\n")

        // Reducir saltos de línea excesivos
        text = text.replace("\n{3,}".toRegex(), "\n\n").trim()

        // Si es muy extenso, limitarlo inteligentemente a unos 3,200 caracteres en un corte limpio
        if (text.length > 3200) {
            val cutIndex = text.lastIndexOf('\n', 3200)
            text = if (cutIndex > 2200) {
                text.substring(0, cutIndex) + "\n\n_(Investigación completa estructurada para lectura rápida)_"
            } else {
                text.substring(0, 3200) + "...\n\n_(Investigación completa estructurada para lectura rápida)_"
            }
        }

        val sb = StringBuilder("📚 *INVESTIGACIÓN COMPLETA: ${title.uppercase()}*\n\n")
        sb.append(text)
        sb.append("\n\n💡 *Neo AI Tip:* Puedes preguntarme sobre algún personaje específico, fechas clave, antecedentes o fórmulas relacionadas.")
        return sb.toString()
    }

    private fun fallbackKnowledge(prompt: String): String {
        return "🧠 *Neo AI - Asistente de Investigación*\n\n" +
               "He recibido tu consulta: *\"$prompt\"*.\n\n" +
               "Puedo ayudarte a investigar cualquier tema escolar, científico, histórico, biológico o culinario.\n" +
               "👉 Para investigar, intenta consultar por el tema exacto (ej: *\"Fotosíntesis\"*, *\"Albert Einstein\"*, *\"Revolución Mexicana\"*, *\"Agujeros Negros\"*).\n" +
               "👉 Para recetas, escribe: *\"Receta de pozole\"*, *\"Cómo hacer arroz rojo\"*, *\"Receta de enchiladas verdes\"*, etc.\n\n" +
               "✨ _Opcional: Si deseas respuestas creativas ilimitadas como ChatGPT para redacción libre, puedes ingresar tu clave gratuita de Google Gemini en el ícono de la llave arriba a la derecha._"
    }
}
