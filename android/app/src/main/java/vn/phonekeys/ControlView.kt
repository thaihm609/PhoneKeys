package vn.phonekeys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** Vẽ một trang điều khiển và xử lý đa chạm cho mọi loại thành phần. */
@SuppressLint("ViewConstructor")
class ControlView(ctx: Context, private val input: InputState, private val hid: HidDevice) : View(ctx) {

    var panel: Panel = Panels.gameKeyboard
        set(value) { releaseAll(); field = value; relayout(); invalidate() }

    /** Trang đang hiển thị: bố cục dọc riêng nếu màn hình đang dọc. */
    private val cur: Panel
        get() = if (height > width) panel.portraitVariant ?: panel else panel

    var touchSpeed = 1.5f
    var haptics = true

    private class Track(var el: Element?, val downX: Float, val downY: Float) {
        val downT = SystemClock.uptimeMillis()
        var lastX = downX
        var lastY = downY
        var originX = downX
        var originY = downY
        var knobX = 0f
        var knobY = 0f
        var dirMask = 0
    }

    private val tracks = HashMap<Int, Track>()
    private var scrollAcc = 0f
    private var tpFingers = 0          // số ngón tối đa trong cử chỉ touchpad hiện tại
    private var tpMoved = false
    private var tpStart = 0L
    private val slop = 12f * resources.displayMetrics.density
    private val scrollStep = 28f * resources.displayMetrics.density

    // ---------- Màu & bút vẽ ----------
    private fun paint(c: String) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(c) }
    private val pKey = paint("#2B2F3A")
    private val pMod = paint("#363247")
    private val pRound = paint("#2F3B52")
    private val pDown = paint("#4F8CFF")
    private val pArea = paint("#1E222B")
    private val pLine = paint("#3A4150").apply { style = Paint.Style.STROKE; strokeWidth = 2f * resources.displayMetrics.density }
    private val pKnob = paint("#4F8CFF")
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val pHint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7B8496"); textAlign = Paint.Align.CENTER }
    private val r = RectF()

    init { setBackgroundColor(Color.parseColor("#14161C")) }

    private fun cw() = width / cur.cols
    private fun ch() = height / cur.rows

    /** Kích thước 1 ô (ô vuông với trang square). */
    private fun unit() = if (origins.isNotEmpty()) min(ux, uy) else min(cw(), ch())

    // ----- Bố cục theo cụm: gốc toạ độ cho từng cụm (trái / giữa / phải) -----
    private var ux = 1f
    private var uy = 1f
    private val origins = HashMap<Int, android.graphics.PointF>()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        releaseAll()
        relayout()
    }

    /**
     * Màn ngang (trang square): cụm trái bám mép trái, cụm giữa ở giữa, cụm phải bám mép phải.
     * Màn dọc (square hoặc stack): các cụm xếp chồng, rộng hết màn hình, canh sát đáy
     * (gần ngón cái) và chừa lề cho góc bo màn hình.
     */
    private fun relayout() {
        origins.clear()
        val p = cur
        if (width == 0 || height == 0) return
        val portrait = height > width
        if (portrait && (p.square || p.stack)) {
            val boxes = p.portraitOrder.mapNotNull { a ->
                val els = p.elements.filter { it.anchor == a }
                if (els.isEmpty()) null
                else a to RectF(els.minOf { it.x }, els.minOf { it.y }, els.maxOf { it.x + it.w }, els.maxOf { it.y + it.h })
            }
            if (boxes.isEmpty()) return
            val gap = 0.35f
            val bottomMargin = 0.35f
            val totalH = boxes.sumOf { it.second.height().toDouble() }.toFloat() + gap * (boxes.size - 1) + bottomMargin
            val maxW = boxes.maxOf { it.second.width() } + 0.2f
            var x = width / maxW
            var y = height / totalH
            if (p.square) { val u = min(x, y); x = u; y = u } else y = min(y, x * 1.3f)
            ux = x; uy = y
            var top = height - totalH * uy
            for ((a, b) in boxes) {
                origins[a] = android.graphics.PointF((width - b.width() * ux) / 2f - b.left * ux, top - b.top * uy)
                top += (b.height() + gap) * uy
            }
            return
        }
        if (p.square) {
            val u = min(width / p.cols, height / p.rows)
            ux = u; uy = u
            val y0 = (height - p.rows * u) / 2f
            origins[ANCHOR_L] = android.graphics.PointF(0f, y0)
            origins[ANCHOR_C] = android.graphics.PointF(width / 2f, y0)
            origins[ANCHOR_R] = android.graphics.PointF(width - p.side * u, y0)
        }
    }

    private fun rectOf(e: Element, out: RectF = r, pad: Float = unit() * 0.05f): RectF {
        val o = if (origins.isNotEmpty()) origins[e.anchor] else null
        if (o == null) {
            out.set(e.x * cw() + pad, e.y * ch() + pad, (e.x + e.w) * cw() - pad, (e.y + e.h) * ch() - pad)
        } else {
            out.set(o.x + e.x * ux + pad, o.y + e.y * uy + pad, o.x + (e.x + e.w) * ux - pad, o.y + (e.y + e.h) * uy - pad)
        }
        return out
    }

    private val hitRect = RectF()
    private fun hit(x: Float, y: Float): Element? =
        cur.elements.lastOrNull { rectOf(it, hitRect, 0f).contains(x, y) }

    // ================= Vẽ =================

    override fun onDraw(canvas: Canvas) {
        val unit = unit()
        val radius = unit * 0.18f
        for (e in cur.elements) {
            val rc = rectOf(e)
            when (e) {
                is Btn -> {
                    val held = tracks.values.any { it.el === e }
                    val p = when {
                        held -> pDown
                        e.style == 2 -> faceColor(e) ?: pRound
                        e.style == 1 -> pMod
                        else -> pKey
                    }
                    if (e.style == 2) canvas.drawCircle(rc.centerX(), rc.centerY(), min(rc.width(), rc.height()) / 2, p)
                    else canvas.drawRoundRect(rc, radius, radius, p)
                    pText.textSize = (min(rc.width(), rc.height()) * 0.36f).coerceAtMost(unit * 0.4f)
                    label(canvas, e.label, rc, pText)
                }
                is Touchpad -> {
                    canvas.drawRoundRect(rc, radius, radius, pArea)
                    pHint.textSize = unit * 0.3f
                    label(canvas, "1 ngón: di chuột · chạm: click · 2 ngón: cuộn / chạm = chuột phải", rc, pHint)
                }
                is ScrollStrip -> {
                    canvas.drawRoundRect(rc, radius, radius, pArea)
                    val step = scrollStep
                    var y = rc.top + ((scrollAcc % step) + step) % step
                    while (y < rc.bottom) {
                        canvas.drawLine(rc.left + rc.width() * 0.3f, y, rc.right - rc.width() * 0.3f, y, pLine)
                        y += step
                    }
                    pHint.textSize = unit * 0.3f
                    label(canvas, "⇕", rc, pHint)
                }
                is Stick -> {
                    val t = tracks.values.firstOrNull { it.el === e }
                    val base = min(rc.width(), rc.height()) * 0.36f
                    canvas.drawCircle(rc.centerX(), rc.centerY(), min(rc.width(), rc.height()) * 0.48f, pArea)
                    val cx = t?.originX ?: rc.centerX()
                    val cy = t?.originY ?: rc.centerY()
                    canvas.drawCircle(cx, cy, base, pLine)
                    canvas.drawCircle(cx + (t?.knobX ?: 0f) * base, cy + (t?.knobY ?: 0f) * base, base * 0.45f, pKnob)
                    if (t == null) {
                        pHint.textSize = unit * 0.28f
                        canvas.drawText(if (e.right) "R" else "L", rc.centerX(), rc.centerY() - (pHint.descent() + pHint.ascent()) / 2, pHint)
                    }
                }
                is DPad -> {
                    val mask = tracks.values.filter { it.el === e }.fold(0) { m, t -> m or t.dirMask }
                    drawDpad(canvas, rc, mask, radius)
                }
            }
        }
    }

    // Màu nút A/B/X/Y kiểu Xbox (đã làm dịu cho nền tối)
    private val faceA = paint("#2E7D4F")
    private val faceB = paint("#9E3B3B")
    private val faceX = paint("#2F5FA8")
    private val faceY = paint("#A88A2A")
    private fun faceColor(b: Btn): Paint? = when ((b.action as? Action.Pad)?.button) {
        Hid.PAD_A -> faceA; Hid.PAD_B -> faceB; Hid.PAD_X -> faceX; Hid.PAD_Y -> faceY
        else -> null
    }

    private fun label(c: Canvas, text: String, rc: RectF, p: Paint) {
        // Xuống dòng đơn giản nếu chữ dài hơn ô
        if (p.measureText(text) <= rc.width() * 0.92f) {
            c.drawText(text, rc.centerX(), rc.centerY() - (p.descent() + p.ascent()) / 2, p)
            return
        }
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var cur = ""
        for (w in words) {
            val t = if (cur.isEmpty()) w else "$cur $w"
            if (p.measureText(t) > rc.width() * 0.92f && cur.isNotEmpty()) { lines += cur; cur = w } else cur = t
        }
        if (cur.isNotEmpty()) lines += cur
        val lh = p.textSize * 1.15f
        var y = rc.centerY() - lh * (lines.size - 1) / 2 - (p.descent() + p.ascent()) / 2
        for (l in lines) { c.drawText(l, rc.centerX(), y, p); y += lh }
    }

    private fun drawDpad(c: Canvas, rc: RectF, mask: Int, radius: Float) {
        val s = min(rc.width(), rc.height())
        val cx = rc.centerX(); val cy = rc.centerY()
        val arm = s / 3f
        val cells = listOf(
            0 to RectF(cx - arm / 2, cy - arm * 1.5f, cx + arm / 2, cy - arm / 2),  // lên
            1 to RectF(cx + arm / 2, cy - arm / 2, cx + arm * 1.5f, cy + arm / 2),  // phải
            2 to RectF(cx - arm / 2, cy + arm / 2, cx + arm / 2, cy + arm * 1.5f),  // xuống
            3 to RectF(cx - arm * 1.5f, cy - arm / 2, cx - arm / 2, cy + arm / 2),  // trái
        )
        c.drawRect(cx - arm / 2, cy - arm / 2, cx + arm / 2, cy + arm / 2, pKey)
        val arrows = arrayOf("▲", "▶", "▼", "◀")
        pText.textSize = arm * 0.4f
        for ((d, cell) in cells) {
            c.drawRoundRect(cell, radius, radius, if (mask and (1 shl d) != 0) pDown else pKey)
            c.drawText(arrows[d], cell.centerX(), cell.centerY() - (pText.descent() + pText.ascent()) / 2, pText)
        }
    }

    // ================= Chạm =================

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) requestUnbufferedDispatch(e)
                val i = e.actionIndex
                val x = e.getX(i); val y = e.getY(i)
                val t = Track(hit(x, y), x, y)
                tracks[e.getPointerId(i)] = t
                begin(t)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val t = tracks[e.getPointerId(i)] ?: continue
                    move(t, e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val t = tracks.remove(e.getPointerId(e.actionIndex))
                if (t != null) end(t)
            }
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        invalidate()
        return true
    }

    private fun tick() { if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    private fun begin(t: Track) {
        when (val el = t.el) {
            is Btn -> { input.press(el.action); tick() }
            is Stick -> { t.knobX = 0f; t.knobY = 0f; input.setStick(el.right, 0f, 0f) }
            is DPad -> updateDpad(t, el, t.downX, t.downY)
            is Touchpad -> {
                val others = tracks.values.count { it.el is Touchpad }
                if (others <= 1) { tpFingers = 1; tpMoved = false; tpStart = t.downT } else tpFingers = maxOf(tpFingers, others)
            }
            is ScrollStrip, null -> {}
        }
    }

    private fun move(t: Track, x: Float, y: Float) {
        val dx = x - t.lastX; val dy = y - t.lastY
        t.lastX = x; t.lastY = y
        when (val el = t.el) {
            is Btn, null -> {
                // Trượt ngón sang nút khác
                val n = hit(x, y)
                if (n !== el && (el is Btn || n is Btn)) {
                    if (el is Btn) input.release(el.action)
                    if (n is Btn) { input.press(n.action); tick(); t.el = n } else t.el = null
                }
            }
            is Stick -> {
                val rc = rectOf(el, RectF())
                val base = min(rc.width(), rc.height()) * 0.36f
                var vx = (x - t.originX) / base
                var vy = (y - t.originY) / base
                val len = hypot(vx, vy)
                if (len > 1f) {
                    // Kéo quá xa: dời tâm theo ngón (cần nổi)
                    t.originX = x - vx / len * base; t.originY = y - vy / len * base
                    vx /= len; vy /= len
                }
                t.knobX = vx; t.knobY = vy
                input.setStick(el.right, vx, vy)
            }
            is DPad -> updateDpad(t, el, x, y)
            is Touchpad -> {
                if (hypot(x - t.downX, y - t.downY) > slop) tpMoved = true
                val fingers = tracks.values.count { it.el is Touchpad }
                if (fingers >= 2) {
                    scroll(dy / fingers)
                } else {
                    val speed = hypot(dx, dy)
                    val accel = 1f + (speed / 25f).coerceAtMost(1.5f)
                    hid.mouseMove(dx * touchSpeed * accel, dy * touchSpeed * accel)
                }
            }
            is ScrollStrip -> scroll(dy)
        }
    }

    private fun scroll(dy: Float) {
        scrollAcc += dy
        val ticks = (scrollAcc / scrollStep).toInt()
        if (ticks != 0) {
            scrollAcc -= ticks * scrollStep
            hid.mouseScroll(ticks.toFloat())
            tick()
        }
    }

    private fun end(t: Track) {
        when (val el = t.el) {
            is Btn -> input.release(el.action)
            is Stick -> input.setStick(el.right, 0f, 0f)
            is DPad -> setDirs(t, 0)
            is Touchpad -> {
                val remaining = tracks.values.count { it.el is Touchpad }
                if (remaining == 0 && !tpMoved && SystemClock.uptimeMillis() - tpStart < 250) {
                    input.click(if (tpFingers >= 2) Hid.MOUSE_RIGHT else Hid.MOUSE_LEFT)
                    tick()
                }
            }
            is ScrollStrip, null -> {}
        }
    }

    private fun updateDpad(t: Track, el: DPad, x: Float, y: Float) {
        val rc = rectOf(el, RectF())
        val vx = x - rc.centerX(); val vy = y - rc.centerY()
        val dead = min(rc.width(), rc.height()) * 0.12f
        val mask = if (hypot(vx, vy) < dead) 0 else {
            val sector = (((atan2(vy, vx) + PI / 8 + 2 * PI) / (PI / 4)).toInt()) % 8
            // 0 phải, 1 phải-xuống, 2 xuống, 3 xuống-trái, 4 trái, 5 trái-lên, 6 lên, 7 lên-phải
            when (sector) {
                0 -> 0b0010; 1 -> 0b0110; 2 -> 0b0100; 3 -> 0b1100
                4 -> 0b1000; 5 -> 0b1001; 6 -> 0b0001; else -> 0b0011
            }
        }
        setDirs(t, mask)
    }

    private fun setDirs(t: Track, mask: Int) {
        if (mask == t.dirMask) return
        for (d in 0..3) {
            val was = t.dirMask and (1 shl d) != 0
            val now = mask and (1 shl d) != 0
            if (was && !now) input.release(Action.DIRS[d])
            if (!was && now) input.press(Action.DIRS[d])
        }
        if (mask != 0) tick()
        t.dirMask = mask
    }

    fun releaseAll() {
        tracks.clear()
        scrollAcc = 0f
        input.releaseAll()
        invalidate()
    }
}
