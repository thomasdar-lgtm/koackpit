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
    private var root: View? = null
    private var bar: Bar? = null
    private var num: TextView? = null
    /** Mise à jour de l'indicateur affiché (sans le recréer). */
    private var update: ((Int, Int) -> Unit)? = null
    private val h = Handler(Looper.getMainLooper())
    private val hideRun = Runnable { root?.let { v -> runCatching { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } }; root = null; update = null }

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
    class Speaker(c: Context, var muted: Boolean) : View(c) {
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

    /** Style choisi : 0 pastille, 1 colonne verticale, 2 anneau, 3 segments. */
    fun style(c: Context) = c.getSharedPreferences("koackpit", Context.MODE_PRIVATE).getInt("volStyle", 0)

    private fun card(c: Context, radius: Int) = GradientDrawable().apply {
        setColor(CardSolid.toArgb()); cornerRadius = dp(c, radius).toFloat()
        setStroke(dp(c, 1), Yellow.copy(alpha = 0.7f).toArgb())
    }

    /** Colonne verticale (style 1) : capsule fine, remplie par le bas, chiffre au-dessus, haut-parleur en dessous. */
    class Column(c: Context, var frac: Float) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val r = w / 2
            p.color = Muted.copy(alpha = 0.3f).toArgb(); cv.drawRoundRect(RectF(0f, 0f, w, h), r, r, p)
            p.color = Yellow.toArgb()
            if (frac > 0f) cv.drawRoundRect(RectF(0f, h - (h * frac).coerceAtLeast(w), w, h), r, r, p)
        }
    }

    /** Anneau (style 2) : arc de progression autour du chiffre. */
    class Ring(c: Context, var frac: Float, val level: Int) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val sw = w * 0.09f
            val rect = RectF(sw, sw, w - sw, w - sw)
            p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.strokeCap = Paint.Cap.ROUND
            p.color = Muted.copy(alpha = 0.3f).toArgb(); cv.drawArc(rect, 135f, 270f, false, p)
            p.color = Yellow.toArgb(); if (frac > 0f) cv.drawArc(rect, 135f, 270f * frac, false, p)
            p.style = Paint.Style.FILL; p.color = Ink.toArgb(); p.textAlign = Paint.Align.CENTER
            p.textSize = w * 0.30f; p.typeface = Typeface.DEFAULT_BOLD
            cv.drawText(level.toString(), w / 2, w / 2 + p.textSize * 0.36f, p)
        }
    }

    /** Segments (style 3) : 20 petites barres qui s'allument, de plus en plus hautes. */
    class Segments(c: Context, var frac: Float) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val n = 20; val gap = width * 0.012f
            val sw = (width - gap * (n - 1)) / n
            val lit = Math.round(frac * n)
            for (i in 0 until n) {
                val hh = height * (0.35f + 0.65f * i / (n - 1))
                val x = i * (sw + gap)
                p.color = if (i < lit) Yellow.toArgb() else Muted.copy(alpha = 0.3f).toArgb()
                cv.drawRoundRect(RectF(x, height - hh, x + sw, height.toFloat()), sw / 2, sw / 2, p)
            }
        }
    }

    /** Vue de l'indicateur dans le style donné (séparée de l'affichage pour les captures d'écran). */
    fun build(c: Context, level: Int, max: Int, style: Int): View {
        val f = if (max > 0) level.toFloat() / max else 0f
        return when (style) {
            1 -> LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = card(c, 24); elevation = dp(c, 8).toFloat()
                setPadding(dp(c, 10), dp(c, 12), dp(c, 10), dp(c, 12))
                val n = TextView(c).apply { text = level.toString(); textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Ink.toArgb()); gravity = Gravity.CENTER }
                val col = Column(c, f)
                val sp = Speaker(c, level == 0)
                addView(n)
                addView(col, LinearLayout.LayoutParams(dp(c, 10), dp(c, 150)).apply { topMargin = dp(c, 8); bottomMargin = dp(c, 10) })
                addView(sp, LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)))
                update = { lv, mx -> n.text = lv.toString(); col.frac = if (mx > 0) lv.toFloat() / mx else 0f; col.invalidate(); sp.muted = lv == 0; sp.invalidate() }
            }
            2 -> LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = card(c, 60); elevation = dp(c, 8).toFloat()
                setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 8))
                addView(Ring(c, f, level), LinearLayout.LayoutParams(dp(c, 84), dp(c, 84)))
                addView(Speaker(c, level == 0), LinearLayout.LayoutParams(dp(c, 18), dp(c, 18)).apply { topMargin = dp(c, -22) })
            }
            3 -> LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = card(c, 18); elevation = dp(c, 8).toFloat()
                setPadding(dp(c, 14), dp(c, 10), dp(c, 16), dp(c, 10))
                addView(Speaker(c, level == 0), LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)).apply { marginEnd = dp(c, 12) })
                addView(Segments(c, f), LinearLayout.LayoutParams(dp(c, 150), dp(c, 26)))
                addView(TextView(c).apply { text = level.toString(); textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Ink.toArgb()); gravity = Gravity.END; minWidth = dp(c, 40) })
            }
            else -> build(c, level, max)
        }
    }

    /** Pastille (style 0, celui d'origine). */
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

    /** Volume changé : affiche ou met à jour l'indicateur, puis le cache 1,5 s après le dernier cran.
     *  Style retenu le 18/12 : la colonne verticale, au milieu du bord droit. */
    fun show(ctx: Context, level: Int, max: Int) {
        val app = ctx.applicationContext
        h.removeCallbacks(hideRun)
        val u = update
        if (root != null && u != null) u(level, max)
        else runCatching {
            root?.let { old -> runCatching { (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(old) } }
            val v = build(app, level, max, 1)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; x = dp(app, 16) }
            (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            root = v
        }
        h.postDelayed(hideRun, 1500)
    }
}
