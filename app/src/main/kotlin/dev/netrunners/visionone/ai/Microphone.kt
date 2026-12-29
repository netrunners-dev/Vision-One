package dev.netrunners.visionone.ai

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** The phone's microphone as 16 kHz mono 16-bit PCM, in pieces of 100 ms. Needs the RECORD_AUDIO permission. */
@SuppressLint("MissingPermission")
fun microphone(): Flow<ByteArray> = flow {
    val rate = 16_000
    val piece = rate / 10 * 2
    val format = AudioFormat.ENCODING_PCM_16BIT
    val size = maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, format), piece * 10)
    val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, format, size)
    try {
        if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone is not available")
        recorder.startRecording()
        while (true) {
            currentCoroutineContext().ensureActive()
            val buffer = ByteArray(piece)
            val read = recorder.read(buffer, 0, piece)
            if (read < 0) throw IOException("The microphone stopped: $read")
            if (read > 0) emit(if (read == piece) buffer else buffer.copyOf(read))
        }
    } finally {
        recorder.release()
    }
}.flowOn(Dispatchers.IO).buffer(100, BufferOverflow.DROP_OLDEST)
