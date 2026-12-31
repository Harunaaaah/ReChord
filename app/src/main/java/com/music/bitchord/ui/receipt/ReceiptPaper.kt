package com.music.bitchord.ui.receipt

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

internal data class ReceiptPalette(
    val fallbackPaper: Int,
    val paperTint: Int?,
    val inkPrimary: Int,
    val inkSecondary: Int,
    val divider: Int,
    val paperHighlight: Int,
)

internal fun paletteFor(theme: ReceiptTheme): ReceiptPalette = when (theme) {
    ReceiptTheme.CLASSIC -> ReceiptPalette(
        fallbackPaper = Color.parseColor("#EFEFED"),
        paperTint = null,
        inkPrimary = Color.parseColor("#202024"),
        inkSecondary = Color.parseColor("#44444C"),
        divider = Color.parseColor("#66666E"),
        paperHighlight = Color.parseColor("#FCFCF9"),
    )
    ReceiptTheme.VINTAGE -> ReceiptPalette(
        fallbackPaper = Color.parseColor("#EFE2C6"),
        paperTint = Color.parseColor("#F5E8CE"),
        inkPrimary = Color.parseColor("#2B2015"),
        inkSecondary = Color.parseColor("#574636"),
        divider = Color.parseColor("#806D56"),
        paperHighlight = Color.parseColor("#FFF4DC"),
    )
}

internal const val MAX_LINE_JITTER_X = 0.55f
internal const val MAX_LINE_JITTER_Y = 0.45f
internal const val MIN_LINE_INK_ALPHA = 0.90f
internal const val MAX_LINE_INK_ALPHA = 1.0f
internal const val MIN_FADE_BAND_ALPHA = 0.025f
internal const val MAX_FADE_BAND_ALPHA = 0.06f
internal const val MIN_HEAD_STREAK_ALPHA = 0.018f
internal const val MAX_HEAD_STREAK_ALPHA = 0.04f

internal data class PaperFold(
    val position: Float,
    val tilt: Float,
    val strength: Float,
)

internal data class PaperVerticalCrease(
    val position: Float,
    val tilt: Float,
    val strength: Float,
)

internal data class PaperStain(
    val x: Float,
    val y: Float,
    val radius: Float,
    val alpha: Float,
)

internal data class PaperPlan(
    val cropShiftX: Float,
    val cropShiftY: Float,
    val mirror: Boolean,
    val toneDelta: Float,
    val folds: List<PaperFold>,
    val verticalCrease: PaperVerticalCrease,
    val stains: List<PaperStain>,
)

internal data class PrintFadeBand(
    val position: Float,
    val height: Float,
    val alpha: Float,
)

internal data class PrintHeadStreak(
    val position: Float,
    val width: Float,
    val alpha: Float,
)

internal data class PrintPlan(
    val fadeBands: List<PrintFadeBand>,
    val headStreak: PrintHeadStreak,
)

internal data class PrintInk(
    val offsetX: Float,
    val offsetY: Float,
    val alpha: Float,
)

/** Pure, deterministic paper look derived from the one seed owned by an open sheet. */
internal fun buildPaperPlan(seed: Long, theme: ReceiptTheme): PaperPlan {
    val rng = Random(seed xor 0x50415045524C4F4CL)
    // Shared base fields are consumed before the theme-only stain branch so Classic/Vintage
    // share the exact same crop, mirror and tone for one seed.
    val cropShiftX = rng.nextFloat()
    val cropShiftY = rng.nextFloat()
    val mirror = rng.nextBoolean()
    val toneDelta = (rng.nextFloat() * 2f - 1f) * 0.018f
    val foldCount = 2 + rng.nextInt(2)
    val folds = (0 until foldCount)
        .map {
            PaperFold(
                position = 0.10f + rng.nextFloat() * 0.80f,
                tilt = (rng.nextFloat() * 2f - 1f) * 0.012f,
                strength = 0.55f + rng.nextFloat() * 0.45f,
            )
        }
        .sortedBy { it.position }
    val verticalCrease = PaperVerticalCrease(
        position = 0.18f + rng.nextFloat() * 0.64f,
        tilt = (rng.nextFloat() * 2f - 1f) * 0.003f,
        strength = 0.35f + rng.nextFloat() * 0.35f,
    )
    val stains = if (theme == ReceiptTheme.VINTAGE) {
        (0 until (1 + rng.nextInt(2))).map {
            PaperStain(
                x = 0.18f + rng.nextFloat() * 0.64f,
                y = 0.20f + rng.nextFloat() * 0.68f,
                radius = 0.09f + rng.nextFloat() * 0.12f,
                alpha = 0.025f + rng.nextFloat() * 0.025f,
            )
        }
    } else {
        emptyList()
    }
    return PaperPlan(
        cropShiftX = cropShiftX,
        cropShiftY = cropShiftY,
        mirror = mirror,
        toneDelta = toneDelta,
        folds = folds,
        verticalCrease = verticalCrease,
        stains = stains,
    )
}

/** Pure, deterministic thermal-wear parameters shared by every ink element on the sheet. */
internal fun buildPrintPlan(seed: Long): PrintPlan {
    val rng = Random(seed xor 0x5052494E54L)
    val fadeBands = (0 until (2 + rng.nextInt(2)))
        .map {
            PrintFadeBand(
                position = 0.14f + rng.nextFloat() * 0.72f,
                height = 0.018f + rng.nextFloat() * 0.030f,
                alpha = MIN_FADE_BAND_ALPHA + rng.nextFloat() * (MAX_FADE_BAND_ALPHA - MIN_FADE_BAND_ALPHA),
            )
        }
        .sortedBy { it.position }
    val headStreak = PrintHeadStreak(
        position = 0.08f + rng.nextFloat() * 0.84f,
        width = 0.0015f + rng.nextFloat() * 0.0035f,
        alpha = MIN_HEAD_STREAK_ALPHA + rng.nextFloat() * (MAX_HEAD_STREAK_ALPHA - MIN_HEAD_STREAK_ALPHA),
    )
    return PrintPlan(fadeBands = fadeBands, headStreak = headStreak)
}

/** Per-line offset and ink density, stable for the same seed/role/index. */
internal fun printInkFor(seed: Long, role: String, index: Int): PrintInk {
    val rng = Random(elementSeed(seed, role, index))
    return PrintInk(
        offsetX = (rng.nextFloat() * 2f - 1f) * MAX_LINE_JITTER_X,
        offsetY = (rng.nextFloat() * 2f - 1f) * MAX_LINE_JITTER_Y,
        alpha = MIN_LINE_INK_ALPHA + rng.nextFloat() * (MAX_LINE_INK_ALPHA - MIN_LINE_INK_ALPHA),
    )
}

private fun elementSeed(seed: Long, role: String, index: Int): Long {
    var hash = seed
    for (char in role) hash = hash * 31L + char.code
    hash = hash * 31L + index
    hash = hash * 6364136223846793005L + 1442695040888963407L
    hash = hash xor (hash ushr 33)
    return hash
}

/**
 * Draws the receipt paper directly onto the destination bitmap. The photo texture stays the
 * base so fibers and crumples remain photographic; every extra layer is seeded so no two
 * opened sheets share the same paper while option toggles inside one sheet stay still.
 */
internal fun drawReceiptPaper(
    canvas: Canvas,
    width: Int,
    height: Int,
    theme: ReceiptTheme,
    texture: Bitmap?,
    seed: Long,
) {
    val palette = paletteFor(theme)
    val plan = buildPaperPlan(seed, theme)
    val fullRect = RectF(0f, 0f, width.toFloat(), height.toFloat())
    if (texture != null) {
        val src = centerCropRect(
            srcW = texture.width,
            srcH = texture.height,
            dstW = width,
            dstH = height,
            shiftX = plan.cropShiftX,
            shiftY = plan.cropShiftY,
        )
        val texPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            palette.paperTint?.let { tint ->
                colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.MULTIPLY)
            }
        }
        if (plan.mirror) {
            canvas.save()
            canvas.scale(-1f, 1f, width / 2f, 0f)
            canvas.drawBitmap(texture, src, fullRect, texPaint)
            canvas.restore()
        } else {
            canvas.drawBitmap(texture, src, fullRect, texPaint)
        }
    } else {
        canvas.drawRect(fullRect, Paint().apply { color = palette.fallbackPaper })
    }

    val toneAlpha = (abs(plan.toneDelta) * 255f).toInt().coerceIn(0, 8)
    if (toneAlpha > 0) {
        val toneColor = if (plan.toneDelta > 0f) Color.WHITE else Color.BLACK
        canvas.drawRect(
            fullRect,
            Paint().apply {
                color = toneColor
                alpha = toneAlpha
            },
        )
    }

    for (stain in plan.stains) {
        drawStain(canvas, width, height, stain)
    }
    for (fold in plan.folds) {
        drawFold(canvas, width, height, fold, palette)
    }
    drawVerticalCrease(canvas, width, height, plan.verticalCrease, palette)
}

/** Soft thermal fade bands and a faint vertical print-head streak, applied after all ink. */
internal fun drawReceiptPrintWear(
    canvas: Canvas,
    width: Int,
    height: Int,
    palette: ReceiptPalette,
    seed: Long,
) {
    val plan = buildPrintPlan(seed)
    val highlight = palette.paperHighlight
    val hr = Color.red(highlight)
    val hg = Color.green(highlight)
    val hb = Color.blue(highlight)
    val clearHighlight = Color.argb(0, hr, hg, hb)

    for (band in plan.fadeBands) {
        val top = height * band.position
        val bottom = top + (height * band.height).coerceAtLeast(8f)
        val alpha = (band.alpha * 255f).toInt().coerceIn(1, 255)
        val shader = LinearGradient(
            0f,
            top,
            0f,
            bottom,
            intArrayOf(clearHighlight, Color.argb(alpha, hr, hg, hb), clearHighlight),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(
            0f,
            top,
            width.toFloat(),
            bottom,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader },
        )
    }

    val streak = plan.headStreak
    val cx = width * streak.position
    val halfWidth = (width * streak.width / 2f).coerceAtLeast(1f)
    val alpha = (streak.alpha * 255f).toInt().coerceIn(1, 255)
    val shader = LinearGradient(
        cx - halfWidth,
        0f,
        cx + halfWidth,
        0f,
        intArrayOf(clearHighlight, Color.argb(alpha, hr, hg, hb), clearHighlight),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(
        cx - halfWidth,
        0f,
        cx + halfWidth,
        height.toFloat(),
        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader },
    )
}

private fun drawFold(
    canvas: Canvas,
    width: Int,
    height: Int,
    fold: PaperFold,
    palette: ReceiptPalette,
) {
    val centerY = height * fold.position
    val halfTilt = fold.tilt * width
    val startY = centerY - halfTilt
    val endY = centerY + halfTilt
    val right = width.toFloat()
    val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.inkSecondary
        alpha = (9f * fold.strength).toInt().coerceAtLeast(1)
        strokeWidth = 7f
    }
    canvas.drawLine(0f, startY, right, endY, shadow)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.inkSecondary
        alpha = (8f * fold.strength).toInt().coerceAtLeast(1)
        strokeWidth = 1.8f
    }
    canvas.drawLine(0f, startY, right, endY, line)
    val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        alpha = (22f * fold.strength).toInt().coerceAtLeast(1)
        strokeWidth = 1.6f
    }
    canvas.drawLine(0f, startY + 1.4f, right, endY + 1.4f, highlight)
}

private fun drawVerticalCrease(
    canvas: Canvas,
    width: Int,
    height: Int,
    crease: PaperVerticalCrease,
    palette: ReceiptPalette,
) {
    val centerX = width * crease.position
    val dx = crease.tilt * height
    val topX = centerX - dx
    val bottomX = centerX + dx
    val bottom = height.toFloat()
    val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.inkSecondary
        alpha = (7f * crease.strength).toInt().coerceAtLeast(1)
        strokeWidth = 6f
    }
    canvas.drawLine(topX, 0f, bottomX, bottom, shadow)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.inkSecondary
        alpha = (6f * crease.strength).toInt().coerceAtLeast(1)
        strokeWidth = 1.5f
    }
    canvas.drawLine(topX, 0f, bottomX, bottom, line)
    val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        alpha = (16f * crease.strength).toInt().coerceAtLeast(1)
        strokeWidth = 1.4f
    }
    canvas.drawLine(topX + 1.2f, 0f, bottomX + 1.2f, bottom, highlight)
}

private fun drawStain(canvas: Canvas, width: Int, height: Int, stain: PaperStain) {
    val cx = width * stain.x
    val cy = height * stain.y
    val radius = (width * stain.radius).coerceAtLeast(12f)
    val r = 126
    val g = 92
    val b = 52
    val alpha = (stain.alpha * 255f).toInt().coerceAtLeast(1)
    val shader = RadialGradient(
        cx,
        cy,
        radius,
        intArrayOf(
            Color.argb(alpha, r, g, b),
            Color.argb((alpha * 0.55f).toInt().coerceAtLeast(1), r, g, b),
            Color.argb(0, r, g, b),
        ),
        floatArrayOf(0f, 0.72f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(
        cx,
        cy,
        radius,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader },
    )
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (radius * 0.045f).coerceAtLeast(2f)
        color = Color.rgb(r, g, b)
        this.alpha = (alpha * 0.55f).toInt().coerceAtLeast(1)
    }
    canvas.drawCircle(cx, cy, radius * 0.78f, ring)
}

/** Aspect-preserving center crop with a seeded shift so each sheet frames the photo differently. */
private fun centerCropRect(
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    shiftX: Float,
    shiftY: Float,
): Rect {
    val srcAspect = srcW.toFloat() / srcH.toFloat().coerceAtLeast(1f)
    val dstAspect = dstW.toFloat() / dstH.toFloat().coerceAtLeast(1f)
    return if (dstAspect > srcAspect) {
        val cropH = (srcW / dstAspect).toInt().coerceIn(1, srcH)
        val slack = srcH - cropH
        val top = (slack * shiftY.coerceIn(0f, 1f)).roundToInt().coerceIn(0, slack)
        Rect(0, top, srcW, top + cropH)
    } else {
        val cropW = (srcH * dstAspect).toInt().coerceIn(1, srcW)
        val slack = srcW - cropW
        val left = (slack * shiftX.coerceIn(0f, 1f)).roundToInt().coerceIn(0, slack)
        Rect(left, 0, left + cropW, srcH)
    }
}
