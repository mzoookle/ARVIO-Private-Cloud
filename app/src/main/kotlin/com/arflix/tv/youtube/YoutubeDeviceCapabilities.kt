package com.arflix.tv.youtube

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/** Query Media3's decoder list instead of assuming all devices can decode 4K/VP9/AV1. */
@UnstableApi
internal fun youtubeDeviceCapabilities(context: Context): YoutubeDecodeCapabilities {
    val hdrTypes = if (Build.VERSION.SDK_INT >= 24) runCatching {
        val display = (if (Build.VERSION.SDK_INT >= 30) runCatching { context.display }.getOrNull() else null)
            ?: context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        display?.hdrCapabilities?.supportedHdrTypes?.toSet().orEmpty()
    }.getOrDefault(emptySet()) else emptySet()
    val hdr10 = Display.HdrCapabilities.HDR_TYPE_HDR10 in hdrTypes ||
        (Build.VERSION.SDK_INT >= 29 && Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in hdrTypes)
    val hlg = Display.HdrCapabilities.HDR_TYPE_HLG in hdrTypes
    val opus = runCatching { MediaCodecUtil.getDecoderInfos("audio/opus", false, false).isNotEmpty() }.getOrDefault(false)
    return YoutubeDecodeCapabilities(supportsVideo = { candidate ->
        if (YoutubeDecodeCapabilities.BASELINE.supportsVideo(candidate)) true
        else if (candidate.hdr && !(when (candidate.hdrTransfer) {
            16 -> hdr10
            18 -> hlg
            else -> hdr10 && hlg // Unknown HDR transfer: don't assume the display supports it.
        })) false
        else if (candidate.width <= 0 || candidate.height <= 0 || candidate.width > 3840 || candidate.height > 2160) false
        else runCatching {
            val formatBuilder = Format.Builder().setSampleMimeType(candidate.mime).setCodecs(candidate.codec)
                .setWidth(candidate.width).setHeight(candidate.height).setFrameRate(candidate.fps)
            if (candidate.hdr && candidate.hdrTransfer in setOf(16, 18)) {
                formatBuilder.setColorInfo(ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020)
                    .setColorRange(C.COLOR_RANGE_LIMITED)
                    .setColorTransfer(if (candidate.hdrTransfer == 18) C.COLOR_TRANSFER_HLG else C.COLOR_TRANSFER_ST2084)
                    .build())
            }
            val format = formatBuilder.build()
            MediaCodecUtil.getDecoderInfos(candidate.mime, false, false).any { decoder ->
                decoder.hardwareAccelerated && decoder.isFormatSupported(context,format)
            }
        }.getOrDefault(false)
    }, supportsOpus = opus)
}
