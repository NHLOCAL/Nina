package org.nina.app.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs

class PdfPageView(context: Context) : View(context) {
    var image: PdfPageImage? = null
        set(value) { val old = field; field = value; if (old?.bitmap !== value?.bitmap) old?.bitmap?.recycle(); invalidate() }
    var zoom = 1f
    var rotation = 0
    var crop = RectF(0f, 0f, 1f, 1f)
    var contrast = 1f
    var panX = 0f
    var panY = 0f
    var highlights: List<RectF> = emptyList()
    var searchHighlights: List<RectF> = emptyList()
    var onTap: ((Float) -> Unit)? = null
    var onSelection: ((Int, Int) -> Unit)? = null
    var onViewChanged: (() -> Unit)? = null
    private val transform = Matrix()
    private val inverse = Matrix()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val highlightPaint = Paint().apply { color = Color.argb(75, 40, 40, 40) }
    private val outlinePaint = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f }
    private var selectionStart = -1
    private var selectionEnd = -1
    private var moving = false
    private var previous = PointF()
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(1f, 4f); invalidate(); return true
        }
        override fun onScaleEnd(detector: ScaleGestureDetector) { onViewChanged?.invoke() }
    })
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean { onTap?.invoke(event.x); performClick(); return true }
        override fun onLongPress(event: MotionEvent) { selectionStart = charAt(event.x, event.y); selectionEnd = selectionStart; invalidate() }
        override fun onDoubleTap(event: MotionEvent): Boolean { zoom = if (zoom > 1f) 1f else 2f; panX = 0f; panY = 0f; onViewChanged?.invoke(); invalidate(); return true }
    })

    init { setBackgroundColor(Color.WHITE); isFocusable = true; contentDescription = "עמוד PDF; לחיצה ארוכה לבחירת טקסט, שתי אצבעות לזום" }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val page = image ?: return
        val bitmap = page.bitmap
        if (bitmap.isRecycled) return
        val source = RectF(crop.left * bitmap.width, crop.top * bitmap.height, crop.right * bitmap.width, crop.bottom * bitmap.height)
        val rotatedWidth = if (rotation % 180 == 0) source.width() else source.height()
        val rotatedHeight = if (rotation % 180 == 0) source.height() else source.width()
        val scale = minOf(width / rotatedWidth, height / rotatedHeight) * zoom
        transform.reset()
        transform.postTranslate(-source.centerX(), -source.centerY())
        transform.postRotate(rotation.toFloat())
        transform.postScale(scale, scale)
        transform.postTranslate(width / 2f + panX * width, height / 2f + panY * height)
        transform.invert(inverse)
        val offset = 128f * (1f - contrast)
        bitmapPaint.colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(contrast,0f,0f,0f,offset, 0f,contrast,0f,0f,offset, 0f,0f,contrast,0f,offset, 0f,0f,0f,1f,0f)))
        canvas.save()
        canvas.concat(transform)
        canvas.clipRect(source)
        canvas.drawBitmap(bitmap, 0f, 0f, bitmapPaint)
        fun draw(rect: RectF, paint: Paint) = canvas.drawRect(RectF(rect.left * bitmap.width, rect.top * bitmap.height,
            rect.right * bitmap.width, rect.bottom * bitmap.height), paint)
        highlights.forEach { draw(it, highlightPaint) }
        searchHighlights.forEach { draw(it, outlinePaint) }
        if (selectionStart >= 0) page.glyphs.filter { it.index in minOf(selectionStart, selectionEnd)..maxOf(selectionStart, selectionEnd) }.forEach { draw(it.box, highlightPaint) }
        canvas.restore()
    }

    private fun charAt(x: Float, y: Float): Int {
        val page = image ?: return -1
        val point = floatArrayOf(x, y)
        inverse.mapPoints(point)
        val nx = point[0] / page.bitmap.width
        val ny = point[1] / page.bitmap.height
        return page.glyphs.firstOrNull { it.box.contains(nx, ny) }?.index
            ?: page.glyphs.minByOrNull { glyph -> abs(glyph.box.centerX() - nx) + abs(glyph.box.centerY() - ny) * 4 }
                ?.takeIf { abs(it.box.centerY() - ny) < 0.04f && abs(it.box.centerX() - nx) < 0.1f }?.index ?: -1
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { previous.set(event.x, event.y); moving = false; selectionStart = -1; selectionEnd = -1 }
            MotionEvent.ACTION_MOVE -> if (selectionStart >= 0) {
                val next = charAt(event.x, event.y); if (next >= 0) selectionEnd = next; invalidate()
            } else if (zoom > 1f && !scaleDetector.isInProgress && event.pointerCount == 1) {
                val dx = event.x - previous.x; val dy = event.y - previous.y
                if (abs(dx) + abs(dy) > 3f || moving) { moving = true; panX = (panX + dx / width).coerceIn(-2f, 2f); panY = (panY + dy / height).coerceIn(-2f, 2f); invalidate() }
                previous.set(event.x, event.y)
            }
            MotionEvent.ACTION_UP -> { if (selectionStart >= 0) onSelection?.invoke(selectionStart, selectionEnd) else if (moving) onViewChanged?.invoke() }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    fun clearSelection() { selectionStart = -1; selectionEnd = -1; invalidate() }
    fun recycle() { image = null }
}
