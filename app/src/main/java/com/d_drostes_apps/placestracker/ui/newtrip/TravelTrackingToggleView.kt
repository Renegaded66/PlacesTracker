package com.d_drostes_apps.placestracker.ui.newtrip

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator
import com.d_drostes_apps.placestracker.R
import com.google.android.material.color.MaterialColors
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Eigener, animierter Live-Tracking-Schalter (kein Standard-Android-Switch):
 * Pill-Fahrt mit Fahrbahn-Punkten, gleitendem Thumb mit federndem Overshoot,
 * Puls-Halo und kleinen Funken beim Einschalten.
 */
class TravelTrackingToggleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var checked = false
    private var animProgress = 0f
    private var pulseProgress = 0f
    private var toggleAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var checkedListener: ((Boolean) -> Unit)? = null

    private val primaryColor: Int = try {
        MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.parseColor("#FF7A45"))
    } catch (_: Exception) {
        Color.parseColor("#FF7A45")
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
        color = Color.parseColor("#1B1D22")
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackRect = RectF()

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { toggle() }
        contentDescription = context.getString(R.string.live_tracking_pill)
    }

    var isChecked: Boolean
        get() = checked
        set(value) = setChecked(value, animate = true, notify = true)

    fun setChecked(checked: Boolean, animate: Boolean = true, notify: Boolean = false) {
        if (this.checked == checked) {
            if (!animate) {
                animProgress = if (checked) 1f else 0f
                invalidate()
            }
            return
        }
        this.checked = checked
        cancelToggleAnimator()
        if (animate && isAttachedToWindow) {
            val start = animProgress
            val target = if (checked) 1f else 0f
            toggleAnimator = ValueAnimator.ofFloat(start, target).apply {
                duration = 340L
                interpolator = OvershootInterpolator(1.5f)
                addUpdateListener {
                    animProgress = (it.animatedValue as Float).coerceIn(0f, 1.08f)
                    invalidate()
                }
                start()
            }
        } else {
            animProgress = if (checked) 1f else 0f
        }
        updatePulse()
        invalidate()
        if (notify) checkedListener?.invoke(checked)
    }

    fun setOnCheckedChangeListener(listener: ((Boolean) -> Unit)?) {
        checkedListener = listener
    }

    fun toggle() {
        isChecked = !checked
    }

    private fun cancelToggleAnimator() {
        toggleAnimator?.cancel()
        toggleAnimator = null
    }

    private fun updatePulse() {
        if (checked) {
            if (pulseAnimator == null) {
                pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1300L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    addUpdateListener {
                        pulseProgress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            pulseAnimator?.cancel()
            pulseAnimator = null
            pulseProgress = 0f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updatePulse()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pulseAnimator?.cancel()
        pulseAnimator = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = dp(108f).toInt()
        val desiredH = dp(56f).toInt()
        val w = resolveSize(desiredW, widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val padX = dp(4f)
        val padY = dp(9f)
        val radius = (h - padY * 2f) / 2f
        trackRect.set(padX, padY, w - padX, h - padY)

        // Track: OFF = dunkle Schiene, ON = Farbverlauf in Markenfarbe
        if (checked || animProgress > 0f) {
            val light = lerpColor(primaryColor, Color.WHITE, 0.28f)
            val dark = lerpColor(primaryColor, Color.parseColor("#1B1D22"), 0.20f)
            trackPaint.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(light, primaryColor, dark), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        } else {
            trackPaint.shader = null
        }
        trackPaint.color = if (checked || animProgress > 0f) Color.WHITE else Color.parseColor("#23262C")
        trackPaint.alpha = if (checked || animProgress > 0f) (255 * animProgress.coerceIn(0f, 1f)).toInt() else 255
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        // Track-Rand (comic-haft dick)
        trackStroke.color = if (checked) Color.WHITE.withAlpha(220) else Color.parseColor("#4B505C")
        canvas.drawRoundRect(trackRect, radius, radius, trackStroke)

        val trackCenterY = trackRect.centerY()
        val thumbR = dp(19f)
        val leftX = trackRect.left + thumbR + dp(2f)
        val rightX = trackRect.right - thumbR - dp(2f)
        val p = animProgress.coerceIn(0f, 1f)
        val thumbX = leftX + (rightX - leftX) * p

        // Gepunktete Fahrspur im Track (leuchtet beim Aktivieren auf)
        val dotCount = 5
        dotPaint.color = Color.WHITE
        for (i in 0 until dotCount) {
            val t = (i + 0.5f) / dotCount
            val dx = leftX + (rightX - leftX) * t
            dotPaint.alpha = ((if (checked) 150 else 45) * if (checked) p.coerceAtLeast(0.4f) else (1f - p)).toInt().coerceIn(0, 255)
            canvas.drawCircle(dx, trackCenterY, dp(1.8f), dotPaint)
        }

        // Puls-Halo um den Thumb, wenn Tracking aktiv ist
        if (checked && animProgress > 0.9f) {
            val hr = thumbR + dp(4f) + pulseProgress * dp(11f)
            haloPaint.color = primaryColor
            haloPaint.alpha = ((1f - pulseProgress) * 90f).toInt().coerceIn(0, 255)
            haloPaint.strokeWidth = dp(2.5f)
            canvas.drawCircle(thumbX, trackCenterY, hr, haloPaint)
        }

        // Schatten
        canvas.drawCircle(thumbX + dp(1.5f), trackCenterY + dp(2.5f), thumbR, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#55000000")
        })

        // Thumb
        thumbPaint.color = if (checked) Color.WHITE else Color.parseColor("#E7EAEF")
        canvas.drawCircle(thumbX, trackCenterY, thumbR, thumbPaint)
        canvas.drawCircle(thumbX, trackCenterY, thumbR, thumbStroke)

        // Mini-Icon im Thumb: aus = kleiner grauer Punkt, an = Standort-Pin
        if (checked) {
            iconPaint.color = primaryColor
            iconPaint.strokeWidth = dp(2.2f)
            iconPaint.style = Paint.Style.STROKE
            val r = dp(4.6f)
            canvas.drawCircle(thumbX, trackCenterY - dp(1.2f), r, iconPaint)
            val path = Path().apply {
                moveTo(thumbX - r * 0.72f, trackCenterY + r * 0.55f)
                lineTo(thumbX, trackCenterY + dp(7.2f))
                lineTo(thumbX + r * 0.72f, trackCenterY + r * 0.55f)
            }
            canvas.drawPath(path, iconPaint)
            canvas.drawCircle(thumbX, trackCenterY - dp(1.2f), dp(1.7f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = primaryColor
                style = Paint.Style.FILL
            })
        } else {
            canvas.drawCircle(thumbX, trackCenterY, dp(3.2f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#8A909C")
                style = Paint.Style.FILL
            })
        }

        // Funken-Burst beim Umschalten (nur während der Animation)
        if (toggleAnimator?.isRunning == true && p > 0.02f && p < 0.99f) {
            val burst = sin(p * Math.PI.toFloat())
            val cx = thumbX
            val cy = trackCenterY
            for (i in 0 until 6) {
                val angle = (i * 60f + 30f) * Math.PI.toFloat() / 180f
                val dist = thumbR + dp(4f) + burst * dp(13f)
                val sx = cx + cos(angle) * dist
                val sy = cy + sin(angle) * dist
                sparkPaint.color = if (i % 2 == 0) primaryColor else Color.WHITE
                sparkPaint.alpha = (burst * 230f).toInt().coerceIn(0, 255)
                star(canvas, sx, sy, dp(2f + burst * 1.6f), sparkPaint)
            }
        }
    }

    private fun star(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val path = Path()
        for (i in 0 until 8) {
            val rr = if (i % 2 == 0) r else r * 0.38f
            val a = i * Math.PI.toFloat() / 4f - Math.PI.toFloat() / 2f
            val x = cx + cos(a) * rr
            val y = cy + sin(a) * rr
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val tt = t.coerceIn(0f, 1f)
        val ar = Color.red(a); val ag = Color.green(a); val ab = Color.blue(a)
        val br = Color.red(b); val bg = Color.green(b); val bb = Color.blue(b)
        return Color.rgb(
            (ar + (br - ar) * tt).toInt(),
            (ag + (bg - ag) * tt).toInt(),
            (ab + (bb - ab) * tt).toInt()
        )
    }

    private fun Int.withAlpha(alpha: Int): Int = Color.argb(alpha.coerceIn(0, 255), Color.red(this), Color.green(this), Color.blue(this))
}
