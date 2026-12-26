package app.podcatcher.ads

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Makes a small copy of a downloaded episode for transcription: mono, 16 kHz, low-bitrate AAC.
 * Whisper works at 16 kHz mono anyway, so nothing it uses is lost, and the upload is roughly a
 * quarter of the size (about 7 MB for 30 minutes), which is most of the wait on a phone.
 */
@OptIn(UnstableApi::class)
object SmallAudio {
    private const val SAMPLE_RATE = 16_000
    private const val BITRATE = 32_000

    /** Returns the small file, or throws if this phone can't convert it (the caller then sends the original). */
    suspend fun make(context: Context, cache: Cache, url: String, onProgress: (Float) -> Unit = {}): File = withContext(Dispatchers.Main) {
        val out = File(context.cacheDir, "transcribe-${url.hashCode()}.m4a").apply { delete() }
        // Read only from the download cache: never fetch the episode again.
        val mediaSources = DefaultMediaSourceFactory(CacheDataSource.Factory().setCache(cache))
        val sonic = SonicAudioProcessor().apply { setOutputSampleRateHz(SAMPLE_RATE) }
        val mono = ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix.create(1, 1))
            putChannelMixingMatrix(ChannelMixingMatrix.create(2, 1))
        }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(url))
            .setRemoveVideo(true)
            .setEffects(Effects(listOf(mono, sonic), emptyList()))
            .build()
        suspendCancellableCoroutine { cont ->
            val transformer = Transformer.Builder(context)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(BITRATE).build())
                        .build()
                )
                .setAssetLoaderFactory(
                    DefaultAssetLoaderFactory(context, DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT, mediaSources, DataSourceBitmapLoader(context))
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        if (cont.isActive) cont.resume(out)
                    }

                    override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                        out.delete()
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                })
                .build()
            // Transformer reports progress only when asked, on this thread.
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            val holder = androidx.media3.transformer.ProgressHolder()
            val poll = object : Runnable {
                override fun run() {
                    if (!cont.isActive) return
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    handler.postDelayed(this, 500)
                }
            }
            cont.invokeOnCancellation { handler.removeCallbacks(poll); transformer.cancel(); out.delete() }
            transformer.start(item, out.absolutePath)
            handler.postDelayed(poll, 500)
        }
    }
}
