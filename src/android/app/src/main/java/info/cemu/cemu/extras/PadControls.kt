package info.cemu.cemu.extras

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import info.cemu.cemu.nativeinterface.NativeInput.VPADButton
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PadControls(
    context: Context,
    private val onButton: (Int, Boolean) -> Unit,
    private val onAxis: (Int, Float) -> Unit,
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density

    private fun dp(value: Int) = (value * density).roundToInt()

    init {
        button("ZL", VPADButton.ZL, Gravity.TOP or Gravity.START, 8, 48)
        button("L", VPADButton.L, Gravity.TOP or Gravity.START, 72, 48)
        button("ZR", VPADButton.ZR, Gravity.TOP or Gravity.END, 8, 48)
        button("R", VPADButton.R, Gravity.TOP or Gravity.END, 72, 48)

        button("▲", VPADButton.UP, Gravity.BOTTOM or Gravity.START, 56, 112)
        button("◀", VPADButton.LEFT, Gravity.BOTTOM or Gravity.START, 8, 64)
        button("▶", VPADButton.RIGHT, Gravity.BOTTOM or Gravity.START, 104, 64)
        button("▼", VPADButton.DOWN, Gravity.BOTTOM or Gravity.START, 56, 16)

        button("X", VPADButton.X, Gravity.BOTTOM or Gravity.END, 56, 112)
        button("Y", VPADButton.Y, Gravity.BOTTOM or Gravity.END, 104, 64)
        button("A", VPADButton.A, Gravity.BOTTOM or Gravity.END, 8, 64)
        button("B", VPADButton.B, Gravity.BOTTOM or Gravity.END, 56, 16)

        button("−", VPADButton.MINUS, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, -32, 8)
        button("+", VPADButton.PLUS, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 32, 8)

        stick(
            Gravity.BOTTOM or Gravity.START, 160,
            intArrayOf(VPADButton.STICKL_UP, VPADButton.STICKL_DOWN, VPADButton.STICKL_LEFT, VPADButton.STICKL_RIGHT)
        )
        stick(
            Gravity.BOTTOM or Gravity.END, 160,
            intArrayOf(VPADButton.STICKR_UP, VPADButton.STICKR_DOWN, VPADButton.STICKR_LEFT, VPADButton.STICKR_RIGHT)
        )
    }

    private fun button(label: String, id: Int, gravity: Int, horizontal: Int, vertical: Int) {
        val view = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 18f
            this.gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x66000000)
                setStroke(dp(1), 0x99FFFFFF.toInt())
            }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> onButton(id, true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onButton(id, false)
                }
                true
            }
        }
        val params = LayoutParams(dp(48), dp(48), gravity)
        if (gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.CENTER_HORIZONTAL) {
            view.translationX = dp(horizontal).toFloat()
        } else {
            params.leftMargin = dp(horizontal)
            params.rightMargin = dp(horizontal)
        }
        params.topMargin = dp(vertical)
        params.bottomMargin = dp(vertical)
        addView(view, params)
    }

    private fun stick(gravity: Int, horizontal: Int, axes: IntArray) {
        val params = LayoutParams(dp(96), dp(96), gravity)
        params.leftMargin = dp(horizontal)
        params.rightMargin = dp(horizontal)
        params.bottomMargin = dp(16)
        addView(Stick(context, axes), params)
    }

    private inner class Stick(context: Context, private val axes: IntArray) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var knobX = 0f
        private var knobY = 0f

        override fun onDraw(canvas: Canvas) {
            val radius = width / 2f
            paint.color = 0x55000000
            canvas.drawCircle(radius, radius, radius, paint)
            paint.color = 0xAAFFFFFF.toInt()
            canvas.drawCircle(radius + knobX * radius * 0.6f, radius + knobY * radius * 0.6f, radius * 0.4f, paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val radius = width / 2f
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                knobX = 0f
                knobY = 0f
            } else {
                val x = (event.x - radius) / radius
                val y = (event.y - radius) / radius
                val length = max(1f, hypot(x, y))
                knobX = x / length
                knobY = y / length
            }
            onAxis(axes[0], -min(knobY, 0f))
            onAxis(axes[1], max(knobY, 0f))
            onAxis(axes[2], -min(knobX, 0f))
            onAxis(axes[3], max(knobX, 0f))
            invalidate()
            return true
        }
    }
}
