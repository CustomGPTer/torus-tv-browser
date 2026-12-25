// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

internal object Colours {
    const val ink = 0xff091120.toInt()
    const val dock = 0xff101A2F.toInt()
    const val card = 0xff162440.toInt()
    const val border = 0xff2B4165.toInt()
    const val strong = 0xffF0F6FF.toInt()
    const val muted = 0xffA9BDDA.toInt()
    const val sky = 0xff85BDFF.toInt()
    const val focus = 0xffBCE0FF.toInt()
    const val active = 0xff234977.toInt()
    const val amber = 0xffFFD18A.toInt()
}

internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value + .5f).toInt()

internal fun Context.round(fill: Int, radius: Int, stroke: Int = Color.TRANSPARENT, weight: Int = 1) =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(weight), stroke)
    }

internal fun Context.states(radius: Int, primary: Boolean = false, selected: Boolean = false) =
    StateListDrawable().apply {
        addState(intArrayOf(-android.R.attr.state_enabled), round(Colours.ink, radius))
        addState(intArrayOf(android.R.attr.state_pressed), round(Colours.active, radius, Colours.focus, 2))
        addState(intArrayOf(android.R.attr.state_focused), round(Colours.active, radius, Colours.focus, 2))
        addState(intArrayOf(android.R.attr.state_hovered), round(Colours.active, radius, Colours.sky))
        addState(intArrayOf(), round(if (primary || selected) Colours.active else Colours.card,
            radius, if (selected) Colours.sky else Colours.border))
    }

internal fun Context.label(text: CharSequence, size: Int, colour: Int = Colours.strong, weight: Boolean = false, whole: Boolean = false) =
    (if (whole && !Str.english()) WholeWords(this) else TextView(this)).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(colour)
        typeface = if (weight) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
        includeFontPadding = false
    }

/** A short name in another language: slightly smaller letters instead of a word split across two lines. */
private class WholeWords(context: Context) : TextView(context) {
    private var fullSize = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (fullSize == 0f) fullSize = textSize
        if (textSize != fullSize) setTextSize(TypedValue.COMPLEX_UNIT_PX, fullSize)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        var scale = 1f
        while (splitsWord() && scale > .65f) {
            scale -= .05f
            setTextSize(TypedValue.COMPLEX_UNIT_PX, fullSize * scale)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}

/** True when a line ends in the middle of a word. Chinese may break anywhere. */
private fun TextView.splitsWord(): Boolean {
    val lines = layout ?: return false
    fun inWord(letter: Char) = !Character.isIdeographic(letter.code) && (letter.isLetterOrDigit() ||
        Character.getType(letter) == Character.NON_SPACING_MARK.toInt() || Character.getType(letter) == Character.COMBINING_SPACING_MARK.toInt())
    return (0 until lines.lineCount - 1).any { line ->
        val end = lines.getLineEnd(line)
        end in 1 until text.length && inWord(text[end - 1]) && inWord(text[end])
    }
}

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
internal fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
internal fun LinearLayout.space(height: Int) { addView(View(context), LinearLayout.LayoutParams(1, context.dp(height))) }

internal class Control(
    context: Context, title: String, icon: Symbol? = null, small: Boolean = false,
    presentText: Boolean = true, radius: Int = 12, primary: Boolean = false, selected: Boolean = false,
    /** The person's own words, such as a page title. These are shortened to fit; the browser's own names never are. */
    own: Boolean = false,
    action: () -> Unit
) : LinearLayout(context) {
    /** Set outside English only, where a name can be longer than its space. */
    private var longName: TextView? = null
    private var fullSize = 0f

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isFocusable = true
        isFocusableInTouchMode = false
        isClickable = true
        contentDescription = title
        minimumHeight = context.dp(if (small) 48 else 49)
        minimumWidth = context.dp(if (small) 48 else 49)
        val pad = if (presentText) 13 else 7
        setPadding(context.dp(pad), 0, context.dp(pad), 0)
        background = context.states(radius, primary, selected)
        icon?.let {
            addView(Glyph(context, it), LayoutParams(context.dp(21), context.dp(21)).apply {
                marginEnd = if (presentText) context.dp(7) else 0
            })
        }
        if (presentText) {
            addView(context.label(title, if (small) 13 else 15, weight = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                    intArrayOf(Colours.muted, Colours.strong)))
                if (!own && !Str.english()) { longName = this; fullSize = textSize }
            })
        }
        setOnClickListener { action() }
    }

    /** A longer name in another language gets slightly smaller letters, then a second line. English is drawn as designed. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val name = longName
        if (name != null && (name.textSize != fullSize || name.maxLines != 1)) {
            name.setTextSize(TypedValue.COMPLEX_UNIT_PX, fullSize)
            name.maxLines = 1
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (name == null) return
        fun cut() = name.layout?.let { it.lineCount > 0 && it.getEllipsisCount(it.lineCount - 1) > 0 } == true
        fun shrink(scale: Float) {
            name.setTextSize(TypedValue.COMPLEX_UNIT_PX, fullSize * scale)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        for (scale in listOf(.95f, .9f, .85f, .8f)) if (cut()) shrink(scale)
        if (cut() && ' ' in name.text.trim()) {
            name.maxLines = 2
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        for (scale in listOf(.75f, .7f, .65f, .6f)) if (cut() || name.splitsWord()) shrink(scale)
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
}

internal enum class Symbol {
    SEARCH, HOME, TABS, STAR, SETTINGS, BACK, NEXT, REFRESH, CLOSE, PLUS, MORE, POINT,
    LOCK, ALERT, FULL, PLAY, QR, END, LINK, FOLDER, COPY, CHECK, UPLOAD, DOWNLOAD, BOOK, ZOOM, INFO
}

internal class Glyph(context: Context, private val symbol: Symbol, private val tint: Int = Colours.sky) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        strokeWidth = 1.75f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - size * 24) / 2, (height - size * 24) / 2)
        canvas.scale(size, size)
        fun line(vararg points: Float) {
            val path = Path().apply {
                moveTo(points[0], points[1])
                for (index in 2 until points.size step 2) lineTo(points[index], points[index + 1])
            }
            canvas.drawPath(path, paint)
        }
        fun dot(x: Float, y: Float) = canvas.drawCircle(x, y, 1f, paint)
        fun box(l: Float, t: Float, r: Float, b: Float) = canvas.drawRoundRect(l, t, r, b, 2f, 2f, paint)
        when (symbol) {
            Symbol.SEARCH -> { canvas.drawCircle(10f,10f,5.7f,paint); line(14.5f,14.5f,20.5f,20.5f) }
            Symbol.HOME -> { line(3f,11f,12f,3.7f,21f,11f); line(5f,10f,5f,20f,10f,20f,10f,14f,14f,14f,14f,20f,19f,20f,19f,10f) }
            Symbol.TABS -> { box(4f,7f,17f,20f); line(8f,4f,20f,4f,20f,17f) }
            Symbol.STAR -> line(12f,3f,14.8f,9f,21.4f,9.7f,16.5f,14.2f,17.8f,20.5f,12f,17.2f,6.2f,20.5f,7.5f,14.2f,2.6f,9.7f,9.2f,9f,12f,3f)
            Symbol.SETTINGS -> { canvas.drawCircle(12f,12f,7f,paint); canvas.drawCircle(12f,12f,2.5f,paint)
                for(i in 0..7) { canvas.save(); canvas.rotate(i*45f,12f,12f); line(12f,2f,12f,5f); canvas.restore() } }
            Symbol.BACK, Symbol.NEXT -> {
                if (symbol == Symbol.NEXT) { canvas.translate(24f,0f); canvas.scale(-1f,1f) }
                line(11f,5f,4f,12f,11f,19f); line(4f,12f,20f,12f)
            }
            Symbol.REFRESH -> { canvas.drawArc(4f,4f,20f,20f,18f,302f,false,paint); line(20f,4f,20f,10f,14f,10f) }
            Symbol.CLOSE -> { line(6f,6f,18f,18f); line(18f,6f,6f,18f) }
            Symbol.PLUS -> { line(12f,5f,12f,19f); line(5f,12f,19f,12f) }
            Symbol.MORE -> { dot(5f,12f);dot(12f,12f);dot(19f,12f) }
            Symbol.POINT -> line(5f,3f,19f,13f,13f,14f,11f,20f,5f,3f)
            Symbol.LOCK -> { box(5f,10f,19f,20f); canvas.drawArc(8f,3f,16f,13f,175f,186f,false,paint); dot(12f,15f) }
            Symbol.ALERT -> { line(12f,3f,22f,20f,2f,20f,12f,3f);line(12f,9f,12f,13f);dot(12f,16.5f) }
            Symbol.FULL -> { line(9f,4f,4f,4f,4f,9f);line(15f,4f,20f,4f,20f,9f);line(4f,15f,4f,20f,9f,20f);line(20f,15f,20f,20f,15f,20f) }
            Symbol.PLAY -> line(8f,4f,20f,12f,8f,20f,8f,4f)
            Symbol.QR -> { box(3f,3f,9f,9f);box(15f,3f,21f,9f);box(3f,15f,9f,21f)
                line(15f,15f,15f,21f,20f,21f);line(21f,13f,21f,17f) }
            Symbol.END -> { box(4f,4f,14f,20f);line(10f,12f,22f,12f);line(18f,8f,22f,12f,18f,16f) }
            Symbol.LINK -> { canvas.save(); canvas.rotate(-35f,12f,12f); box(3f,8f,11f,16f); box(13f,8f,21f,16f); line(8f,12f,16f,12f); canvas.restore() }
            Symbol.FOLDER -> line(3f,7f,9f,7f,11f,9f,21f,9f,21f,19f,3f,19f,3f,7f)
            Symbol.COPY -> { box(8f,8f,20f,20f);line(4f,16f,4f,4f,16f,4f) }
            Symbol.CHECK -> line(4f,12f,9f,17f,20f,6f)
            Symbol.UPLOAD,Symbol.DOWNLOAD -> {
                if (symbol == Symbol.UPLOAD) { canvas.translate(0f,24f); canvas.scale(1f,-1f) }
                line(12f,3f,12f,16f);line(7f,11f,12f,16f,17f,11f);line(4f,17f,4f,21f,20f,21f,20f,17f)
            }
            Symbol.BOOK -> { box(5f,3f,19f,21f);line(8f,21f,8f,3f);line(11f,8f,16f,8f) }
            Symbol.ZOOM -> { canvas.drawCircle(10f,10f,6f,paint);line(14f,14f,21f,21f);line(7f,10f,13f,10f);line(10f,7f,10f,13f) }
            Symbol.INFO -> { canvas.drawCircle(12f,12f,9f,paint);dot(12f,8f);line(12f,11f,12f,16f) }
        }
        canvas.restore()
    }
}
