package com.koala.koackpit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb

/**
 * Indicateur de volume Koackpit (18/12) : petite pastille en haut à droite, au lieu de la grande barre d'Android
 * qui traverse tout l'écran et reste longtemps. Disparaît 1,5 s après le dernier cran.
 */
object VolumeOverlay {
    private var root: LinearLayout? = null
    private var bar: Bar? = null
    private var num: TextView? = null
    private val h = Handler(Looper.getMainLooper())
    private val hideRun = Runnable { root?.let { v -> runCatching { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } }; root = null }

    private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density * 1.18f).toInt()

    /** Barre de niveau dessinée (piste + partie remplie à la couleur d'accent). */
    class Bar(c: Context) : View(c) {
        var frac = 0f; set(v) { field = v; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val r = height / 2f
            p.color = Muted.copy(alpha = 0.3f).toArgb()
            cv.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, p)
            p.color = Yellow.toArgb()     // couleur d'accent choisie (celle des boutons)
            if (frac > 0f) cv.drawRoundRect(RectF(0f, 0f, (width * frac).coerceAtLeast(height.toFloat()), height.toFloat()), r, r, p)
        }
    }

    /** Haut-parleur dessiné (couleur d'accent), barré quand le volume est à 0. */
    class Speaker(c: Context, val muted: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            p.color = Yellow.toArgb(); p.style = Paint.Style.FILL
            val path = android.graphics.Path().apply {
                moveTo(w * 0.08f, h * 0.36f); lineTo(w * 0.30f, h * 0.36f); lineTo(w * 0.55f, h * 0.12f)
                lineTo(w * 0.55f, h * 0.88f); lineTo(w * 0.30f, h * 0.64f); lineTo(w * 0.08f, h * 0.64f); close()
            }
            cv.drawPath(path, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.09f; p.strokeCap = Paint.Cap.ROUND
            if (muted) {
                cv.drawLine(w * 0.68f, h * 0.34f, w * 0.94f, h * 0.66f, p); cv.drawLine(w * 0.94f, h * 0.34f, w * 0.68f, h * 0.66f, p)
            } else {
                cv.drawArc(RectF(w * 0.40f, h * 0.30f, w * 0.80f, h * 0.70f), -50f, 100f, false, p)
                cv.drawArc(RectF(w * 0.40f, h * 0.12f, w * 0.98f, h * 0.88f), -50f, 100f, false, p)
            }
        }
    }

    /** Vue de la pastille (séparée de l'affichage pour les captures d'écran). */
    fun build(c: Context, level: Int, max: Int): LinearLayout {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(CardSolid.toArgb()); cornerRadius = dp(c, 20).toFloat()
                setStroke(dp(c, 1), Yellow.copy(alpha = 0.7f).toArgb())
            }
            elevation = dp(c, 8).toFloat()
            setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8))
        }
        row.addView(Speaker(c, level == 0), LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)).apply { marginEnd = dp(c, 10) })
        val b = Bar(c).apply { frac = if (max > 0) level.toFloat() / max else 0f }
        row.addView(b, LinearLayout.LayoutParams(dp(c, 120), dp(c, 6)))
        val n = TextView(c).apply {
            text = level.toString(); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Ink.toArgb()); gravity = Gravity.END
            minWidth = dp(c, 30)
        }
        row.addView(n)
        bar = b; num = n
        return row
    }

    /** Volume changé : affiche ou met à jour la pastille, puis la cache 1,5 s après le dernier cran. */
    fun show(ctx: Context, level: Int, max: Int) {
        val app = ctx.applicationContext
        h.removeCallbacks(hideRun)
        if (root != null) {
            bar?.frac = if (max > 0) level.toFloat() / max else 0f
            num?.text = level.toString()
        } else runCatching {
            val v = build(app, level, max)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.END; x = dp(app, 16); y = dp(app, 16) }
            (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            root = v
        }
        h.postDelayed(hideRun, 1500)
    }
}
