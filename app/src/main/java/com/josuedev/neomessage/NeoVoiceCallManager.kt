package com.josuedev.neomessage

import android.content.Context
import android.media.*
import android.os.Build
import android.os.Process
import android.util.Log
import kotlinx.coroutines.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * ⚡ MOTOR VOIP & VIDEO HD P2P DIRECTO (CALIDAD TELEFÓNICA / WHATSAPP)
 * - Frames precisos de 20 ms (16 kHz Wideband HD Voice, 640 bytes PCM16).
 * - Jitter Buffer dedicado en hilo THREAD_PRIORITY_URGENT_AUDIO (cero cortes, cero bloqueo UI).
 * - Procesamiento DSP limpio: Filtro Pasa-Altos (85 Hz) + Limitador Suave (Soft Limiter tanh)
 *   para CERO distorsión / CERO clipping digital.
 * - Cancelación de eco, supresión de ruido y control automático de ganancia por hardware.
 * - Enrutamiento de audio profesional (Android 12+ setCommunicationDevice + Bluetooth/Audífonos/Auricular/Altavoz).
 * - AudioFocus oficial para pausar música/videos durante la llamada.
 */
object NeoVoiceCallManager {
    private const val TAG = "NEO_VOIP"
    private const val SAMPLE_RATE = 16000
    private const val CHANNEL_IN = AudioFormat.CHANNEL_IN_MONO
    private const val CHANNEL_OUT = AudioFormat.CHANNEL_OUT_MONO
    private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    private const val FRAME_SAMPLES = 320 // 20 ms exactos a 16 kHz
    private const val FRAME_BYTES = FRAME_SAMPLES * 2 // 640 bytes PCM 16-bit
    private const val UDP_PORT = 3088

    private val isCallActive = AtomicBoolean(false)
    @Volatile private var isMuted = false
    @Volatile private var isSpeaker = false
    @Volatile private var hasHardwareAec = false

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var udpSocket: DatagramSocket? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private var jobRecord: Job? = null
    private var jobUdpReceive: Job? = null
    private var jobPlayback: Job? = null
    private var jobHolePunch: Job? = null

    private val playbackQueue = ArrayBlockingQueue<ByteArray>(8)

    var onAudioChunkCaptured: ((ByteArray) -> Unit)? = null
    var onRemoteVideoFrameReceived: ((ByteArray) -> Unit)? = null
    var onLocalEndpointDiscovered: ((Map<String, Any>) -> Unit)? = null
    var onRemoteAudioReceived: (() -> Unit)? = null

    private val peerEndpoints = CopyOnWriteArraySet<InetSocketAddress>()
    @Volatile private var lockedPeerAddress: InetSocketAddress? = null
    @Volatile private var lastDirectUdpPacketAt = 0L

    @Volatile private var lastRemoteVoiceAt = 0L
    @Volatile private var lastRemoteRms = 0.0
    @Volatile private var smoothMicGain = 1.0f

    // Estado del filtro pasa-altos de 1er orden (85 Hz @ 16 kHz) para limpiar zumbidos/viento
    private var hpfPrevInput = 0.0
    private var hpfPrevOutput = 0.0

    private var echoCanceler: android.media.audiofx.AcousticEchoCanceler? = null
    private var noiseSuppressor: android.media.audiofx.NoiseSuppressor? = null
    private var gainControl: android.media.audiofx.AutomaticGainControl? = null
    private val localAddresses = mutableSetOf<String>()

    fun isInCall(): Boolean = isCallActive.get()

    /**
     * Indica si la conexión directa P2P UDP entre los teléfonos está activa (0 gasto en Firebase)
     */
    fun isDirectP2pActive(): Boolean {
        return System.currentTimeMillis() - lastDirectUdpPacketAt < 4500L
    }

    /**
     * Registra las direcciones IP:Puerto (pública STUN y local WiFi) del otro teléfono recibidas en el aviso de Firebase
     */
    fun registerPeerEndpoints(pubIp: String?, pubPort: Int, locIp: String?, locPort: Int) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (!locIp.isNullOrBlank() && locPort > 0 && !localAddresses.contains(locIp)) {
                    peerEndpoints.add(InetSocketAddress(InetAddress.getByName(locIp), locPort))
                }
            } catch (_: Exception) {}
            try {
                if (!pubIp.isNullOrBlank() && pubPort > 0 && !localAddresses.contains(pubIp)) {
                    peerEndpoints.add(InetSocketAddress(InetAddress.getByName(pubIp), pubPort))
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Envía un cuadro de video JPEG directamente por UDP P2P (sin pasar por Firebase)
     */
    fun sendVideoFrameUdp(jpegBytes: ByteArray) {
        if (!isCallActive.get() || udpSocket == null || jpegBytes.isEmpty() || jpegBytes.size > 60000) return
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val packetBytes = ByteArray(jpegBytes.size + 4)
                packetBytes[0] = 'V'.code.toByte()
                packetBytes[1] = 'I'.code.toByte()
                packetBytes[2] = 'D'.code.toByte()
                packetBytes[3] = 0
                System.arraycopy(jpegBytes, 0, packetBytes, 4, jpegBytes.size)
                sendRawUdpToPeers(packetBytes, packetBytes.size, includeBroadcast = false)
            } catch (_: Exception) {}
        }
    }

    private fun sendRawUdpToPeers(data: ByteArray, length: Int, includeBroadcast: Boolean = true) {
        val sock = udpSocket ?: return
        val locked = lockedPeerAddress
        if (locked != null && isDirectP2pActive()) {
            try {
                sock.send(DatagramPacket(data, length, locked.address, locked.port))
                return
            } catch (_: Exception) {}
        }
        for (ep in peerEndpoints) {
            try {
                sock.send(DatagramPacket(data, length, ep.address, ep.port))
            } catch (_: Exception) {}
        }
        if (includeBroadcast && peerEndpoints.isEmpty()) {
            try {
                sock.send(DatagramPacket(data, length, InetAddress.getByName("255.255.255.255"), UDP_PORT))
            } catch (_: Exception) {}
        }
    }

    /**
     * Consulta STUN RFC 5389 gratuita de Google sobre el mismo DatagramSocket para abrir el NAT y obtener IP:Puerto público
     */
    private fun queryStunPublicEndpoint(sock: DatagramSocket): Pair<String, Int>? {
        val stunServers = listOf("stun.l.google.com" to 19302, "stun1.l.google.com" to 19302)
        for ((host, port) in stunServers) {
            try {
                val req = ByteArray(20)
                req[0] = 0x00
                req[1] = 0x01 // Binding Request
                req[2] = 0x00
                req[3] = 0x00
                req[4] = 0x21
                req[5] = 0x12
                req[6] = 0xA4.toByte()
                req[7] = 0x42
                val txId = ByteArray(12)
                SecureRandom().nextBytes(txId)
                System.arraycopy(txId, 0, req, 8, 12)

                val serverAddr = InetAddress.getByName(host)
                sock.send(DatagramPacket(req, req.size, serverAddr, port))

                val respBuf = ByteArray(512)
                val respPkt = DatagramPacket(respBuf, respBuf.size)
                val prevTimeout = sock.soTimeout
                sock.soTimeout = 1200
                try {
                    sock.receive(respPkt)
                    val len = respPkt.length
                    if (len >= 20 && respBuf[0] == 0x01.toByte() && respBuf[1] == 0x01.toByte()) {
                        var idx = 20
                        while (idx + 4 <= len) {
                            val attrType = ((respBuf[idx].toInt() and 0xFF) shl 8) or (respBuf[idx + 1].toInt() and 0xFF)
                            val attrLen = ((respBuf[idx + 2].toInt() and 0xFF) shl 8) or (respBuf[idx + 3].toInt() and 0xFF)
                            idx += 4
                            if (idx + attrLen > len) break
                            if ((attrType == 0x0020 || attrType == 0x0001) && attrLen >= 8) {
                                val family = respBuf[idx + 1].toInt() and 0xFF
                                if (family == 0x01) {
                                    val rawPort = ((respBuf[idx + 2].toInt() and 0xFF) shl 8) or (respBuf[idx + 3].toInt() and 0xFF)
                                    val mappedPort = if (attrType == 0x0020) rawPort xor 0x2112 else rawPort
                                    val ipBytes = ByteArray(4)
                                    val cookie = byteArrayOf(0x21, 0x12, 0xA4.toByte(), 0x42)
                                    for (b in 0..3) {
                                        ipBytes[b] = if (attrType == 0x0020) (respBuf[idx + 4 + b].toInt() xor cookie[b].toInt()).toByte() else respBuf[idx + 4 + b]
                                    }
                                    val ipStr = InetAddress.getByAddress(ipBytes).hostAddress ?: ""
                                    if (ipStr.isNotBlank() && mappedPort > 0) {
                                        return ipStr to mappedPort
                                    }
                                }
                            }
                            idx += (attrLen + 3) and -4
                        }
                    }
                } finally {
                    sock.soTimeout = prevTimeout
                }
            } catch (_: Exception) {}
        }
        return null
    }

    /**
     * Procesa captura de micrófono: Filtro Pasa-Altos (85 Hz) + ganancia suave sin saturación (soft limiter tanh).
     */
    private fun processMicFrame(buffer: ByteArray, length: Int, targetGain: Float): ByteArray {
        val out = ByteArray(length)
        // alpha = RC / (RC + dt), fc = 85 Hz @ 16 kHz -> alpha ≈ 0.967
        val alpha = 0.967
        var g = smoothMicGain
        val step = (targetGain - g) / (length / 2).coerceAtLeast(1)

        var i = 0
        while (i < length - 1) {
            val raw = ((buffer[i + 1].toInt()) shl 8) or (buffer[i].toInt() and 0xFF)
            val x = raw.toDouble()
            // High-pass filter (elimina zumbido grave y DC offset)
            val y = alpha * (hpfPrevOutput + x - hpfPrevInput)
            hpfPrevInput = x
            hpfPrevOutput = y

            g += step
            val normalized = (y * g) / 32768.0
            // Soft limiter (evita hard clipping / distorsión digital)
            val limited = if (kotlin.math.abs(normalized) > 0.85) {
                tanh(normalized)
            } else {
                normalized
            }
            val sample = (limited * 32767.0).toInt().coerceIn(-32767, 32767)
            out[i] = (sample and 0xFF).toByte()
            out[i + 1] = ((sample shr 8) and 0xFF).toByte()
            i += 2
        }
        smoothMicGain = targetGain
        return out
    }

    /**
     * Procesa reproducción remota con limitador suave (cero saturación) y ganancia natural limpia (1.0x).
     */
    private fun processPlaybackFrame(buffer: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length)
        val gain = if (isSpeaker) 1.0f else 1.15f
        var i = 0
        while (i < length - 1) {
            val raw = ((buffer[i + 1].toInt()) shl 8) or (buffer[i].toInt() and 0xFF)
            val normalized = (raw * gain) / 32768.0
            val limited = if (kotlin.math.abs(normalized) > 0.88) {
                tanh(normalized)
            } else {
                normalized
            }
            val sample = (limited * 32767.0).toInt().coerceIn(-32767, 32767)
            out[i] = (sample and 0xFF).toByte()
            out[i + 1] = ((sample shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private fun pcmRms(buffer: ByteArray, length: Int): Double {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i < length - 1) {
            val sample = ((buffer[i + 1].toInt()) shl 8) or (buffer[i].toInt() and 0xFF)
            sum += sample.toDouble() * sample
            count++
            i += 2
        }
        return if (count == 0) 0.0 else sqrt(sum / count)
    }

    private fun registerRemotePlayback(data: ByteArray, length: Int) {
        val rms = pcmRms(data, length)
        if (rms > 450.0) {
            lastRemoteVoiceAt = System.currentTimeMillis()
            lastRemoteRms = rms
        }
    }

    private fun loadLocalAddresses(): String {
        localAddresses.clear()
        var bestLanIp = ""
        try {
            java.net.NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { ni ->
                ni.inetAddresses?.toList()?.forEach { addr ->
                    addr.hostAddress?.let { ip ->
                        localAddresses.add(ip)
                        if (addr is Inet4Address && !addr.isLoopbackAddress && bestLanIp.isEmpty()) {
                            bestLanIp = ip
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return bestLanIp
    }

    private fun requestCallAudioFocus(audioManager: AudioManager) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { }
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                )
            }
        } catch (_: Exception) {}
    }

    private fun abandonCallAudioFocus(audioManager: AudioManager) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (_: Exception) {}
    }

    private fun applyAudioRouting(audioManager: AudioManager, speaker: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val targetDevice = if (speaker) {
                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                } else {
                    // Prioridad telefónica normal: Audífonos Bluetooth / Cable -> Auricular de oído
                    devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
                if (targetDevice != null) {
                    audioManager.setCommunicationDevice(targetDevice)
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = speaker
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = speaker
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio routing fallback: ${e.message}")
            try {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = speaker
            } catch (_: Exception) {}
        }
    }

    fun startCall(context: Context, targetIp: String = "255.255.255.255", isSpeakerphone: Boolean = false) {
        if (isCallActive.getAndSet(true)) return

        isSpeaker = isSpeakerphone
        isMuted = false
        hasHardwareAec = false
        smoothMicGain = 1.0f
        hpfPrevInput = 0.0
        hpfPrevOutput = 0.0
        peerEndpoints.clear()
        playbackQueue.clear()
        lockedPeerAddress = null
        lastDirectUdpPacketAt = 0L

        val appCtx = context.applicationContext
        try {
            val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            requestCallAudioFocus(audioManager)
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isMicrophoneMute = false
            applyAudioRouting(audioManager, isSpeaker)

            // Respetar volumen del usuario; solo ajustar si estaba en 0
            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            val maxVoice = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            if (currentVol <= 0 && maxVoice > 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, (maxVoice * 0.70f).toInt().coerceAtLeast(1), 0)
            }
        } catch (_: Exception) {}

        val myLanIp = loadLocalAddresses()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val minBufRecord = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_IN, AUDIO_FORMAT).coerceAtLeast(FRAME_BYTES * 4)
                val minBufTrack = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_OUT, AUDIO_FORMAT).coerceAtLeast(FRAME_BYTES * 4)

                // 1. INICIALIZAR RECEPTOR DE AUDIO HD (BAJA LATENCIA)
                try {
                    val audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()

                    val audioFormatObj = AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(CHANNEL_OUT)
                        .setEncoding(AUDIO_FORMAT)
                        .build()

                    val trackBuilder = AudioTrack.Builder()
                        .setAudioAttributes(audioAttributes)
                        .setAudioFormat(audioFormatObj)
                        .setBufferSizeInBytes(maxOf(minBufTrack * 2, FRAME_BYTES * 6))
                        .setTransferMode(AudioTrack.MODE_STREAM)

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    }

                    audioTrack = trackBuilder.build()

                    if (audioTrack?.state == AudioTrack.STATE_INITIALIZED) {
                        try { audioTrack?.setVolume(1.0f) } catch (_: Exception) {}
                        audioTrack?.play()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "AudioTrack init error: ${e.message}")
                }

                // 2. INICIALIZAR GRABADOR DE AUDIO CON CANCELACIÓN DE ECO, SUPRESIÓN DE RUIDO Y AGC POR HARDWARE
                try {
                    audioRecord = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        SAMPLE_RATE,
                        CHANNEL_IN,
                        AUDIO_FORMAT,
                        maxOf(minBufRecord * 2, FRAME_BYTES * 6)
                    )

                    if (audioRecord?.state == AudioRecord.STATE_INITIALIZED) {
                        val sessionId = audioRecord!!.audioSessionId
                        try {
                            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                                echoCanceler = android.media.audiofx.AcousticEchoCanceler.create(sessionId)?.apply {
                                    enabled = true
                                    hasHardwareAec = enabled
                                }
                            }
                        } catch (_: Exception) {}
                        try {
                            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                                noiseSuppressor = android.media.audiofx.NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                            }
                        } catch (_: Exception) {}
                        try {
                            if (android.media.audiofx.AutomaticGainControl.isAvailable()) {
                                gainControl = android.media.audiofx.AutomaticGainControl.create(sessionId)?.apply { enabled = true }
                            }
                        } catch (_: Exception) {}
                        audioRecord?.startRecording()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "AudioRecord init error: ${e.message}")
                }

                // 3. SOCKET UDP P2P + DESCUBRIMIENTO STUN
                udpSocket = try {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        bind(InetSocketAddress(UDP_PORT))
                        broadcast = true
                    }
                } catch (_: Exception) {
                    try { DatagramSocket().apply { broadcast = true } } catch (_: Exception) { null }
                }

                val localPort = udpSocket?.localPort ?: UDP_PORT
                val stunRes = udpSocket?.let { queryStunPublicEndpoint(it) }
                val endpointMap = mutableMapOf<String, Any>(
                    "locIp" to myLanIp,
                    "locPort" to localPort,
                    "ts" to System.currentTimeMillis()
                )
                if (stunRes != null) {
                    endpointMap["pubIp"] = stunRes.first
                    endpointMap["pubPort"] = stunRes.second
                }
                onLocalEndpointDiscovered?.invoke(endpointMap)

                // HILO 0: HOLE-PUNCHING KEEP-ALIVE UDP DIRECTO CADA 800ms
                jobHolePunch = launch {
                    val ping = byteArrayOf('P'.code.toByte(), '2'.code.toByte(), 'P'.code.toByte(), '0'.code.toByte())
                    while (isCallActive.get()) {
                        sendRawUdpToPeers(ping, ping.size, includeBroadcast = true)
                        delay(800)
                    }
                }

                // HILO 1: REPRODUCTOR DEDICADO (JITTER BUFFER EN PRIORIDAD URGENT AUDIO)
                jobPlayback = launch {
                    try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Exception) {}
                    while (isCallActive.get()) {
                        try {
                            val chunk = playbackQueue.poll(50, TimeUnit.MILLISECONDS)
                            if (chunk != null && chunk.isNotEmpty()) {
                                val clean = processPlaybackFrame(chunk, chunk.size)
                                registerRemotePlayback(clean, clean.size)
                                audioTrack?.write(clean, 0, clean.size)
                            }
                        } catch (_: Exception) {}
                    }
                }

                // HILO 2: CAPTURA DE MICRÓFONO EN FRAMES EXACTOS DE 20 ms (640 BYTES)
                jobRecord = launch {
                    try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Exception) {}
                    val buffer = ByteArray(FRAME_BYTES)
                    val fbAccum = ByteArray(FRAME_BYTES * 3) // 60 ms para respaldo Firebase (menos peticiones, más fluido)
                    var fbAccumLen = 0

                    while (isCallActive.get()) {
                        val rec = audioRecord
                        if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED && rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            val read = rec.read(buffer, 0, FRAME_BYTES)
                            if (read > 0 && !isMuted) {
                                // Ducking suave SOLO si el dispositivo carece de AEC por hardware y está en altavoz
                                var targetGain = 1.0f
                                if (!hasHardwareAec && isSpeaker) {
                                    val remoteActive = System.currentTimeMillis() - lastRemoteVoiceAt < 280L
                                    if (remoteActive) {
                                        val micRms = pcmRms(buffer, read)
                                        if (micRms < lastRemoteRms * 0.75) {
                                            targetGain = 0.25f
                                        }
                                    }
                                }

                                val cleanMic = processMicFrame(buffer, read, targetGain)

                                // Enviar directo por UDP P2P cada 20 ms (voz HD fluida)
                                sendRawUdpToPeers(cleanMic, read, includeBroadcast = true)

                                // Respaldo ligero Firebase agrupado en 60 ms solo si UDP directo aún no engancha
                                if (!isDirectP2pActive()) {
                                    if (fbAccumLen + read <= fbAccum.size) {
                                        System.arraycopy(cleanMic, 0, fbAccum, fbAccumLen, read)
                                        fbAccumLen += read
                                    }
                                    if (fbAccumLen >= fbAccum.size) {
                                        val copy = fbAccum.copyOf(fbAccumLen)
                                        fbAccumLen = 0
                                        onAudioChunkCaptured?.invoke(copy)
                                    }
                                } else {
                                    fbAccumLen = 0
                                }
                            }
                        } else {
                            delay(30)
                        }
                    }
                }

                // HILO 3: RECEPCIÓN UDP DIRECTA (AUDIO Y VIDEO P2P)
                jobUdpReceive = launch {
                    val receiveBuffer = ByteArray(65507)
                    val receivePacket = DatagramPacket(receiveBuffer, receiveBuffer.size)

                    while (isCallActive.get()) {
                        try {
                            if (udpSocket != null) {
                                udpSocket?.receive(receivePacket)
                                val len = receivePacket.length
                                val senderAddr = receivePacket.address
                                val senderPort = receivePacket.port
                                val fromSelf = senderAddr?.let { addr ->
                                    addr.isLoopbackAddress || localAddresses.contains(addr.hostAddress)
                                } ?: false

                                if (len > 0 && !fromSelf && senderAddr != null) {
                                    lastDirectUdpPacketAt = System.currentTimeMillis()
                                    lockedPeerAddress = InetSocketAddress(senderAddr, senderPort)

                                    val d = receivePacket.data
                                    if (len == 4 && d[0] == 'P'.code.toByte() && d[1] == '2'.code.toByte() && d[2] == 'P'.code.toByte()) {
                                        if (d[3] == '0'.code.toByte()) {
                                            val pong = byteArrayOf('P'.code.toByte(), '2'.code.toByte(), 'P'.code.toByte(), '1'.code.toByte())
                                            try { udpSocket?.send(DatagramPacket(pong, pong.size, senderAddr, senderPort)) } catch (_: Exception) {}
                                        }
                                    } else if (len > 4 && d[0] == 'V'.code.toByte() && d[1] == 'I'.code.toByte() && d[2] == 'D'.code.toByte() && d[3] == 0.toByte()) {
                                        val jpegBytes = ByteArray(len - 4)
                                        System.arraycopy(d, 4, jpegBytes, 0, len - 4)
                                        onRemoteVideoFrameReceived?.invoke(jpegBytes)
                                    } else {
                                        onRemoteAudioReceived?.invoke()
                                        enqueuePlayback(d.copyOf(len))
                                    }
                                }
                            } else {
                                delay(80)
                            }
                        } catch (_: Exception) {}
                    }
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error iniciando VoIP: ${e.message}", e)
            }
        }
    }

    private fun enqueuePlayback(chunk: ByteArray) {
        if (!isCallActive.get() || chunk.isEmpty()) return
        // Si el jitter buffer se llena, descartamos el paquete más antiguo para evitar latencia acumulada
        while (!playbackQueue.offer(chunk)) {
            playbackQueue.poll()
        }
    }

    /**
     * Encola audio recibido por respaldo Firebase SIN bloquear el hilo principal (UI).
     */
    fun playAudioChunk(data: ByteArray) {
        if (!isCallActive.get() || data.isEmpty()) return
        onRemoteAudioReceived?.invoke()
        enqueuePlayback(data)
    }

    fun setMute(mute: Boolean) {
        isMuted = mute
    }

    fun setSpeaker(context: Context, speaker: Boolean) {
        isSpeaker = speaker
        try {
            val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            applyAudioRouting(audioManager, speaker)
        } catch (_: Exception) {}
    }

    fun endCall(context: Context) {
        if (!isCallActive.getAndSet(false)) return

        onAudioChunkCaptured = null
        onRemoteVideoFrameReceived = null
        onLocalEndpointDiscovered = null
        onRemoteAudioReceived = null
        peerEndpoints.clear()
        playbackQueue.clear()
        lockedPeerAddress = null
        lastDirectUdpPacketAt = 0L

        jobHolePunch?.cancel()
        jobRecord?.cancel()
        jobUdpReceive?.cancel()
        jobPlayback?.cancel()

        try { echoCanceler?.release() } catch (_: Exception) {}
        try { noiseSuppressor?.release() } catch (_: Exception) {}
        try { gainControl?.release() } catch (_: Exception) {}
        echoCanceler = null
        noiseSuppressor = null
        gainControl = null
        lastRemoteVoiceAt = 0L

        try {
            if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                audioRecord?.stop()
            }
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null

        try {
            udpSocket?.close()
        } catch (_: Exception) {}
        udpSocket = null

        try {
            val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try { audioManager.clearCommunicationDevice() } catch (_: Exception) {}
            }
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
            audioManager.isMicrophoneMute = false
            audioManager.mode = AudioManager.MODE_NORMAL
            abandonCallAudioFocus(audioManager)
        } catch (_: Exception) {}

        Log.d(TAG, "VoIP HD Engine detenido con éxito.")
    }
}
