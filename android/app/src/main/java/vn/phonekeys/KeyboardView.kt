package vn.phonekeys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Vẽ bàn phím và xử lý đa chạm: giữ nhiều phím cùng lúc (W + Shift + Space…),
 * trượt ngón từ phím này sang phím khác cũng được.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, private val onReport: (ByteArray) -> Unit) : View(ctx) {

    var layout: KeyLayout = Layouts.game
        set(value) { releaseAll(); field = value; invalidate() }

    private val state = KeyState()
    private val pointers = HashMap<Int, Key>()      // pointerId -> phím đang chạm
    private var lastReport = ByteArray(8)

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2B2F3A") }
    private val modPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3A3350") }
    private val downPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4F8CFF") }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    init { setBackgroundColor(Color.parseColor("#14161C")) }

    private fun cellW() = width / layout.cols
    private fun cellH() = height / layout.rows

    override fun onDraw(canvas: Canvas) {
        val cw = cellW(); val ch = cellH()
        val pad = minOf(cw, ch) * 0.06f
        val radius = minOf(cw, ch) * 0.18f
        textPaint.textSize = minOf(cw, ch) * 0.32f
        for (k in layout.keys) {
            rect.set(k.x * cw + pad, k.y * ch + pad, (k.x + k.w) * cw - pad, (k.y + k.h) * ch - pad)
            val paint = when {
                state.isHeld(k.code) -> downPaint
                Hid.isModifier(k.code) -> modPaint
                else -> keyPaint
            }
            canvas.drawRoundRect(rect, radius, radius, paint)
            val ty = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2
            canvas.drawText(k.label, rect.centerX(), ty, textPaint)
        }
    }

    private fun keyAt(px: Float, py: Float): Key? {
        val gx = px / cellW(); val gy = py / cellH()
        return layout.keys.firstOrNull { gx >= it.x && gx < it.x + it.w && gy >= it.y && gy < it.y + it.h }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                setPointer(e.getPointerId(i), keyAt(e.getX(i), e.getY(i)))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                setPointer(e.getPointerId(i), keyAt(e.getX(i), e.getY(i)))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                setPointer(e.getPointerId(e.actionIndex), null)
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        return true
    }

    private fun setPointer(id: Int, key: Key?) {
        val old = pointers[id]
        if (old === key) return
        if (old != null) state.release(old.code)
        if (key != null) {
            pointers[id] = key
            state.press(key.code)
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else {
            pointers.remove(id)
        }
        emit()
    }

    fun releaseAll() {
        pointers.clear(); state.clear(); emit()
    }

    private fun emit() {
        val r = state.report()
        if (!r.contentEquals(lastReport)) {
            lastReport = r
            onReport(r)
        }
        invalidate()
    }
}
