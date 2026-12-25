package com.seven.sins.media

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.seven.sins.engine.AttachmentKind
import com.seven.sins.engine.AttachmentMeta
import com.seven.sins.runtime.RuntimePaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs

data class VoiceRecordState(
    val recording: Boolean = false,
    val elapsedSeconds: Int = 0,
    val amplitude: Float = 0f
)

/**
 * Native 16 kHz mono 16-bit PCM WAV recorder for native ACP audio blocks.
 */
class VoiceRecorder(private val paths: RuntimePaths) {
    companion object {
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(VoiceRecordState())
    val state: StateFlow<VoiceRecordState> = _state.asStateFlow()

    @Volatile private var recording = false
    private var audioRecord: AudioRecord? = null
    private var pcmBuffer = ByteArrayOutputStream()
    private var recordThread: Thread? = null
    private var timerJob: Job? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (recording) return false
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING).coerceAtLeast(4096)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, CHANNEL, ENCODING, minBuf * 2)
        } catch (_: Throwable) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }

        pcmBuffer = ByteArrayOutputStream()
        audioRecord = rec
        recording = true
        _state.value = VoiceRecordState(recording = true, elapsedSeconds = 0, amplitude = 0f)

        rec.startRecording()
        recordThread = Thread {
            val chunk = ByteArray(minBuf)
            while (recording) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n > 0) {
                    pcmBuffer.write(chunk, 0, n)
                    var peak = 0
                    var i = 0
                    while (i + 1 < n) {
                        val s = (chunk[i].toInt() and 0xFF) or (chunk[i + 1].toInt() shl 8)
                        val v = abs(s.toShort().toInt())
                        if (v > peak) peak = v
                        i += 2
                    }
                    _state.value = _state.value.copy(amplitude = (peak / 32767f).coerceIn(0f, 1f))
                }
            }
        }.apply { start() }

        val startedAt = System.currentTimeMillis()
        timerJob = scope.launch {
            while (recording) {
                delay(250L)
                val sec = ((System.currentTimeMillis() - startedAt) / 1000L).toInt()
                _state.value = _state.value.copy(elapsedSeconds = sec)
            }
        }
        return true
    }

    fun cancel() {
        stopInternal()
        pcmBuffer = ByteArrayOutputStream()
    }

    fun stopAndSave(): AttachmentMeta? {
        stopInternal()
        val pcm = pcmBuffer.toByteArray()
        pcmBuffer = ByteArrayOutputStream()
        if (pcm.size < 3200) return null // < 0.1s

        paths.uploadsDir.mkdirs()
        val id = UUID.randomUUID().toString().take(8)
        val savedName = "${System.currentTimeMillis()}-$id-voice.wav"
        val outFile = File(paths.uploadsDir, savedName)
        writeWav(outFile, pcm, SAMPLE_RATE, 1, 16)
        return AttachmentMeta(
            id = id,
            name = "Pesan Suara.wav",
            savedName = savedName,
            path = outFile.absolutePath,
            mimeType = "audio/wav",
            size = outFile.length(),
            kind = AttachmentKind.AUDIO
        )
    }

    private fun stopInternal() {
        recording = false
        timerJob?.cancel()
        timerJob = null
        try {
            audioRecord?.stop()
        } catch (_: Throwable) {
        }
        try {
            recordThread?.join(500)
        } catch (_: Throwable) {
        }
        recordThread = null
        try {
            audioRecord?.release()
        } catch (_: Throwable) {
        }
        audioRecord = null
        _state.value = VoiceRecordState()
    }

    private fun writeWav(file: File, pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcm.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcm.size)
        }.array()
        FileOutputStream(file).use { fos ->
            fos.write(header)
            fos.write(pcm)
        }
    }
}
