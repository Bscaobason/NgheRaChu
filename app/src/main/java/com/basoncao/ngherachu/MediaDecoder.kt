package com.basoncao.ngherachu

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Giải mã chỉ luồng tiếng của file audio/video bằng MediaExtractor +
 * MediaCodec, phát PCM 16 kHz mono float theo từng đoạn cho [onPcm].
 * Không nạp cả file vào RAM.
 */
class MediaDecoder(private val context: Context) {

    class DecodeException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    class CancelledException : Exception("Đã hủy")

    data class Info(
        val durationSec: Double,
        val mime: String,
        val isVideo: Boolean,
    )

    /**
     * @param isCancelled kiểm tra thường xuyên, true thì dừng và ném [CancelledException]
     * @param onProgress tiến độ 0..1 theo mốc thời gian đã giải mã (nếu biết thời lượng)
     * @param onPcm nhận PCM 16 kHz mono; có thể chặn (backpressure) thoải mái
     */
    fun decode(
        uri: Uri,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
        onPcm: (FloatArray) -> Unit,
    ): Info {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var pfd: android.os.ParcelFileDescriptor? = null
        try {
            try {
                pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw DecodeException("Không mở được file đã chọn. File có thể đã bị xóa hoặc app chưa được cấp quyền đọc.")
                extractor.setDataSource(pfd.fileDescriptor)
            } catch (e: IOException) {
                throw DecodeException(
                    "Không đọc được file này. Định dạng chứa (container) có thể không được máy hỗ trợ; " +
                        "hãy thử file MP4, M4A, MP3, WAV hoặc OGG. (${e.message})",
                    e,
                )
            } catch (e: SecurityException) {
                throw DecodeException("App chưa được cấp quyền đọc file này. Hãy chọn lại file trong app.", e)
            }

            var audioTrack = -1
            var audioFormat: MediaFormat? = null
            var hasVideo = false
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) hasVideo = true
                if (mime.startsWith("audio/") && audioTrack < 0) {
                    audioTrack = i
                    audioFormat = format
                }
            }
            if (audioTrack < 0 || audioFormat == null) {
                throw DecodeException("File này không có luồng tiếng để chuyển thành chữ.")
            }
            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: ""
            val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                audioFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }

            extractor.selectTrack(audioTrack)
            codec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                throw DecodeException(
                    "Máy không hỗ trợ giải mã tiếng dạng \"$mime\". " +
                        "Hãy chuyển file sang MP4/M4A (AAC), MP3, WAV hoặc OGG rồi thử lại.",
                    e,
                )
            }
            try {
                codec.configure(audioFormat, null, null, 0)
                codec.start()
            } catch (e: Exception) {
                throw DecodeException(
                    "Không khởi động được bộ giải mã cho tiếng dạng \"$mime\" trên máy này. " +
                        "Hãy thử file khác hoặc chuyển sang MP4/M4A (AAC), MP3, WAV, OGG. (${e.message})",
                    e,
                )
            }

            var sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = if (audioFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                audioFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                android.media.AudioFormat.ENCODING_PCM_16BIT
            }
            var resampler = Resampler16k(sampleRate)

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var lastProgress = -1f

            while (!outputDone) {
                if (isCancelled()) throw CancelledException()

                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                        if (inputBuffer == null) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0, 0)
                        } else {
                            val size = extractor.readSampleData(inputBuffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(
                                    inputIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inputIndex, 0, size,
                                    extractor.sampleTime.coerceAtLeast(0), 0,
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outputIndex >= 0 -> {
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && bufferInfo.size > 0) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val mono = toMonoFloat(outputBuffer, channels, pcmEncoding)
                            val pcm16k = resampler.process(mono)
                            if (pcm16k.isNotEmpty()) onPcm(pcm16k)
                        }
                        if (durationUs > 0 && bufferInfo.presentationTimeUs >= 0) {
                            val progress = (bufferInfo.presentationTimeUs.toFloat() / durationUs)
                                .coerceIn(0f, 1f)
                            if (progress - lastProgress >= 0.005f) {
                                lastProgress = progress
                                onProgress(progress)
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            val newRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (newRate != sampleRate) {
                                sampleRate = newRate
                                resampler = Resampler16k(sampleRate)
                            }
                        }
                        if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    else -> {
                        // INFO_TRY_AGAIN_LATER / INFO_OUTPUT_BUFFERS_CHANGED: chờ tiếp
                    }
                }
            }
            onProgress(1f)
            return Info(
                durationSec = if (durationUs > 0) durationUs / 1_000_000.0 else 0.0,
                mime = mime,
                isVideo = hasVideo,
            )
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
            extractor.release()
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun toMonoFloat(buffer: ByteBuffer, channels: Int, pcmEncoding: Int): FloatArray {
        val interleaved: FloatArray = when (pcmEncoding) {
            android.media.AudioFormat.ENCODING_PCM_FLOAT -> {
                val dup = buffer.duplicate().order(ByteOrder.nativeOrder())
                val floats = FloatArray(dup.remaining() / 4)
                dup.asFloatBuffer().get(floats)
                floats
            }
            android.media.AudioFormat.ENCODING_PCM_8BIT -> {
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                FloatArray(bytes.size) { i -> ((bytes[i].toInt() and 0xFF) - 128) / 128f }
            }
            else -> {  // PCM 16-bit, mặc định của hầu hết bộ giải mã
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                AudioMath.pcm16ToFloat(bytes, 0, bytes.size)
            }
        }
        return AudioMath.downmixToMono(interleaved, channels.coerceAtLeast(1))
    }
}
