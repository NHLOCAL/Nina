package org.nina.app.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import kotlin.math.abs
import kotlin.math.roundToInt

/** Handles follow the visible page, independent of its source orientation. */
enum class PdfCropHandle(val label: String, val x: Int, val y: Int) {
    TOP_LEFT("חיתוך שמאל למעלה", -1, -1), TOP("חיתוך למעלה", 0, -1),
    TOP_RIGHT("חיתוך ימין למעלה", 1, -1), RIGHT("חיתוך ימין", 1, 0),
    BOTTOM_RIGHT("חיתוך ימין למטה", 1, 1), BOTTOM("חיתוך למטה", 0, 1),
    BOTTOM_LEFT("חיתוך שמאל למטה", -1, 1), LEFT("חיתוך שמאל", -1, 0)
}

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
    var onCropDraftChanged: ((RectF) -> Unit)? = null
    private var draft: RectF? = null
    val isCropEditing: Boolean get() = draft != null
    val cropDraft: RectF? get() = draft?.let(::RectF)
    private var selectedHandle = PdfCropHandle.LEFT
    private var draggingHandle: PdfCropHandle? = null
    private var dragOrigin = PointF()
    private var dragFrame = RectF()
    private val density = resources.displayMetrics.density
    private val cropShade = Paint().apply { color = Color.argb(120, 0, 0, 0) }
    private val cropFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1.5f * density
    }
    private val cropGripPaint = Paint().apply { color = Color.WHITE }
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
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean { if (!isCropEditing) { onTap?.invoke(event.x); performClick() }; return true }
        override fun onLongPress(event: MotionEvent) { if (!isCropEditing) { selectionStart = charAt(event.x, event.y); selectionEnd = selectionStart; invalidate() } }
        override fun onDoubleTap(event: MotionEvent): Boolean { zoom = if (zoom > 1f) 1f else 2f; panX = 0f; panY = 0f; onViewChanged?.invoke(); invalidate(); return true }
    })

    private val cropAccessibility = object : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int =
            if (isCropEditing) handleAt(x, y)?.ordinal?.plus(1) ?: INVALID_ID else INVALID_ID

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            if (isCropEditing && cropPageBounds() != null) PdfCropHandle.entries.forEach { virtualViewIds.add(it.ordinal + 1) }
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val handle = PdfCropHandle.entries[virtualViewId - 1]
            node.contentDescription = handle.label
            node.className = "android.widget.SeekBar"
            node.isFocusable = true
            node.isEnabled = isCropEditing
            node.isSelected = selectedHandle == handle
            val bounds = handleBounds(handle) ?: RectF(0f, 0f, 1f, 1f)
            node.setBoundsInParent(Rect(bounds.left.toInt(), bounds.top.toInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt()))
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, "הגדלת החיתוך"))
            node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD, "הפחתת החיתוך"))
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (!isCropEditing) return false
            val handle = PdfCropHandle.entries.getOrNull(virtualViewId - 1) ?: return false
            selectedHandle = handle
            return when (action) {
                AccessibilityNodeInfoCompat.ACTION_CLICK -> { requestFocus(); invalidate(); true }
                AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD -> { nudgeCropHandle(handle, .01f); true }
                AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD -> { nudgeCropHandle(handle, -.01f); true }
                else -> false
            }
        }
    }

    init {
        setBackgroundColor(Color.WHITE)
        isFocusable = true
        isFocusableInTouchMode = true
        contentDescription = READING_DESCRIPTION
        ViewCompat.setAccessibilityDelegate(this, cropAccessibility)
    }

    fun beginCropEditing(initial: RectF = crop) {
        clearSelection()
        draft = validCrop(initial)
        contentDescription = "עריכת חיתוך שוליים"
        cropAccessibility.invalidateRoot()
        requestFocus()
        invalidate()
    }

    fun updateCropDraft(value: RectF, notify: Boolean = true) {
        if (!isCropEditing) return
        val next = validCrop(value)
        if (next == draft) return
        draft = next
        cropAccessibility.invalidateRoot()
        invalidate()
        if (notify) onCropDraftChanged?.invoke(RectF(next))
    }

    fun endCropEditing() {
        draft = null
        draggingHandle = null
        contentDescription = READING_DESCRIPTION
        cropAccessibility.invalidateRoot()
        invalidate()
    }

    /** View-local pixels; recompute so input never depends on the timing of the last draw. */
    fun cropPageBounds(): RectF? {
        if (!isCropEditing || updateTransform() == null) return null
        val bitmap = image?.bitmap ?: return null
        return RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()).also(transform::mapRect)
    }

    fun cropDraftBounds(): RectF? {
        val rect = draft ?: return null
        if (updateTransform() == null) return null
        val bitmap = image?.bitmap ?: return null
        return RectF(rect.left * bitmap.width, rect.top * bitmap.height,
            rect.right * bitmap.width, rect.bottom * bitmap.height).also(transform::mapRect)
    }

    private fun updateTransform(): RectF? {
        val bitmap = image?.bitmap?.takeUnless { it.isRecycled } ?: return null
        if (width == 0 || height == 0) return null
        val source = if (isCropEditing) RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
            else RectF(crop.left * bitmap.width, crop.top * bitmap.height, crop.right * bitmap.width, crop.bottom * bitmap.height)
        val rotatedWidth = if (rotation % 180 == 0) source.width() else source.height()
        val rotatedHeight = if (rotation % 180 == 0) source.height() else source.width()
        val inset = if (isCropEditing) 12f * density else 0f
        val scale = minOf((width - 2 * inset).coerceAtLeast(1f) / rotatedWidth,
            (height - 2 * inset).coerceAtLeast(1f) / rotatedHeight) * if (isCropEditing) 1f else zoom
        transform.reset()
        transform.postTranslate(-source.centerX(), -source.centerY())
        transform.postRotate(rotation.toFloat())
        transform.postScale(scale, scale)
        transform.postTranslate(width / 2f + if (isCropEditing) 0f else panX * width,
            height / 2f + if (isCropEditing) 0f else panY * height)
        transform.invert(inverse)
        return source
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val page = image ?: return
        val bitmap = page.bitmap
        if (bitmap.isRecycled) return
        val source = updateTransform() ?: return
        val offset = 128f * (1f - contrast)
        bitmapPaint.colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(contrast,0f,0f,0f,offset, 0f,contrast,0f,0f,offset, 0f,0f,contrast,0f,offset, 0f,0f,0f,1f,0f)))
        canvas.save()
        canvas.concat(transform)
        canvas.clipRect(source)
        canvas.drawBitmap(bitmap, 0f, 0f, bitmapPaint)
        fun draw(rect: RectF, paint: Paint) = canvas.drawRect(RectF(rect.left * bitmap.width, rect.top * bitmap.height,
            rect.right * bitmap.width, rect.bottom * bitmap.height), paint)
        if (!isCropEditing) {
            highlights.forEach { draw(it, highlightPaint) }
            searchHighlights.forEach { draw(it, outlinePaint) }
            if (selectionStart >= 0) page.glyphs.filter { it.index in minOf(selectionStart, selectionEnd)..maxOf(selectionStart, selectionEnd) }.forEach { draw(it.box, highlightPaint) }
        }
        canvas.restore()
        if (isCropEditing) drawCropEditor(canvas)
    }

    private fun drawCropEditor(canvas: Canvas) {
        val page = cropPageBounds() ?: return
        val frame = cropDraftBounds() ?: return
        canvas.drawRect(page.left, page.top, page.right, frame.top, cropShade)
        canvas.drawRect(page.left, frame.bottom, page.right, page.bottom, cropShade)
        canvas.drawRect(page.left, frame.top, frame.left, frame.bottom, cropShade)
        canvas.drawRect(frame.right, frame.top, page.right, frame.bottom, cropShade)
        // A white underlay keeps the thin frame legible on dark page content.
        cropFramePaint.color = Color.WHITE; cropFramePaint.strokeWidth = 3.5f * density
        canvas.drawRect(frame, cropFramePaint)
        cropFramePaint.color = Color.BLACK; cropFramePaint.strokeWidth = 1.5f * density
        canvas.drawRect(frame, cropFramePaint)
        PdfCropHandle.entries.forEach { handle ->
            val center = handleCenter(handle, frame)
            val halfWidth = (if (handle.x == 0) 10f else if (handle.y == 0) 3f else 4f) * density
            val halfHeight = (if (handle.y == 0) 10f else if (handle.x == 0) 3f else 4f) * density
            val grip = RectF(center.x - halfWidth, center.y - halfHeight, center.x + halfWidth, center.y + halfHeight)
            cropGripPaint.color = if (draggingHandle == handle) Color.BLACK else Color.WHITE
            canvas.drawRect(grip, cropGripPaint)
            canvas.drawRect(grip, cropFramePaint)
        }
    }

    private fun handleCenter(handle: PdfCropHandle, frame: RectF) = PointF(
        when (handle.x) { -1 -> frame.left; 1 -> frame.right; else -> frame.centerX() },
        when (handle.y) { -1 -> frame.top; 1 -> frame.bottom; else -> frame.centerY() })

    private fun handleBounds(handle: PdfCropHandle): RectF? {
        val frame = cropDraftBounds() ?: return null
        val center = handleCenter(handle, frame)
        val half = 24f * density
        return RectF((center.x - half).coerceAtLeast(0f), (center.y - half).coerceAtLeast(0f),
            (center.x + half).coerceAtMost(width.toFloat()), (center.y + half).coerceAtMost(height.toFloat()))
    }

    private fun handleAt(x: Float, y: Float): PdfCropHandle? {
        val frame = cropDraftBounds() ?: return null
        return PdfCropHandle.entries.filter { handleBounds(it)?.contains(x, y) == true }.minByOrNull {
            val center = handleCenter(it, frame)
            (center.x - x) * (center.x - x) + (center.y - y) * (center.y - y)
        }
    }

    /** A positive fraction moves the chosen visible edge inward. */
    fun nudgeCropHandle(handle: PdfCropHandle, fraction: Float) {
        val frame = cropDraftBounds() ?: return
        val page = cropPageBounds() ?: return
        selectedHandle = handle
        moveCropHandle(handle, frame, -handle.x * page.width() * fraction, -handle.y * page.height() * fraction)
    }

    private fun moveCropHandle(handle: PdfCropHandle, initial: RectF, dx: Float, dy: Float) {
        val page = cropPageBounds() ?: return
        val frame = RectF(initial)
        val minWidth = page.width() * MIN_CROP_SIZE
        val minHeight = page.height() * MIN_CROP_SIZE
        if (handle.x == -1) frame.left = (initial.left + dx).coerceIn(page.left, (initial.right - minWidth).coerceAtLeast(page.left))
        if (handle.x == 1) frame.right = (initial.right + dx).coerceIn((initial.left + minWidth).coerceAtMost(page.right), page.right)
        if (handle.y == -1) frame.top = (initial.top + dy).coerceIn(page.top, (initial.bottom - minHeight).coerceAtLeast(page.top))
        if (handle.y == 1) frame.bottom = (initial.bottom + dy).coerceIn((initial.top + minHeight).coerceAtMost(page.bottom), page.bottom)
        inverse.mapRect(frame)
        val bitmap = image?.bitmap ?: return
        updateCropDraft(RectF(frame.left / bitmap.width, frame.top / bitmap.height,
            frame.right / bitmap.width, frame.bottom / bitmap.height))
    }

    private fun cropTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestFocus()
                draggingHandle = handleAt(event.x, event.y)
                draggingHandle?.let { selectedHandle = it }
                dragOrigin.set(event.x, event.y)
                dragFrame = cropDraftBounds() ?: RectF()
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> draggingHandle?.let {
                if (event.pointerCount == 1) moveCropHandle(it, dragFrame, event.x - dragOrigin.x, event.y - dragOrigin.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) draggingHandle?.let {
                    moveCropHandle(it, dragFrame, event.x - dragOrigin.x, event.y - dragOrigin.y)
                }
                draggingHandle = null
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        (isCropEditing && cropAccessibility.dispatchHoverEvent(event)) || super.dispatchHoverEvent(event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isCropEditing) {
            val page = cropPageBounds()
            val frame = cropDraftBounds()
            if (page != null && frame != null) {
                val dx = when (keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> -.01f; KeyEvent.KEYCODE_DPAD_RIGHT -> .01f; else -> 0f }
                val dy = when (keyCode) { KeyEvent.KEYCODE_DPAD_UP -> -.01f; KeyEvent.KEYCODE_DPAD_DOWN -> .01f; else -> 0f }
                if (dx != 0f || dy != 0f) {
                    moveCropHandle(selectedHandle, frame, dx * page.width(), dy * page.height())
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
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
        if (isCropEditing) return cropTouch(event)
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

    private fun validCrop(value: RectF): RectF {
        if (!listOf(value.left, value.top, value.right, value.bottom).all(Float::isFinite)) return RectF(0f, 0f, 1f, 1f)
        val left = value.left.coerceIn(0f, 1f - MIN_CROP_SIZE)
        val top = value.top.coerceIn(0f, 1f - MIN_CROP_SIZE)
        return RectF(left, top, value.right.coerceIn(left + MIN_CROP_SIZE, 1f), value.bottom.coerceIn(top + MIN_CROP_SIZE, 1f))
    }

    private companion object {
        const val MIN_CROP_SIZE = .1001f
        const val READING_DESCRIPTION = "עמוד PDF; לחיצה ארוכה לבחירת טקסט, שתי אצבעות לזום"
    }
}
