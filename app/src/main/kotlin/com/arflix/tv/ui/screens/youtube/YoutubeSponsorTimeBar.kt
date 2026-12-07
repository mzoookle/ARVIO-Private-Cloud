package com.arflix.tv.ui.screens.youtube

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import com.arflix.tv.youtube.YoutubeSponsorSegment
import com.arflix.tv.youtube.YoutubeSponsorBand
import com.arflix.tv.youtube.sponsorTimelineBands
import kotlin.math.roundToInt

/** Draw category ranges on the same native seek bar, retaining Media3's touch, key and
 * accessibility behavior. Geometry follows DefaultTimeBar 1.9.0 with the explicit attributes
 * in arvio_youtube_controller.xml. No reflection or replacement scrub handling. */
@UnstableApi
class YoutubeSponsorTimeBar(context: Context, attrs: AttributeSet?) : DefaultTimeBar(context, attrs) {
    private val density = resources.displayMetrics.density
    private val barHeight = (4 * density).roundToInt().coerceAtLeast(1)
    private val scrubberPadding = ((16 * density).roundToInt() + 1) / 2
    private val paint = Paint()
    private var paddingDisabled = false
    private var barLeft = 0f
    private var barRight = 0f
    private var barTop = 0f
    private var durationMs = 0L
    private var positionMs = 0L
    private var scrubPosition: Long? = null
    private var segments = emptyList<YoutubeSponsorSegment>()
    private var skipped = emptySet<YoutubeSponsorSegment>()
    private var bands = emptyList<YoutubeSponsorBand>()

    init {
        addListener(object : TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: TimeBar, position: Long) { scrubPosition = position }
            override fun onScrubMove(timeBar: TimeBar, position: Long) { scrubPosition = position }
            override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) { scrubPosition = null; invalidate() }
        })
    }

    internal fun setSponsorSegments(items: List<YoutubeSponsorSegment>, played: Set<YoutubeSponsorSegment>) {
        if (segments == items && skipped == played) return
        segments = items
        skipped = played
        bands = sponsorTimelineBands(items, played)
        invalidate()
    }

    override fun setDuration(duration: Long) {
        durationMs = duration
        super.setDuration(duration)
    }

    override fun setPosition(position: Long) {
        positionMs = position
        super.setPosition(position)
    }

    override fun hideScrubber(disableScrubberPadding: Boolean) {
        paddingDisabled = disableScrubberPadding
        super.hideScrubber(disableScrubberPadding)
    }

    override fun showScrubber() {
        paddingDisabled = false
        super.showScrubber()
    }

    override fun showScrubber(showAnimationDurationMs: Long) {
        paddingDisabled = false
        super.showScrubber(showAnimationDurationMs)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val inset = if (paddingDisabled) 0 else scrubberPadding
        barLeft = (paddingLeft + inset).toFloat()
        barRight = (width - paddingRight - inset).toFloat()
        barTop = ((height - barHeight) / 2).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val span = barRight - barLeft
        if (durationMs <= 0L || span <= 0f || segments.isEmpty()) return
        val bottom = barTop + barHeight
        val head = barLeft + span * ((scrubPosition ?: positionMs).coerceIn(0L, durationMs).toDouble() / durationMs).toFloat()
        // Leave the native playhead untouched. Draw the complete colored range across the
        // existing bar, except for the small circle currently occupied by the scrubber.
        val gap = scrubberPadding.toFloat()
        for (band in bands) {
            val start = barLeft + span * (band.startMs.coerceIn(0L, durationMs).toDouble() / durationMs).toFloat()
            val end = barLeft + span * (band.endMs.coerceIn(0L, durationMs).toDouble() / durationMs).toFloat()
            // Overlapping categories divide the bar height only in their shared range.
            // Keep the category hue for already-skipped intervals instead of turning them green.
            val laneHeight = barHeight.toFloat() / band.colors.size
            band.colors.forEachIndexed { index, (category, played) ->
                paint.color = sponsorCategoryMarkerColor(category)
                paint.alpha = if (played) 210 else 255
                val top = barTop + index * laneHeight
                val laneBottom = minOf(bottom, top + laneHeight)
                fun drawRange(from: Float, to: Float) {
                    if (to > from) canvas.drawRect(from, top, to, laneBottom, paint)
                }
                drawRange(start, minOf(end, head - gap))
                drawRange(maxOf(start, head + gap), end)
            }
        }
    }
}

internal fun sponsorCategoryMarkerColor(category: String): Int = when (category) {
    "selfpromo" -> 0xFFFFFF00.toInt()
    "interaction" -> 0xFFBA7AFF.toInt()
    "intro" -> 0xFF38BDF8.toInt()
    "outro" -> 0xFF60A5FA.toInt()
    "preview" -> 0xFFFF99AA.toInt()
    "filler" -> 0xFFFFB04A.toInt()
    "music_offtopic" -> 0xFFF472B6.toInt()
    else -> 0xFF00D588.toInt()
}
