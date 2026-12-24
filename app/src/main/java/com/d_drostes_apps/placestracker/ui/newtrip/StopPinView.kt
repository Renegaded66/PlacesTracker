package com.d_drostes_apps.placestracker.ui.newtrip

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.d_drostes_apps.placestracker.R
import java.io.File

/**
 * Comic-Stecknadel: runder Kopf mit Vorschaubild, spitzer Nadel-Fuss,
 * dicker Tusche-Rand, weisser Glanzring und Nummern-Badge.
 */
class StopPinView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var bitmap: Bitmap? = null
    private var placeholder: Bitmap? = null
    private var number: Int = 1
    private var accentColor: Int = Color.parseColor("#FF7A45")
    private var imagePath: String? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4.5f)
        color = Color.parseColor("#14161B")
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val whiteRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(5f)
        color = Color.WHITE
    }
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#17191F") }
    private val badgeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = Color.WHITE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = dp(13f)
    }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4f)
        color = Color.argb(150, 255, 255, 255)
        strokeCap = Paint.Cap.ROUND
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 0, 0, 0)
    }
    private val clipPath = Path()
    private val pinPath = Path()
    private val srcRect = Rect()
    private val dstRect = RectF()

    init {
        try {
            placeholder = BitmapFactory.decodeResource(resources, R.drawable.vorschaubild)
        } catch (_: Exception) { placeholder = null }
    }

    fun bind(imagePath: String?, number: Int, accent: Int) {
        this.number = number
        this.accentColor = accent
        if (imagePath == this.imagePath) {
            invalidate()
            return
        }
        this.imagePath = imagePath
        bitmap = null
        if (!imagePath.isNullOrBlank()) {
            Glide.with(this)
                .asBitmap()
                .load(File(imagePath))
                .centerCrop()
                .into(object : CustomTarget<Bitmap>(320, 320) {
                    override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                        if (imagePath == this@StopPinView.imagePath) {
                            bitmap = resource
                            invalidate()
                        }
                    }
                    override fun onLoadCleared(placeholder: Drawable?) {
                        bitmap = null
                        invalidate()
                    }
                })
        } else {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val r = w * 0.40f
        val cy = r + w * 0.075f
        val tipY = h - w * 0.045f

        // Nadel-Fuss (Teardrop-Spitze)
        pinPath.reset()
        pinPath.moveTo(cx - r * 0.58f, cy + r * 0.80f)
        pinPath.quadTo(cx - r * 0.28f, cy + r * 1.28f, cx, tipY)
        pinPath.quadTo(cx + r * 0.28f, cy + r * 1.28f, cx + r * 0.58f, cy + r * 0.80f)
        pinPath.close()

        // Schatten
        canvas.save()
        canvas.translate(dp(2.5f), dp(3.5f))
        canvas.drawPath(pinPath, shadowPaint)
        canvas.drawCircle(cx, cy, r, shadowPaint)
        canvas.restore()

        // Fuss in Akzentfarbe + Tusche-Rand
        fillPaint.color = accentColor
        fillPaint.style = Paint.Style.FILL
        canvas.drawPath(pinPath, fillPaint)
        canvas.drawPath(pinPath, inkPaint)

        // Kopf: Foto im Kreis
        clipPath.reset()
        clipPath.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        fillPaint.color = accentColor
        canvas.drawCircle(cx, cy, r, fillPaint)
        val img = bitmap ?: placeholder
        if (img != null) {
            // Center-Crop
            val scale = Math.max((r * 2f) / img.width, (r * 2f) / img.height)
            val dw = img.width * scale
            val dh = img.height * scale
            dstRect.set(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f)
            canvas.drawBitmap(img, null, dstRect, null)
        }
        // Leichter dunkler Verlauf unten fuer Lesbarkeit
        canvas.restore()

        // Weisser Ring + Tusche-Rand
        canvas.drawCircle(cx, cy, r, whiteRingPaint)
        canvas.drawCircle(cx, cy, r, inkPaint)

        // Comic-Glanzstrich oben links
        canvas.drawArc(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f, 205f, 55f, false, shinePaint)

        // Nummern-Badge unten rechts am Kopf
        val br = dp(12.5f)
        val bx = cx + r * 0.72f
        val by = cy + r * 0.62f
        canvas.drawCircle(bx, by, br, badgeFill)
        canvas.drawCircle(bx, by, br, badgeStroke)
        val label = if (number > 99) "99+" else number.toString()
        canvas.drawText(label, bx, by + dp(4.5f), textPaint)
    }
}
