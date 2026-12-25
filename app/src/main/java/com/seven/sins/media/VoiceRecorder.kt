package com.seven.sins.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.seven.sins.engine.AttachmentKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

class VoiceRecorder(context: Context) {
    companion object {
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val MAX_PCM_BYTES = SAMPLE_RATE * 2 * 180
    }

    private val stagingDir = File(context.cacheDir, "staged_uploads")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(VoiceRecordState())
    val state: StateFlow<VoiceRecordState> = _state.asStateFlow()

    @Volatile private var recording = false
    @Volatile private var audioRecord: AudioRecord? = null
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
                    if (pcmBuffer.size() + n > MAX_PCM_BYTES) {
                        recording = false
                        timerJob?.cancel()
                        timerJob = null
                        runCatching { rec.stop() }
                        runCatching { rec.release() }
                        audioRecord = null
                        _state.value = VoiceRecordState()
                        break
                    }
                    pcmBuffer.write(chunk, 0, n)
                    var peak = 0
                    var i = 0
                    while (i + 1 < n) {
                        val s = (chunk[i].toInt() and 0xFF) or (chunk[i + 1].toInt() shl 8)
                        val v = abs(s.toShort().toInt())
                        if (v > peak) peak = v
                        i += 2
                    }
                    val amp = (peak / 32767f).coerceIn(0f, 1f)
                    _state.update { if (it.recording) it.copy(amplitude = amp) else it }
                }
            }
        }.apply { start() }

        val startedAt = System.currentTimeMillis()
        timerJob = scope.launch {
            while (recording) {
                delay(250L)
                val sec = ((System.currentTimeMillis() - startedAt) / 1000L).toInt()
                _state.update { if (it.recording) it.copy(elapsedSeconds = sec) else it }
            }
        }
        return true
    }

    fun cancel() {
        stopInternal()
        pcmBuffer = ByteArrayOutputStream()
    }

    fun close() {
        cancel()
        scope.cancel()
    }

    fun stopAndSave(): StagedLocalFile? {
        stopInternal()
        val pcm = pcmBuffer.toByteArray()
        pcmBuffer = ByteArrayOutputStream()
        if (pcm.size < 3200) return null

        stagingDir.mkdirs()
        val id = UUID.randomUUID().toString().take(8)
        val outFile = File(stagingDir, "${System.currentTimeMillis()}-$id-voice.wav")
        writeWav(outFile, pcm, SAMPLE_RATE, 1, 16)
        return StagedLocalFile(
            file = outFile,
            displayName = "Voice Note.wav",
            mimeType = "audio/wav",
            kind = AttachmentKind.AUDIO
        )
    }

    private fun stopInternal() {
        recording = false
        timerJob?.cancel()
        timerJob = null
        runCatching { audioRecord?.stop() }
        runCatching { recordThread?.join(500) }
        recordThread = null
        runCatching { audioRecord?.release() }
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
            putShort(1)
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
