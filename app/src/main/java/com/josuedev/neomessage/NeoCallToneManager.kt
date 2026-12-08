package com.josuedev.neomessage

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

/**
 * Estado reactivo global compartido entre NeoForegroundService, notificaciones y MainActivity.
 * Garantiza que SIEMPRE aparezca la pantalla de CONTESTAR / RECHAZAR sin importar cómo entró la llamada.
 */
object NeoCallStateHolder {
    val incomingCall = mutableStateOf<IncomingCall?>(null)
    val pendingAutoAnswer = mutableStateOf<IncomingCall?>(null)
}

/**
 * 🎵 GESTOR PROFESIONAL DE TONOS DE LLAMADA Y NOTIFICACIONES (CERO DISTORSIÓN, CERO DOBLE TIMBRE)
 * - Singleton sincronizado: garantiza que JAMÁS se encimen dos tonos al mismo tiempo.
 * - Timbre entrante limpio respetando modo Silencio/Vibración del teléfono.
 * - Tono de espera saliente ("tuuuut... tuuuut...") sintetizado con onda senoidal dual-tone pura
 *   estándar telefónica (440 Hz + 480 Hz) con fade-in/fade-out suave (cero chasquidos).
 * - Tonos sutiles de conexión y fin de llamada estilo telefónico / WhatsApp.
 */
object NeoCallToneManager {
    private const val TAG = "NEO_TONES"
    private const val SAMPLE_RATE = 16000

    private val isIncomingRinging = AtomicBoolean(false)
    private val isOutgoingRinging = AtomicBoolean(false)

    private var ringtonePlayer: MediaPlayer? = null
    private var fallbackRingtone: Ringtone? = null
    private var ringbackJob: Job? = null
    private var ringbackTrack: AudioTrack? = null
    private var lastMessageToneAt: Long = 0L

    private val toneScope = CoroutineScope(Dispatchers.IO)

    /**
     * Inicia el timbre de llamada entrante UNA SOLA VEZ (si ya está sonando, no se duplica).
     */
    @Synchronized
    fun startIncomingRingtone(context: Context) {
        if (isIncomingRinging.getAndSet(true)) return
        stopOutgoingRingback()

        val appCtx = context.applicationContext
        try {
            val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val ringerMode = audioManager.ringerMode

            // Vibración suave estilo llamada telefónica normal (si no está en silencio total)
            if (ringerMode != AudioManager.RINGER_MODE_SILENT) {
                startCallVibration(appCtx)
            }

            // Reproducir timbre del sistema solo si el teléfono está en modo Normal
            if (ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

                if (uri != null) {
                    try {
                        val attrs = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()

                        val mp = MediaPlayer().apply {
                            setAudioAttributes(attrs)
                            setDataSource(appCtx, uri)
                            isLooping = true
                            prepare()
                            start()
                        }
                        ringtonePlayer = mp
                    } catch (e: Exception) {
                        Log.w(TAG, "MediaPlayer ringtone fallback: ${e.message}")
                        try {
                            val r = RingtoneManager.getRingtone(appCtx, uri)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                r?.isLooping = true
                            }
                            r?.play()
                            fallbackRingtone = r
                        } catch (_: Exception) {}
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error iniciando ringtone entrante: ${e.message}")
        }
    }

    /**
     * Detiene el timbre de llamada entrante y la vibración inmediatamente.
     */
    @Synchronized
    fun stopIncomingRingtone(context: Context? = null) {
        isIncomingRinging.set(false)
        try {
            ringtonePlayer?.let { mp ->
                try { if (mp.isPlaying) mp.stop() } catch (_: Exception) {}
                try { mp.release() } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        ringtonePlayer = null

        try {
            fallbackRingtone?.stop()
        } catch (_: Exception) {}
        fallbackRingtone = null

        context?.let { stopCallVibration(it.applicationContext) }
    }

    /**
     * Inicia tono de espera de llamada saliente ("tuuuut... pausa... tuuuut...")
     * Onda senoidal pura 440 Hz + 480 Hz (estándar telefónico América/México) con fade suave.
     * Suena por USAGE_VOICE_COMMUNICATION (auricular por defecto, o altavoz si se activa).
     */
    @Synchronized
    fun startOutgoingRingback(context: Context) {
        if (isOutgoingRinging.getAndSet(true)) return
        stopIncomingRingtone(context)

        ringbackJob?.cancel()
        ringbackJob = toneScope.launch {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            } catch (_: Exception) {}

            val tonePcm = generateDualTonePcm(
                freq1 = 440.0,
                freq2 = 480.0,
                durationMs = 1500,
                amplitude = 0.20,
                fadeMs = 30
            )

            var track: AudioTrack? = null
            try {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(3200)

                track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(maxOf(minBuf * 2, tonePcm.size))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                ringbackTrack = track
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.setVolume(1.0f)
                    track.play()

                    val silenceChunk = ByteArray(1600) // 50 ms de silencio limpio
                    while (isActive && isOutgoingRinging.get()) {
                        // 1. Reproducir tono puro 1.5s en bloques pequeños para cancelación instantánea
                        var offset = 0
                        val step = 1600
                        while (offset < tonePcm.size && isActive && isOutgoingRinging.get()) {
                            val count = minOf(step, tonePcm.size - offset)
                            track.write(tonePcm, offset, count)
                            offset += count
                        }
                        if (!isActive || !isOutgoingRinging.get()) break

                        // 2. Pausa limpia de 3.0 segundos (escribiendo silencio para mantener el DSP sin pops)
                        var silenceSteps = 0
                        while (silenceSteps < 60 && isActive && isOutgoingRinging.get()) {
                            track.write(silenceChunk, 0, silenceChunk.size)
                            silenceSteps++
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Ringback detenido: ${e.message}")
            } finally {
                try {
                    track?.pause()
                    track?.flush()
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {}
                if (ringbackTrack === track) ringbackTrack = null
            }
        }
    }

    /**
     * Detiene el tono de espera saliente de forma instantánea.
     */
    @Synchronized
    fun stopOutgoingRingback() {
        isOutgoingRinging.set(false)
        ringbackJob?.cancel()
        ringbackJob = null
        try {
            ringbackTrack?.let { t ->
                try { t.pause(); t.flush(); t.stop() } catch (_: Exception) {}
                try { t.release() } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        ringbackTrack = null
    }

    /**
     * Detiene TODOS los tonos activos (entrante, saliente y vibración).
     */
    fun stopAllTones(context: Context? = null) {
        stopIncomingRingtone(context)
        stopOutgoingRingback()
    }

    /**
     * Tono sutil y cristalino al conectar una llamada (estilo WhatsApp).
     */
    fun playConnectedTone() {
        toneScope.launch {
            val part1 = generateSingleTonePcm(587.33, 75, 0.16, fadeMs = 15) // D5
            val part2 = generateSingleTonePcm(880.0, 110, 0.16, fadeMs = 20) // A5
            val combined = ByteArray(part1.size + part2.size)
            System.arraycopy(part1, 0, combined, 0, part1.size)
            System.arraycopy(part2, 0, combined, part1.size, part2.size)
            playOneShotVoiceTone(combined)
        }
    }

    /**
     * Tono suave descendente al finalizar o colgar una llamada.
     */
    fun playEndedTone() {
        toneScope.launch {
            val part1 = generateSingleTonePcm(523.25, 110, 0.18, fadeMs = 18) // C5
            val gap = ByteArray(1600) // 50ms pausa
            val part2 = generateSingleTonePcm(349.23, 180, 0.18, fadeMs = 25) // F4
            val combined = ByteArray(part1.size + gap.size + part2.size)
            System.arraycopy(part1, 0, combined, 0, part1.size)
            System.arraycopy(gap, 0, combined, part1.size, gap.size)
            System.arraycopy(part2, 0, combined, part1.size + gap.size, part2.size)
            playOneShotVoiceTone(combined)
        }
    }

    /**
     * Tono de mensaje entrante dentro de un chat abierto, con anti-encimamiento (cooldown 1.5s)
     * y respetando modo silencio del teléfono.
     */
    fun playMessageNotificationTone(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastMessageToneAt < 1500L) return
        if (isIncomingRinging.get() || isOutgoingRinging.get() || NeoVoiceCallManager.isInCall()) return
        lastMessageToneAt = now

        try {
            val appCtx = context.applicationContext
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val r = RingtoneManager.getRingtone(appCtx, uri)
            r?.play()
        } catch (_: Exception) {}
    }

    private fun playOneShotVoiceTone(pcm: ByteArray) {
        var track: AudioTrack? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val fmt = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)

            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(maxOf(minBuf, pcm.size))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.write(pcm, 0, pcm.size)
                track.play()
                val durationMs = (pcm.size / 2) * 1000L / SAMPLE_RATE
                Thread.sleep(durationMs + 80L)
            }
        } catch (_: Exception) {
        } finally {
            try { track?.stop(); track?.release() } catch (_: Exception) {}
        }
    }

    private fun generateDualTonePcm(
        freq1: Double,
        freq2: Double,
        durationMs: Int,
        amplitude: Double,
        fadeMs: Int
    ): ByteArray {
        val totalSamples = (SAMPLE_RATE * durationMs) / 1000
        val fadeSamples = ((SAMPLE_RATE * fadeMs) / 1000).coerceAtLeast(1)
        val pcm = ByteArray(totalSamples * 2)
        val twoPi = 2.0 * PI

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = when {
                i < fadeSamples -> i.toDouble() / fadeSamples
                i > totalSamples - fadeSamples -> (totalSamples - i).toDouble() / fadeSamples
                else -> 1.0
            }
            val wave = 0.5 * (sin(twoPi * freq1 * t) + sin(twoPi * freq2 * t))
            val sample = (wave * env * amplitude * 32767.0).toInt().coerceIn(-32767, 32767)
            pcm[i * 2] = (sample and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        return pcm
    }

    private fun generateSingleTonePcm(
        freq: Double,
        durationMs: Int,
        amplitude: Double,
        fadeMs: Int
    ): ByteArray {
        val totalSamples = (SAMPLE_RATE * durationMs) / 1000
        val fadeSamples = ((SAMPLE_RATE * fadeMs) / 1000).coerceAtLeast(1)
        val pcm = ByteArray(totalSamples * 2)
        val twoPi = 2.0 * PI

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = when {
                i < fadeSamples -> i.toDouble() / fadeSamples
                i > totalSamples - fadeSamples -> (totalSamples - i).toDouble() / fadeSamples
                else -> 1.0
            }
            val sample = (sin(twoPi * freq * t) * env * amplitude * 32767.0).toInt().coerceIn(-32767, 32767)
            pcm[i * 2] = (sample and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        return pcm
    }

    private fun startCallVibration(context: Context) {
        try {
            val pattern = longArrayOf(0, 800, 1400)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(pattern, 0)
                }
            }
        } catch (_: Exception) {}
    }

    private fun stopCallVibration(context: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.cancel()
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                v?.cancel()
            }
        } catch (_: Exception) {}
    }
}
