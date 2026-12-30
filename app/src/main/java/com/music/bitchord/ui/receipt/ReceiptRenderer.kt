package com.music.bitchord.ui.receipt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import com.music.bitchord.R
import java.util.Locale
import kotlin.random.Random

private const val RECEIPT_WIDTH = 1080
private const val STORY_HEIGHT = 1920
private const val H_PAD = 54f

private data class ReceiptPalette(
    val fallbackPaper: Int,
    val paperTint: Int?,
    val inkPrimary: Int,
    val inkSecondary: Int,
    val divider: Int,
)

private fun paletteFor(theme: ReceiptTheme): ReceiptPalette = when (theme) {
    ReceiptTheme.CLASSIC -> ReceiptPalette(
        fallbackPaper = Color.parseColor("#EFEFED"),
        paperTint = null,
        inkPrimary = Color.parseColor("#202024"),
        inkSecondary = Color.parseColor("#44444C"),
        divider = Color.parseColor("#66666E"),
    )
    ReceiptTheme.VINTAGE -> ReceiptPalette(
        fallbackPaper = Color.parseColor("#EFE2C6"),
        paperTint = Color.parseColor("#F5E8CE"),
        inkPrimary = Color.parseColor("#2B2015"),
        inkSecondary = Color.parseColor("#574636"),
        divider = Color.parseColor("#806D56"),
    )
}

/**
 * Renders [ReceiptData] onto the bundled real CC0 crumpled thermal-paper photograph
 * (`drawable-nodpi/receipt_paper_texture.jpg`), blending ink into the paper fibers
 * via [PorterDuff.Mode.MULTIPLY] with clean straight rectangular edges and compact
 * inline `TITLE - ARTIST` rows matching classic Receiptify typography.
 */
fun renderReceiptBitmap(
    context: Context,
    data: ReceiptData,
    theme: ReceiptTheme,
    format: ReceiptFormat,
): Bitmap {
    val palette = paletteFor(theme)
    val isStory = format == ReceiptFormat.STORY_9_16
    val mono = runCatching { ResourcesCompat.getFont(context, R.font.fake_receipt) }.getOrNull()
        ?: Typeface.MONOSPACE
    val monoBold = Typeface.create(mono, Typeface.BOLD)
    val headerBold = runCatching { ResourcesCompat.getFont(context, R.font.sf_pro_display_bold) }.getOrNull()
        ?: monoBold
    val multiplyInk = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)

    val rowCount = data.rows.size.coerceAtLeast(1)
    val hasOmitted = data.omittedCount > 0
    val hasDac = data.dacLabel != null

    val headerHeight = 246f
    val tableHeaderHeight = 54f
    val omittedHeight = if (hasOmitted) 40f else 0f
    val totalsHeight = 128f
    val dacHeight = if (hasDac) 76f else 0f
    val footerHeight = 260f
    val fixedChrome = headerHeight + tableHeaderHeight + omittedHeight + totalsHeight + dacHeight + footerHeight

    val rowHeight: Float
    val totalHeight: Int
    val topOffset: Float

    if (isStory) {
        totalHeight = STORY_HEIGHT
        val verticalMargin = 72f
        val availableForRows = (STORY_HEIGHT - fixedChrome - verticalMargin).coerceAtLeast(rowCount * 44f)
        rowHeight = (availableForRows / rowCount).coerceIn(48f, 64f)
        val contentHeight = fixedChrome + rowCount * rowHeight
        topOffset = ((STORY_HEIGHT - contentHeight) / 2f).coerceAtLeast(24f)
    } else {
        rowHeight = 56f
        val computed = (48f + fixedChrome + rowCount * rowHeight + 40f).toInt()
        totalHeight = computed.coerceAtLeast(780)
        topOffset = 48f
    }

    val compactRows = isStory && rowCount > 13
    val rowTextSize = if (compactRows) 29f else 33f

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = headerBold
        textSize = 72f
        color = palette.inkPrimary
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.04f
        xfermode = multiplyInk
    }
    val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = monoBold
        textSize = 30f
        color = palette.inkSecondary
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.04f
        xfermode = multiplyInk
    }
    val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = mono
        textSize = 27f
        color = palette.inkPrimary
        xfermode = multiplyInk
    }
    val colHeaderPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = monoBold
        textSize = 28f
        color = palette.inkPrimary
        xfermode = multiplyInk
    }
    val rowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = mono
        textSize = rowTextSize
        color = palette.inkPrimary
        xfermode = multiplyInk
    }
    val rowAmountPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = mono
        textSize = rowTextSize
        color = palette.inkPrimary
        textAlign = Paint.Align.RIGHT
        xfermode = multiplyInk
    }
    val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = monoBold
        textSize = 34f
        color = palette.inkPrimary
        xfermode = multiplyInk
    }
    val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.divider
        strokeWidth = 2.4f
        xfermode = multiplyInk
    }

    val contentWidth = RECEIPT_WIDTH - (H_PAD * 2f)
    val bitmap = Bitmap.createBitmap(RECEIPT_WIDTH, totalHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val fullRect = RectF(0f, 0f, RECEIPT_WIDTH.toFloat(), totalHeight.toFloat())

    val decodeOpts = BitmapFactory.Options().apply { inScaled = false }
    val paperTexture = runCatching {
        BitmapFactory.decodeResource(context.resources, R.drawable.receipt_paper_texture, decodeOpts)
    }.getOrNull()

    try {
        // 1. Opaque real crumpled paper base (clean straight rectangular edges)
        if (paperTexture != null) {
            val srcRect = centerCropRect(paperTexture.width, paperTexture.height, RECEIPT_WIDTH, totalHeight)
            val texPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                palette.paperTint?.let { tint ->
                    colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.MULTIPLY)
                }
            }
            canvas.drawBitmap(paperTexture, srcRect, fullRect, texPaint)
        } else {
            canvas.drawRect(fullRect, Paint().apply { color = palette.fallbackPaper })
        }

        // 2. Header
        val centerX = RECEIPT_WIDTH / 2f
        var y = topOffset + 74f
        canvas.drawText(data.headerTitle, centerX, y, titlePaint)
        y += 46f
        val ellipsizedSub = TextUtils.ellipsize(data.subtitle, subtitlePaint, contentWidth, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedSub, centerX, y, subtitlePaint)
        y += 50f
        val orderLine = TextUtils.ellipsize(
            "ORDER #${data.orderNumber} FOR ${data.cardholder}",
            metaPaint,
            contentWidth,
            TextUtils.TruncateAt.END,
        ).toString()
        canvas.drawText(orderLine, H_PAD, y, metaPaint)
        y += 36f
        canvas.drawText(data.dateText, H_PAD, y, metaPaint)
        y += 24f
        drawFineDottedLine(canvas, H_PAD, RECEIPT_WIDTH - H_PAD, y, dividerPaint)

        // 3. Column header
        y += 38f
        val qtyX = H_PAD
        val itemX = H_PAD + 82f
        val amtX = RECEIPT_WIDTH - H_PAD
        canvas.drawText("QTY", qtyX, y, colHeaderPaint)
        canvas.drawText("ITEM", itemX, y, colHeaderPaint)
        val colRight = TextPaint(colHeaderPaint).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText("AMT", amtX, y, colRight)
        y += 16f
        drawFineDottedLine(canvas, H_PAD, RECEIPT_WIDTH - H_PAD, y, dividerPaint)

        // 4. Compact inline rows: `01  TITLE - ARTIST          3:15`
        y += if (compactRows) 36f else 42f
        if (data.rows.isEmpty()) {
            val emptyPaint = TextPaint(metaPaint).apply { textAlign = Paint.Align.CENTER }
            canvas.drawText("NO ITEMS", centerX, y + 8f, emptyPaint)
            y += rowHeight
        } else {
            for (row in data.rows) {
                val amountWidth = rowAmountPaint.measureText(row.amount)
                val maxItemWidth = (amtX - itemX - amountWidth - 24f).coerceAtLeast(140f)
                val qtyText = String.format(Locale.US, "%02d", row.index)
                val rawInline = buildString {
                    append(row.title.uppercase(Locale.ROOT))
                    val sub = row.subtitle?.trim().orEmpty()
                    if (sub.isNotEmpty()) {
                        append(" - ")
                        append(sub.uppercase(Locale.ROOT))
                    }
                }
                val itemText = TextUtils.ellipsize(
                    rawInline,
                    rowPaint,
                    maxItemWidth,
                    TextUtils.TruncateAt.END,
                ).toString()

                canvas.drawText(qtyText, qtyX, y, rowPaint)
                canvas.drawText(itemText, itemX, y, rowPaint)
                canvas.drawText(row.amount, amtX, y, rowAmountPaint)
                y += rowHeight
            }
            if (hasOmitted) {
                val morePaint = TextPaint(metaPaint).apply { textAlign = Paint.Align.CENTER }
                canvas.drawText("+ ${data.omittedCount} MORE TRACKS", centerX, y + 2f, morePaint)
                y += omittedHeight
            }
        }

        // 5. Totals
        drawFineDottedLine(canvas, H_PAD, RECEIPT_WIDTH - H_PAD, y, dividerPaint)
        y += 42f
        val metaRight = TextPaint(metaPaint).apply { textAlign = Paint.Align.RIGHT }
        val totalRight = TextPaint(totalPaint).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText("ITEM COUNT:", H_PAD, y, metaPaint)
        canvas.drawText(data.totalItems.toString(), amtX, y, metaRight)
        y += 46f
        canvas.drawText("${data.totalLabel}:", H_PAD, y, totalPaint)
        canvas.drawText(data.totalAmount, amtX, y, totalRight)
        y += 24f
        drawFineDottedLine(canvas, H_PAD, RECEIPT_WIDTH - H_PAD, y, dividerPaint)

        // 6. Optional DAC / Output line
        if (hasDac) {
            y += 40f
            val dacValuePaint = TextPaint(colHeaderPaint).apply {
                textSize = 27f
                textAlign = Paint.Align.RIGHT
            }
            val label = "DAC / OUTPUT:"
            val labelWidth = colHeaderPaint.measureText(label)
            val maxDacW = (contentWidth - labelWidth - 20f).coerceAtLeast(160f)
            val dacValue = TextUtils.ellipsize(
                data.dacLabel!!.uppercase(Locale.ROOT),
                dacValuePaint,
                maxDacW,
                TextUtils.TruncateAt.END,
            ).toString()
            canvas.drawText(label, H_PAD, y, colHeaderPaint)
            canvas.drawText(dacValue, amtX, y, dacValuePaint)
            y += 24f
            drawFineDottedLine(canvas, H_PAD, RECEIPT_WIDTH - H_PAD, y, dividerPaint)
        }

        // 7. Footer + barcode
        y += 40f
        val cardholderLine = TextUtils.ellipsize(
            "CARDHOLDER: ${data.cardholder}",
            metaPaint,
            contentWidth,
            TextUtils.TruncateAt.END,
        ).toString()
        canvas.drawText(cardholderLine, H_PAD, y, metaPaint)
        y += 34f
        canvas.drawText("AUTH CODE:  ${data.authCode}", H_PAD, y, metaPaint)
        y += 36f
        val barcodeH = 82f
        drawBarcode(canvas, H_PAD + 48f, y, contentWidth - 96f, barcodeH, palette.inkPrimary, multiplyInk, data.barcodeSeed)
        y += barcodeH + 34f
        val footerCenter = TextPaint(metaPaint).apply {
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.06f
        }
        canvas.drawText("THANK YOU FOR LISTENING · RECHORD", centerX, y, footerCenter)
    } finally {
        paperTexture?.recycle()
    }
    return bitmap
}

/** Computes an aspect-preserving center-crop rect so paper creases never stretch on any receipt height. */
private fun centerCropRect(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Rect {
    val srcAspect = srcW.toFloat() / srcH.toFloat().coerceAtLeast(1f)
    val dstAspect = dstW.toFloat() / dstH.toFloat().coerceAtLeast(1f)
    return if (dstAspect > srcAspect) {
        val cropH = (srcW / dstAspect).toInt().coerceIn(1, srcH)
        val top = (srcH - cropH) / 2
        Rect(0, top, srcW, top + cropH)
    } else {
        val cropW = (srcH * dstAspect).toInt().coerceIn(1, srcW)
        val left = (srcW - cropW) / 2
        Rect(left, 0, left + cropW, srcH)
    }
}

private fun drawFineDottedLine(canvas: Canvas, startX: Float, endX: Float, y: Float, paint: Paint) {
    var x = startX
    while (x < endX) {
        val next = (x + 8f).coerceAtMost(endX)
        canvas.drawLine(x, y, next, y, paint)
        x += 14f
    }
}

private fun drawBarcode(
    canvas: Canvas,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    color: Int,
    xfermode: PorterDuffXfermode,
    seed: String,
) {
    val rng = Random(seed.hashCode() xor 0x5A3C19)
    val paint = Paint().apply {
        this.color = color
        this.xfermode = xfermode
    }
    var x = left
    val end = left + width
    canvas.drawRect(x, top, x + 5f, top + height, paint)
    x += 9f
    canvas.drawRect(x, top, x + 5f, top + height, paint)
    x += 12f
    while (x < end - 24f) {
        val barW = when (rng.nextInt(4)) {
            0 -> 3f
            1 -> 5f
            2 -> 8f
            else -> 11f
        }
        val gapW = when (rng.nextInt(3)) {
            0 -> 4f
            1 -> 7f
            else -> 10f
        }
        val drawEnd = (x + barW).coerceAtMost(end - 22f)
        if (drawEnd > x) {
            canvas.drawRect(x, top, drawEnd, top + height, paint)
        }
        x += barW + gapW
    }
    canvas.drawRect(end - 16f, top, end - 11f, top + height, paint)
    canvas.drawRect(end - 7f, top, end - 2f, top + height, paint)
}
