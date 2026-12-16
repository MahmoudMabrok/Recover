package top.mo3ta.recover.data.perf

import android.app.ActivityManager
import android.content.Context

/**
 * Adaptive runtime profile that tunes buffer sizes, cache limits, thumbnail decode
 * sizes, and deep-scan streaming thresholds for both low-end / Android Go devices
 * (1-3 GB RAM, 128-256 MB Dalvik heap) and standard devices.
 */
data class PerformanceProfile(
    val isLowEnd: Boolean,
    val ioBufferBytes: Int,
    val carveWindowBytes: Int,
    val dbInsertChunkSize: Int,
    val maxDeepStreamBytes: Long,
    val maxPreviewCacheBytes: Long,
    val maxGridThumbnailExtractBytes: Long,
    val thumbnailMaxPx: Int,
    val previewMaxPx: Int,
    val coilMemoryCachePercent: Double,
    val coilDiskCacheBytes: Long,
    val useRgb565Thumbnails: Boolean,
) {
    companion object {
        val STANDARD = forSpecs(isLowRamFlag = false, memoryClassMb = 384, maxHeapMb = 512)
        val LOW_END = forSpecs(isLowRamFlag = true, memoryClassMb = 128, maxHeapMb = 192)

        fun detect(context: Context): PerformanceProfile {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val lowRamFlag = am?.isLowRamDevice ?: false
            val memClassMb = am?.memoryClass ?: 256
            val maxHeapMb = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).toInt()
            return forSpecs(
                isLowRamFlag = lowRamFlag,
                memoryClassMb = memClassMb,
                maxHeapMb = maxHeapMb,
            )
        }

        /** Pure factory for unit testing without Android framework dependencies. */
        fun forSpecs(
            isLowRamFlag: Boolean,
            memoryClassMb: Int,
            maxHeapMb: Int,
        ): PerformanceProfile {
            val lowEnd = isLowRamFlag || memoryClassMb <= 192 || maxHeapMb <= 256
            return if (lowEnd) {
                PerformanceProfile(
                    isLowEnd = true,
                    ioBufferBytes = 32 * 1024,
                    carveWindowBytes = 64 * 1024,
                    dbInsertChunkSize = 100,
                    maxDeepStreamBytes = 32L * 1024 * 1024,
                    maxPreviewCacheBytes = 24L * 1024 * 1024,
                    maxGridThumbnailExtractBytes = 8L * 1024 * 1024,
                    thumbnailMaxPx = 256,
                    previewMaxPx = 1280,
                    coilMemoryCachePercent = 0.10,
                    coilDiskCacheBytes = 16L * 1024 * 1024,
                    useRgb565Thumbnails = true,
                )
            } else {
                PerformanceProfile(
                    isLowEnd = false,
                    ioBufferBytes = 64 * 1024,
                    carveWindowBytes = 128 * 1024,
                    dbInsertChunkSize = 250,
                    maxDeepStreamBytes = 100L * 1024 * 1024,
                    maxPreviewCacheBytes = 64L * 1024 * 1024,
                    maxGridThumbnailExtractBytes = 24L * 1024 * 1024,
                    thumbnailMaxPx = 384,
                    previewMaxPx = 2048,
                    coilMemoryCachePercent = 0.18,
                    coilDiskCacheBytes = 48L * 1024 * 1024,
                    useRgb565Thumbnails = false,
                )
            }
        }
    }
}
