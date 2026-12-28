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
import com.textstudio.core.TextLayer
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

/** The only place text is drawn: preview and every export use it, so they match. */
class Renderer(context: Context) {
    private val fontDir = File(context.filesDir, "fonts").apply { mkdirs() }
    private val typefaces = java.util.concurrent.ConcurrentHashMap<String, Typeface>()

    fun importedFonts(): List<String> = fontDir.listFiles().orEmpty().map { "file:" + it.name }.sorted()

    private fun typeface(layer: TextLayer): Typeface {
        val base = typefaces.getOrPut(layer.font) {
            if (layer.font.startsWith("file:")) {
                runCatching { Typeface.createFromFile(File(fontDir, layer.font.removePrefix("file:"))) }
                    .getOrDefault(Typeface.DEFAULT)
            } else Typeface.create(layer.font, Typeface.NORMAL)
        }
        val style = (if (layer.bold) Typeface.BOLD else 0) or (if (layer.italic) Typeface.ITALIC else 0)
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
        val paint = paint(layer, width)
        val w = boxWidth(layer, paint, width)
        val h = layout(layer.text, paint, layer, w).height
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
        val paint = paint(layer, width)
        val boxWidth = boxWidth(layer, paint, width)
        val fullHeight = layout(layer.text, paint, layer, boxWidth).height
        val text = layout(frame.text, paint, layer, boxWidth)
        val size = paint.textSize

        canvas.save()
        canvas.translate((layer.x + frame.dx) * width, layer.y * height + frame.dy * width)
        canvas.rotate(frame.rotation)
        canvas.scale(frame.scale, frame.scale)
        canvas.translate(-boxWidth / 2f, -fullHeight / 2f)
        val count = canvas.saveLayerAlpha(null, (frame.alpha * 255).toInt())

        if (layer.boxColor != 0) {
            val pad = size * 0.3f
            val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = layer.boxColor }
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
            paint.shader = LinearGradient(0f, 0f, 0f, fullHeight.toFloat(), layer.color, layer.color2, Shader.TileMode.CLAMP)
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
