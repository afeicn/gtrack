package com.gtrack.map.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.gtrack.map.R
import kotlin.math.roundToInt

/** 72dp hit area around a 56dp rail; only a rightward drag from the thumb confirms. */
class SlideConfirmView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class Action { START, STOP }

    private val railHeight = dp(56)
    private val thumbInset = dp(8)
    private val thumbSize = dp(48)
    private val railRect = RectF()
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cream)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            10f,
            resources.displayMetrics,
        )
    }
    private val thumb = TextView(context)
    private var action = Action.START
    private var dragging = false
    private var dragOffset = 0f
    private var flashAlpha = 0f
    private var confirming = false
    private var onConfirmed: (() -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        setWillNotDraw(false)

        thumb.apply {
            gravity = Gravity.CENTER
            textSize = 26f
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, R.color.cream))
            }
            isClickable = false
            isFocusable = false
            elevation = dp(2).toFloat()
        }
        addView(
            thumb,
            LayoutParams(thumbSize, thumbSize, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = thumbInset
            },
        )
        setAction(Action.START)
    }

    fun setOnSlideConfirmedListener(listener: () -> Unit) {
        onConfirmed = listener
    }

    fun setAction(value: Action) {
        action = value
        val color = if (value == Action.START) R.color.green else R.color.record
        val colorInt = ContextCompat.getColor(context, color)
        thumb.setTextColor(colorInt)
        thumb.text = if (value == Action.START) "→" else "■"
        thumb.textSize = if (value == Action.START) 28f else 15f
        contentDescription = if (value == Action.START) "滑动开始轨迹" else "滑动停止轨迹"
        flashAlpha = 0f
        confirming = false
        resetThumb()
        invalidate()
    }

    fun highlightTemporarily() {
        animate().cancel()
        scaleX = 1f
        scaleY = 1f
        animate().scaleX(1.045f).scaleY(1.045f).setDuration(170).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(190).start()
        }.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val top = (height - railHeight) / 2f
        railRect.set(0f, top, width.toFloat(), top + railHeight)

        railPaint.color = ContextCompat.getColor(context, R.color.track_rail_idle)
        canvas.drawRoundRect(railRect, railHeight / 2f, railHeight / 2f, railPaint)

        val baseColor = ContextCompat.getColor(
            context,
            if (action == Action.START) R.color.green else R.color.record,
        )
        val progress = if (confirming) 1f else {
            val travel = maxTravel()
            if (travel > 0f) (thumb.translationX / travel).coerceIn(0f, 1f) else 0f
        }
        if (progress > 0f || confirming) {
            railPaint.color = if (action == Action.START && progress >= 0.9f) {
                ContextCompat.getColor(context, R.color.green_bright)
            } else baseColor
            val fillEnd = if (confirming) width.toFloat()
            else (thumbInset + thumbSize / 2f + thumb.translationX).coerceIn(0f, width.toFloat())
            if (fillEnd > 0f) {
                canvas.drawRoundRect(
                    RectF(0f, top, fillEnd, top + railHeight),
                    railHeight / 2f,
                    railHeight / 2f,
                    railPaint,
                )
            }
        }

        if (flashAlpha > 0f) {
            railPaint.color = ContextCompat.getColor(context, R.color.cream)
            railPaint.alpha = (flashAlpha * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawRoundRect(railRect, railHeight / 2f, railHeight / 2f, railPaint)
            railPaint.alpha = 255
        }

        val label = if (action == Action.START) "滑动开始轨迹" else "滑动停止轨迹"
        val progressAlpha = if (dragging && !confirming) (1f - progress * 0.72f) else 1f
        labelPaint.alpha = (progressAlpha * 255f).roundToInt().coerceIn(0, 255)
        val baseline = railRect.centerY() - (labelPaint.ascent() + labelPaint.descent()) / 2f
        canvas.drawText(label, railRect.centerX(), baseline, labelPaint)
        labelPaint.alpha = 255
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                val thumbLeft = thumbInset + thumb.translationX
                val thumbTop = (height - thumb.height) / 2f
                dragging = event.x in (thumbLeft - dp(8))..(thumbLeft + thumb.width + dp(8)) &&
                    event.y in (thumbTop - dp(8))..(thumbTop + thumb.height + dp(8))
                if (dragging) dragOffset = event.x - thumbLeft
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    thumb.translationX = (event.x - dragOffset - thumbInset)
                        .coerceIn(0f, maxTravel())
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val travel = maxTravel()
                    val confirmed = travel > 0f && thumb.translationX / travel >= 0.9f
                    dragging = false
                    if (confirmed) confirm() else resetThumb()
                } else {
                    performClick()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                resetThumb()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun confirm() {
        confirming = true
        isEnabled = false
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        invalidate()
        ValueAnimator.ofFloat(0f, 0.42f, 0f).apply {
            duration = 230L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                flashAlpha = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    confirming = false
                    flashAlpha = 0f
                    resetThumb()
                    isEnabled = true
                    onConfirmed?.invoke()
                }
            })
            start()
        }
    }

    private fun maxTravel(): Float =
        (width - thumbInset - thumbSize - thumbInset).coerceAtLeast(0).toFloat()

    private fun resetThumb() {
        thumb.animate().cancel()
        thumb.animate()
            .translationX(0f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .setUpdateListener { invalidate() }
            .start()
        invalidate()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
