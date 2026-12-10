package com.core.veyraview.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal data class EnhancementCacheKey(
    val uri: Uri,
    val algorithm: EnhancementAlgorithm,
    val positionMs: Long?,
    val hdrPhoto: HdrPhotoSource? = null,
)

internal data class ViewerEnhancementAnalysis(val result: Result<EnhancementResult>?, val loadingModel: Boolean)

internal data class AnalyzedEnhancement(val result: EnhancementResult, val histogram: IntArray)

private const val SampleSize = 192
private const val SceneSampleSize = 32
private const val SceneDistanceThreshold = 0.50f
private val imageAnalysisDispatcher = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun rememberEnhancementAnalysis(
    uri: Uri,
    video: ViewerVideoState?,
    state: ViewerAdjustmentState,
    enabled: Boolean,
    hdrPhoto: HdrPhotoSource? = null,
): ViewerEnhancementAnalysis? {
    if (Build.VERSION.SDK_INT < 33) return null
    val context = LocalContext.current.applicationContext
    val view = LocalView.current
    val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle ?: return null
    val window = view.context.activity()?.window
    val algorithm = state.algorithm
    val modelRevision = if (algorithm.spatial) state.spatialModelRevision else 0
    var output by remember(uri, algorithm, enabled, video, hdrPhoto, modelRevision) { mutableStateOf<Result<EnhancementResult>?>(null) }
    var loadingModel by remember(uri, algorithm, enabled, video, hdrPhoto, modelRevision) { mutableStateOf(algorithm.spatial && enabled) }
    var publishedPosition by remember(uri, algorithm, enabled, video, hdrPhoto, modelRevision) { mutableStateOf<VideoAnalysisPosition?>(null) }
    LaunchedEffect(uri, algorithm, enabled, video, hdrPhoto, lifecycle, modelRevision) {
        if (!enabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (algorithm.spatial) {
                try {
                    publishedPosition = null
                    loadingModel = true
                    val prepared = analysisResult {
                        withContext(Dispatchers.Default) { prepareSpatialModel(context, algorithm) }
                    }
                    loadingModel = false
                    val failure = prepared.exceptionOrNull()
                    if (failure != null) {
                        output = Result.failure(failure)
                    } else if (video == null) {
                        output = analysisResult {
                            withContext(imageAnalysisDispatcher) { analyzeImage(context, uri, algorithm, hdrPhoto).result }
                        }
                    } else {
                        snapshotFlow { video.analysisPosition }.collectLatest { position ->
                            output = null
                            publishedPosition = position
                            val result = analysisResult {
                                analyzeSpatialVideo(context, video, position, algorithm, window) { output = it }
                            }
                            result.exceptionOrNull()?.let { output = Result.failure(it) }
                        }
                    }
                    awaitCancellation()
                } finally {
                    output = null
                    withContext(NonCancellable + Dispatchers.Default) { releaseSpatialModelOnStop(algorithm) }
                }
            } else if (video == null) {
                output = analysisResult {
                    val key = EnhancementCacheKey(uri, algorithm, null, hdrPhoto)
                    val previous = state.analysisCache.get(key)
                    val update = previous ?: withContext(imageAnalysisDispatcher) { analyzeImage(context, uri, algorithm, hdrPhoto) }
                    currentCoroutineContext().ensureActive()
                    if (previous == null) state.analysisCache.put(key, update)
                    update.result
                }
            } else {
                snapshotFlow { video.analysisPosition }.collectLatest { position ->
                    if (position.generation != 0L) delay(180)
                    snapshotFlow { video.rendered && video.ready && video.texture?.isAvailable == true }
                        .first { it }
                    val currentMs = video.player?.currentPosition ?: position.positionMs
                    val key = EnhancementCacheKey(uri, algorithm, currentMs)
                    var baseline: IntArray? = null
                    val initial = analysisResult {
                        val previous = state.analysisCache.get(key)
                        val update = previous ?: analyzeVideo(context, video, algorithm)
                        currentCoroutineContext().ensureActive()
                        if (previous == null) state.analysisCache.put(key, update)
                        baseline = update.histogram
                        update.result
                    }
                    if (initial.isSuccess || output?.isSuccess != true) output = initial
                    val interval = if (algorithm == EnhancementAlgorithm.AdaptiveLut) 4_000L else 2_000L
                    var backoff = interval
                    while (true) {
                        delay(backoff)
                        if (!video.advancing) continue
                        val drops = video.recentDroppedFrames()
                        if (drops >= 3) {
                            backoff = (backoff * 2).coerceAtMost(16_000L)
                            continue
                        }
                        val start = SystemClock.elapsedRealtime()
                        val probe = video.sampleBitmap(SceneSampleSize) ?: continue
                        if (SystemClock.elapsedRealtime() - start >= 12L) {
                            backoff = (backoff * 2).coerceAtMost(16_000L)
                        } else {
                            backoff = (backoff - interval).coerceAtLeast(interval)
                        }
                        val histogram = try {
                            withContext(Dispatchers.Default) { probe.pixels().luminanceHistogram() }
                        } finally {
                            probe.recycle()
                        }
                        val previous = baseline
                        if (previous == null || sceneDistance(previous, histogram) >= SceneDistanceThreshold) {
                            val next = analysisResult {
                                val update = analyzeVideo(context, video, algorithm)
                                baseline = update.histogram
                                update.result
                            }
                            if (next.isSuccess || output?.isSuccess != true) output = next
                        }
                    }
                }
            }
        }
    }
    val current = output.takeUnless {
        algorithm.spatial && video != null && publishedPosition != null && publishedPosition != video.analysisPosition
    }
    return ViewerEnhancementAnalysis(current, loadingModel)
}

internal suspend fun <T> analysisResult(analyze: suspend () -> T): Result<T> = try {
    Result.success(analyze())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    viewerEnhancementFailure(error)
    Result.failure(error)
} catch (error: OutOfMemoryError) {
    viewerEnhancementFailure(error)
    Result.failure(error)
} catch (error: LinkageError) {
    viewerEnhancementFailure(error)
    Result.failure(error)
}

@RequiresApi(33)
private suspend fun analyzeImage(
    context: Context,
    uri: Uri,
    algorithm: EnhancementAlgorithm,
    hdrPhoto: HdrPhotoSource?,
): AnalyzedEnhancement {
    val nativeHdr = hdrPhoto == HdrPhotoSource.Native
    val sampleColor = ColorSpace.get(if (nativeHdr) ColorSpace.Named.LINEAR_EXTENDED_SRGB else ColorSpace.Named.SRGB)
    val sample = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        if (algorithm == EnhancementAlgorithm.AdaptiveLut || algorithm.spatial) {
            val edge = if (algorithm.spatial) SpatialInputSize else AdaptiveLutInputSize
            decoder.setTargetSize(edge, edge)
        } else {
            val scale = minOf(1f, SampleSize.toFloat() / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize(
                (info.size.width * scale).roundToInt().coerceAtLeast(1),
                (info.size.height * scale).roundToInt().coerceAtLeast(1),
            )
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(sampleColor)
    }
    return try {
        if (Build.VERSION.SDK_INT >= 34 && sample.hasGainmap()) sample.gainmap = null
        val pixels = if (nativeHdr) sample.hdrPixels(sampleColor) else sample.pixels()
        analyzeSample(context, algorithm, sample.width, sample.height, pixels)
    } finally {
        sample.recycle()
    }
}

@RequiresApi(33)
private suspend fun analyzeVideo(
    context: Context,
    video: ViewerVideoState,
    algorithm: EnhancementAlgorithm,
): AnalyzedEnhancement {
    val size = if (algorithm == EnhancementAlgorithm.AdaptiveLut) AdaptiveLutInputSize else SampleSize
    val bitmap = video.sampleBitmap(size) ?: error("Video frame unavailable")
    return try {
        withContext(Dispatchers.Default) { analyzeSample(context, algorithm, bitmap.width, bitmap.height, bitmap.pixels()) }
    } finally {
        bitmap.recycle()
    }
}

@RequiresApi(33)
private suspend fun analyzeSample(
    context: Context,
    algorithm: EnhancementAlgorithm,
    width: Int,
    height: Int,
    pixels: IntArray,
): AnalyzedEnhancement = measureEnhancement("analysis_${algorithm.name}") {
    val histogram = pixels.luminanceHistogram()
    currentCoroutineContext().ensureActive()
    val result = when (algorithm) {
        EnhancementAlgorithm.Legacy -> EnhancementResult(tone = autoViewerAdjustment(histogram))
        EnhancementAlgorithm.AdaptiveGamma -> EnhancementResult(tone = ViewerAdjustments(gamma = adaptiveGamma(histogram)))
        EnhancementAlgorithm.ShadowEnhancement -> EnhancementResult(tone = ViewerAdjustments(shadows = shadowEnhancement(histogram)))
        EnhancementAlgorithm.LocalContrast -> EnhancementResult(localContrast = localContrastLut(pixels, width, height))
        EnhancementAlgorithm.AdaptiveLut -> EnhancementResult(lut = adaptiveLut(context, pixels))
        EnhancementAlgorithm.HdrNet, EnhancementAlgorithm.SvdLut -> spatialCoefficients(context, algorithm, pixels).toResult()
    }
    AnalyzedEnhancement(result, histogram)
}

internal fun Bitmap.pixels(): IntArray = IntArray(width * height).also {
    getPixels(it, 0, width, 0, 0, width, height)
}

@RequiresApi(26)
private fun Bitmap.hdrPixels(linearSrgb: ColorSpace): IntArray = IntArray(width * height) { index ->
    val color = getColor(index % width, index / width).convert(linearSrgb)
    hdrAnalysisPixel(color.red(), color.green(), color.blue(), color.alpha())
}
