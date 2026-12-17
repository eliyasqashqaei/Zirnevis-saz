package com.farsisub.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import com.google.android.material.card.MaterialCardView

/**
 * Material card with a slowly rotating rainbow (RGB) border.
 * Used for the info/setting cards. Model cards keep the plain stroke so the
 * selected model can still be shown with a red border.
 */
class RgbBorderCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialCardViewStyle
) : MaterialCardView(context, attrs, defStyleAttr) {

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val borderRect = RectF()
    private val shaderMatrix = Matrix()
    private var shaderCenterX = Float.NaN
    private var shaderCenterY = Float.NaN

    init {
        // The card's own static stroke is replaced by the animated border drawn below.
        strokeWidth = 0
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val half = borderPaint.strokeWidth / 2f
        borderRect.set(half, half, w - half, h - half)
        val radius = (cardCornerRadius - half).coerceAtLeast(0f)
        val cx = w / 2f
        val cy = h / 2f

        if (cx != shaderCenterX || cy != shaderCenterY) {
            shaderCenterX = cx
            shaderCenterY = cy
            borderPaint.shader = SweepGradient(cx, cy, RAINBOW, null)
        }

        // One full turn every 4 seconds.
        val angle = (SystemClock.uptimeMillis() % 4000L) * 360f / 4000f
        shaderMatrix.setRotate(angle, cx, cy)
        borderPaint.shader?.setLocalMatrix(shaderMatrix)
        canvas.drawRoundRect(borderRect, radius, radius, borderPaint)

        if (isAttachedToWindow && isShown) {
            postInvalidateOnAnimation()
        }
    }

    private companion object {
        val RAINBOW = intArrayOf(
            0xFFFF3B30.toInt(), // red
            0xFFFF9500.toInt(), // orange
            0xFFFFD60A.toInt(), // yellow
            0xFF34C759.toInt(), // green
            0xFF32ADE6.toInt(), // cyan
            0xFF0A84FF.toInt(), // blue
            0xFFAF52DE.toInt(), // purple
            0xFFFF2D95.toInt(), // pink
            0xFFFF3B30.toInt()  // red again for a seamless loop
        )
    }
}
