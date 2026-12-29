package com.basoncao.ngherachu

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import kotlin.math.roundToInt

/** Logic tỉ lệ thuần cho con trỏ kéo nhanh, tách ra để unit test. */
object FastScrollLogic {
    /** Chỉ hiện khi nội dung dài hơn 1,5 màn hình. */
    fun shouldShow(contentHeight: Int, viewportHeight: Int): Boolean =
        viewportHeight > 0 && contentHeight > viewportHeight * 3 / 2

    fun fraction(scrollY: Int, contentHeight: Int, viewportHeight: Int): Float {
        val max = contentHeight - viewportHeight
        if (max <= 0) return 0f
        return (scrollY.toFloat() / max).coerceIn(0f, 1f)
    }

    fun scrollYFor(fraction: Float, contentHeight: Int, viewportHeight: Int): Int {
        val max = (contentHeight - viewportHeight).coerceAtLeast(0)
        return (fraction.coerceIn(0f, 1f) * max).roundToInt()
    }

    /** Vị trí ngón tay trên track -> tỉ lệ 0..1 (tâm thumb). */
    fun fractionForTouch(y: Float, trackTop: Float, trackHeight: Float, thumbHeight: Float): Float {
        val travel = trackHeight - thumbHeight
        if (travel <= 0f) return 0f
        return ((y - trackTop - thumbHeight / 2f) / travel).coerceIn(0f, 1f)
    }

    fun percentLabel(fraction: Float): String =
        "${(fraction.coerceIn(0f, 1f) * 100).roundToInt()}%"

    fun timeLabel(fraction: Float, durationSec: Double): String {
        val at = fraction.coerceIn(0f, 1f) * durationSec.coerceAtLeast(0.0)
        return "${TextExport.formatClock(at)} · ${percentLabel(fraction)}"
    }
}

/**
 * Con trỏ kéo nhanh phủ cạnh phải ScrollView: thumb tròn cyan ↕, track mờ,
 * bong bóng teal hiện mốc/% khi kéo, thả tay ~2 giây tự mờ. Chỉ nhận chạm
 * trong vùng thumb/track, ngoài ra trả false để vuốt thường không bị chặn.
 */
class FastScrollBar(context: Context) : View(context) {

    /** Nhãn bong bóng theo tỉ lệ cuộn, MainActivity cấp theo ngữ cảnh. */
    var labelProvider: (Float) -> String = { FastScrollLogic.percentLabel(it) }

    private var scrollView: ScrollView? = null
    private var dragging = false
    private var fraction = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val fadeRunnable = Runnable { if (!dragging) animate().alpha(0.35f).setDuration(300).start() }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val thumbW = dp(28f)
    private val thumbH = dp(64f)
    private val trackW = dp(4f)
    private val rightPad = dp(6f)
    private val topPad = dp(10f)
    private val bottomPad = dp(10f)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 148, 163, 184)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x22, 0xD3, 0xEE)
        setShadowLayer(dp(4f), 0f, dp(2f), Color.argb(90, 0, 0, 0))
    }
    private val thumbTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x08, 0x2F, 0x49)
        textSize = dp(15f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x15, 0x5E, 0x75)
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(14f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    init {
        alpha = 0.35f
        visibility = GONE
        setLayerType(LAYER_TYPE_SOFTWARE, null) // bóng thumb
    }

    fun attachTo(scroll: ScrollView) {
        scrollView = scroll
        scroll.viewTreeObserver.addOnScrollChangedListener { refresh() }
        scroll.viewTreeObserver.addOnGlobalLayoutListener { refresh() }
        refresh()
    }

    private fun contentHeight(): Int = scrollView?.getChildAt(0)?.height ?: 0
    private fun viewportHeight(): Int = scrollView?.height ?: 0

    private fun refresh() {
        val scroll = scrollView ?: return
        val show = FastScrollLogic.shouldShow(contentHeight(), viewportHeight())
        visibility = if (show) VISIBLE else GONE
        if (!show) return
        if (!dragging) {
            fraction = FastScrollLogic.fraction(scroll.scrollY, contentHeight(), viewportHeight())
        }
        invalidate()
    }

    private fun thumbRect(): RectF {
        val trackH = height - topPad - bottomPad
        val travel = (trackH - thumbH).coerceAtLeast(0f)
        val top = topPad + fraction * travel
        val right = width - rightPad
        return RectF(right - thumbW, top, right, top + thumbH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (height <= 0) return
        val right = width - rightPad
        val trackCx = right - thumbW / 2f
        canvas.drawRoundRect(
            RectF(trackCx - trackW / 2f, topPad, trackCx + trackW / 2f, height - bottomPad),
            trackW / 2f, trackW / 2f, trackPaint,
        )
        val thumb = thumbRect()
        canvas.drawRoundRect(thumb, thumbW / 2f, thumbW / 2f, thumbPaint)
        val textY = thumb.centerY() - (thumbTextPaint.descent() + thumbTextPaint.ascent()) / 2f
        canvas.drawText("↕", thumb.centerX(), textY, thumbTextPaint)
        if (dragging) {
            val label = labelProvider(fraction)
            val textW = bubbleTextPaint.measureText(label)
            val bubbleW = textW + dp(24f)
            val bubbleH = dp(34f)
            val bubbleRight = thumb.left - dp(10f)
            val bubbleTop = (thumb.centerY() - bubbleH / 2f)
                .coerceIn(dp(4f), height - bubbleH - dp(4f))
            val bubble = RectF(bubbleRight - bubbleW, bubbleTop, bubbleRight, bubbleTop + bubbleH)
            canvas.drawRoundRect(bubble, bubbleH / 2f, bubbleH / 2f, bubblePaint)
            val by = bubble.centerY() - (bubbleTextPaint.descent() + bubbleTextPaint.ascent()) / 2f
            canvas.drawText(label, bubble.centerX(), by, bubbleTextPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val scroll = scrollView ?: return false
        if (visibility != VISIBLE) return false
        // Chỉ nhận chạm ở dải thumb/track bên phải; phần còn lại (kể cả
        // vùng bong bóng) để vuốt thường đi qua.
        val touchLeft = width - rightPad - thumbW - dp(8f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < touchLeft) return false
                dragging = true
                handler.removeCallbacks(fadeRunnable)
                animate().cancel()
                alpha = 1f
                parent?.requestDisallowInterceptTouchEvent(true)
                dragTo(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                dragTo(event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                scheduleFade()
                return true
            }
        }
        return false
    }

    private fun dragTo(y: Float) {
        val scroll = scrollView ?: return
        fraction = FastScrollLogic.fractionForTouch(
            y, topPad, height - topPad - bottomPad, thumbH,
        )
        scroll.scrollTo(
            0,
            FastScrollLogic.scrollYFor(fraction, contentHeight(), viewportHeight()),
        )
        invalidate()
    }

    private fun scheduleFade() {
        handler.removeCallbacks(fadeRunnable)
        handler.postDelayed(fadeRunnable, 2000)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(fadeRunnable)
        super.onDetachedFromWindow()
    }
}
