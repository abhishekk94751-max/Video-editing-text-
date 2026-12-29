package com.textstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.textstudio.core.Align
import com.textstudio.core.Animator
import com.textstudio.core.Project
import com.textstudio.core.Safety
import com.textstudio.core.TextLayer
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

/** The only place text is drawn: preview and every export use it, so they match. */
class Renderer(context: Context) {
    private val fontDir = File(context.filesDir, "fonts").apply { mkdirs() }
    private val typefaces = java.util.concurrent.ConcurrentHashMap<String, Typeface>()
    @Volatile private var fontList: List<String>? = null
    @Volatile private var fontVersion = 0

    fun importedFonts(): List<String> =
        fontList ?: fontDir.listFiles().orEmpty().filter { it.extension.lowercase() in listOf("ttf", "otf") }
            .map { "file:" + it.name }.sorted().also { fontList = it }

    /** Call after a font file has been added or replaced. */
    fun fontsChanged() {
        typefaces.clear()
        fontList = null
        fontVersion++
    }

    /** Everything that changes where letters go. Colours and effects are applied at draw time. */
    private data class Key(
        val text: String, val font: String, val bold: Boolean, val italic: Boolean, val underline: Boolean,
        val align: Align, val letterSpacing: Float, val lineSpacing: Float, val size: Float,
        val width: Int, val fontVersion: Int,
    )

    /** Measured once and reused on every frame until the text or its shape changes. */
    private class Shape(val paint: TextPaint, val boxWidth: Int, val full: StaticLayout) {
        var partialText = ""
        var partial: StaticLayout? = null
        var gradient: LinearGradient? = null
        var gradientFrom = 0
        var gradientTo = 0
    }

    // One cache per thread: preview draws on the main thread and video export on its own, and Paint is not shareable.
    private val shapes = object : ThreadLocal<LinkedHashMap<Key, Shape>>() {
        override fun initialValue() = object : LinkedHashMap<Key, Shape>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Shape>?) = size > 200
        }
    }
    private val boxPaint = object : ThreadLocal<Paint>() {
        override fun initialValue() = Paint(Paint.ANTI_ALIAS_FLAG)
    }

    private fun shape(layer: TextLayer, width: Int): Shape {
        val key = Key(layer.text, layer.font, layer.bold, layer.italic, layer.underline, layer.align,
            layer.letterSpacing, layer.lineSpacing, layer.size, width, fontVersion)
        return shapes.get()!!.getOrPut(key) {
            val paint = paint(layer, width)
            val boxWidth = boxWidth(layer, paint, width)
            Shape(paint, boxWidth, layout(layer.text, paint, layer, boxWidth))
        }
    }

    private fun typeface(layer: TextLayer): Typeface {
        val base = typefaces.getOrPut(layer.font) {
            if (layer.font.startsWith("file:")) {
                val name = layer.font.removePrefix("file:")
                runCatching {
                    require(Safety.isFontFileName(name))
                    Typeface.createFromFile(File(fontDir, name))
                }.getOrDefault(Typeface.DEFAULT)
            } else Typeface.create(layer.font, Typeface.NORMAL)
        }
        val style = when {
            layer.bold && layer.italic -> Typeface.BOLD_ITALIC
            layer.bold -> Typeface.BOLD
            layer.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return Typeface.create(base, style)
    }

    private fun paint(layer: TextLayer, width: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = max(1f, layer.size * width)
        typeface = typeface(layer)
        letterSpacing = layer.letterSpacing
        isUnderlineText = layer.underline
    }

    private fun layout(text: String, paint: TextPaint, layer: TextLayer, boxWidth: Int) =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, boxWidth)
            .setAlignment(
                when (layer.align) {
                    Align.LEFT -> Layout.Alignment.ALIGN_NORMAL
                    Align.CENTER -> Layout.Alignment.ALIGN_CENTER
                    Align.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                },
            )
            .setLineSpacing(0f, layer.lineSpacing)
            .build()

    private fun boxWidth(layer: TextLayer, paint: TextPaint, width: Int): Int =
        ceil(Layout.getDesiredWidth(layer.text, paint)).toInt().coerceIn(1, max(1, (width * 0.92f).toInt()))

    /** Unrotated area of a layer, for touch selection. */
    fun bounds(layer: TextLayer, width: Int, height: Int): RectF {
        val shape = shape(layer, width)
        val w = shape.boxWidth
        val h = shape.full.height
        val cx = layer.x * width
        val cy = layer.y * height
        return RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    fun drawLayers(canvas: Canvas, project: Project, timeMs: Long, width: Int, height: Int) {
        project.layers.forEach { drawLayer(canvas, it, timeMs, width, height) }
    }

    private fun drawLayer(canvas: Canvas, layer: TextLayer, timeMs: Long, width: Int, height: Int) {
        val frame = Animator.frame(layer, timeMs) ?: return
        if (frame.alpha <= 0f || frame.text.isEmpty()) return
        val shape = shape(layer, width)
        val paint = shape.paint
        val boxWidth = shape.boxWidth
        val fullHeight = shape.full.height
        val text = if (frame.text == layer.text) shape.full else {
            shape.partial?.takeIf { shape.partialText == frame.text }
                ?: layout(frame.text, paint, layer, boxWidth).also { shape.partial = it; shape.partialText = frame.text }
        }
        // The paint is reused, so undo what the last draw left on it.
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.clearShadowLayer()
        val size = paint.textSize

        canvas.save()
        canvas.translate((layer.x + frame.dx) * width, layer.y * height + frame.dy * width)
        canvas.rotate(frame.rotation)
        canvas.scale(frame.scale, frame.scale)
        canvas.translate(-boxWidth / 2f, -fullHeight / 2f)
        // An off-screen layer is costly and only needed when the text is see-through.
        val alpha = (frame.alpha * 255).toInt()
        val count = if (alpha < 255) canvas.saveLayerAlpha(null, alpha) else canvas.save()

        if (layer.boxColor != 0) {
            val pad = size * 0.3f
            val box = boxPaint.get()!!.apply { color = layer.boxColor }
            canvas.drawRoundRect(RectF(-pad, -pad / 2, boxWidth + pad, fullHeight + pad / 2), pad, pad, box)
        }
        if (layer.glow > 0f) {
            paint.color = layer.glowColor
            paint.setShadowLayer(layer.glow * size, 0f, 0f, layer.glowColor)
            text.draw(canvas)
            text.draw(canvas)
        }
        if (layer.shadow > 0f) {
            paint.color = layer.color
            paint.setShadowLayer(size * 0.04f, layer.shadow * size, layer.shadow * size, 0xCC000000.toInt())
            text.draw(canvas)
        }
        paint.clearShadowLayer()
        if (layer.outline > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = layer.outline * size
            paint.color = layer.outlineColor
            text.draw(canvas)
            paint.style = Paint.Style.FILL
        }
        paint.color = layer.color
        if (layer.color2 != 0) {
            if (shape.gradient == null || shape.gradientFrom != layer.color || shape.gradientTo != layer.color2) {
                shape.gradient = LinearGradient(0f, 0f, 0f, fullHeight.toFloat(), layer.color, layer.color2, Shader.TileMode.CLAMP)
                shape.gradientFrom = layer.color
                shape.gradientTo = layer.color2
            }
            paint.shader = shape.gradient
        }
        text.draw(canvas)

        canvas.restoreToCount(count)
        canvas.restore()
    }

    /** Solid colour, or [image] cropped to fill. */
    fun drawBackground(canvas: Canvas, project: Project, image: Bitmap?, width: Int, height: Int) {
        canvas.drawColor(project.background)
        if (image == null) return
        val scale = max(width.toFloat() / image.width, height.toFloat() / image.height)
        val w = image.width * scale
        val h = image.height * scale
        val target = RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        canvas.drawBitmap(image, null, target, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}
