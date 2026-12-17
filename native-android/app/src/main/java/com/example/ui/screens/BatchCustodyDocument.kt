package com.example.ui.screens

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.data.CustodyEvent
import com.example.data.CustodyRepository
import com.example.data.SignatureEncoding
import com.example.data.CompanyBrandingValidation
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Prepared only from one transactionally read immutable 2.0 workspace batch. */
object BatchCustodyDocument {
    class Batch internal constructor(val workspaceId: String, val id: String, val events: List<CustodyEvent>,
        val code: String)

    fun prepare(workspaceId: String, batchId: String, rows: List<CustodyEvent>): Batch {
        val items = rows.toList().sortedWith(compareBy<CustodyEvent> { it.assetTag }.thenBy { it.assetId }.thenBy { it.id })
        require(workspaceId.isNotBlank() && batchId.isNotBlank())
        require(items.size in 2..CustodyRepository.MAX_BATCH)
        require(items.map { it.id }.distinct().size == items.size && items.map { it.assetId }.distinct().size == items.size)
        val first = items.first()
        require(first.kind == CustodyEvent.ASSIGN || first.kind == CustodyEvent.RETURN)
        require(CompanyBrandingValidation.validName(first.brandingName) &&
            CompanyBrandingValidation.validLogo(first.brandingLogoPngBase64))
        require(items.all { item ->
            item.workspaceId == workspaceId && item.batchId == batchId && item.id.isNotBlank() &&
                item.assetId.isNotBlank() && item.personId.isNotBlank() &&
                item.kind == first.kind && item.personId == first.personId &&
                item.createdAt == first.createdAt && item.condition == first.condition && item.notes == first.notes &&
                item.issuerName == first.issuerName && item.issuerSignature == first.issuerSignature &&
                item.brandingName == first.brandingName && item.brandingLogoPngBase64 == first.brandingLogoPngBase64 &&
                item.custodianSignature == first.custodianSignature &&
                SignatureEncoding.valid(item.issuerSignature) && SignatureEncoding.valid(item.custodianSignature) &&
                (if (item.kind == CustodyEvent.RETURN) !item.assignmentEventId.isNullOrBlank() else item.assignmentEventId == null)
        })
        if (first.kind == CustodyEvent.RETURN) require(items.map { it.assignmentEventId }.distinct().size == items.size)
        val md = MessageDigest.getInstance("SHA-256")
        (listOf("trackora-custody-batch-v1", workspaceId, batchId) + items.map(CustodyDocument::recordCode)).forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            md.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
            md.update(bytes)
        }
        val code = "T2B-" + md.digest().take(12).joinToString("") { "%02X".format(Locale.ROOT, it) }
        return Batch(workspaceId, batchId, items, code)
    }

    /**
     * Single PDF containing each original asset record. Long notes wrap and can continue on
     * a separate page; no live asset/person data or account identifier is printed.
     */
    fun write(batch: Batch, output: OutputStream, locale: Locale = Locale.ENGLISH) {
        // Revalidate the immutable snapshot before generating a document.
        val checked = prepare(batch.workspaceId, batch.id, batch.events)
        require(checked.code == batch.code)
        val pdf = PdfDocument()
        var pageNumber = 0
        val primary = Color.rgb(29, 66, 129)
        val ink = Color.rgb(20, 30, 44)
        val muted = Color.rgb(75, 86, 100)
        val width = 515
        val left = 40f
        val bottom = 773f
        val arabic = locale.language == "ar"
        fun tr(en: String, ar: String) = if (arabic) ar else en
        fun clean(text: String) = text.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ")
        fun layout(text: String, size: Float, color: Int, bold: Boolean = false, w: Int = width): StaticLayout {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size; this.color = color
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val sanitized = clean(text)
            return StaticLayout.Builder.obtain(sanitized, 0, sanitized.length, paint, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
        }
        fun draw(canvas: Canvas, text: String, y: Float, size: Float, color: Int, bold: Boolean = false,
                 x: Float = left, w: Int = width): Float {
            val block = layout(text, size, color, bold, w)
            canvas.save(); canvas.translate(x, y); block.draw(canvas); canvas.restore()
            return y + block.height
        }
        try {
            for ((index, event) in checked.events.withIndex()) {
                var page: PdfDocument.Page? = null
                var y = 0f
                fun finish() {
                    page?.let { pdf.finishPage(it) }
                    page = null
                }
                fun begin(continued: Boolean) {
                    finish()
                    val p = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, ++pageNumber).create())
                    page = p
                    val c = p.canvas
                    val hasLogo = PdfBranding.drawLogo(c, event.brandingLogoPngBase64, left, 24f, 48f)
                    y = draw(c, event.brandingName, 32f, 22f, primary, true,
                        if (hasLogo) left + 62f else left, if (hasLogo) width - 62 else width) + 7
                    if (hasLogo) y = maxOf(y, 76f)
                    y = draw(c, if (event.kind == CustodyEvent.ASSIGN) tr("Equipment handover", "تسليم المعدات")
                        else tr("Equipment return", "إرجاع المعدات"), y, 17f, ink, true) + 7
                    y = draw(c, tr("Batch reference", "مرجع المجموعة") + ": " + checked.id, y, 10f, muted) + 3
                    y = draw(c, tr("Batch code", "رمز المجموعة") + ": " + checked.code, y, 10f, muted) + 3
                    y = draw(c, tr("Item", "العنصر") + " ${index + 1}/${checked.events.size}" +
                        if (continued) " — " + tr("continued", "تابع") else "", y, 12f, primary, true) + 5
                    y = draw(c, CustodyDocument.recordCode(event), y, 10f, muted) + 9
                    c.drawLine(left, y, left + width, y, Paint().apply { color = Color.LTGRAY })
                    y += 12
                    draw(c, tr("Immutable local record — not cloud verified", "سجل محلي ثابت — غير متحقق منه سحابيًا"),
                        794f, 9f, muted)
                    draw(c, tr("Page", "صفحة") + " $pageNumber", 809f, 9f, muted)
                }
                fun field(label: String, value: String) {
                    val v = value.ifBlank { "—" }
                    // Explicitly preserve the value using measured line wrapping. At most
                    // 240 characters per segment keeps even worst-case wide text within a page.
                    val chunks = buildList {
                        var start = 0
                        while (start < v.length) {
                            val count = minOf(240, v.codePointCount(start, v.length))
                            val end = v.offsetByCodePoints(start, count)
                            add(v.substring(start, end)); start = end
                        }
                    }
                    for ((chunkIndex, chunk) in chunks.withIndex()) {
                        val name = if (chunkIndex == 0) label else label + " — " + tr("continued", "تابع")
                        val h = layout(name, 10f, muted, true).height + layout(chunk, 12f, ink).height + 12
                        if (y + h > bottom) begin(true)
                        val c = requireNotNull(page).canvas
                        y = draw(c, name, y, 10f, muted, true) + 3
                        y = draw(c, chunk, y, 12f, ink) + 9
                    }
                }
                fun signature(canvas: Canvas, encoded: String, title: String, x: Float, top: Float) {
                    draw(canvas, title, top, 11f, ink, true, x, 245)
                    val sy = top + 26f
                    canvas.drawRect(x, sy, x + 245f, sy + 90f, Paint().apply { color = Color.LTGRAY; style = Paint.Style.STROKE })
                    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1.8f
                    }
                    encoded.split('|').forEach { stroke ->
                        val path = Path()
                        stroke.split(';').forEachIndexed { i, point ->
                            val (px, py) = point.split(',').map(String::toFloat)
                            val sx = x + px * 245f; val yy = sy + py * 90f
                            if (i == 0) path.moveTo(sx, yy) else path.lineTo(sx, yy)
                        }
                        canvas.drawPath(path, pen)
                    }
                }
                begin(false)
                try {
                    field(tr("Document reference", "مرجع المستند"), event.id)
                    if (event.kind == CustodyEvent.RETURN) field(tr("Original handover reference", "مرجع التسليم الأصلي"), requireNotNull(event.assignmentEventId))
                    field(tr("Date", "التاريخ"), DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(event.createdAt)))
                    field(tr("Asset tag", "رمز الأصل"), event.assetTag)
                    field(tr("Serial number", "الرقم التسلسلي"), event.serialNumber)
                    field(tr("Person", "الشخص"), event.personName)
                    field(tr("Employee ID", "رقم الموظف"), event.employeeId)
                    field(tr("Condition", "الحالة"), event.condition)
                    field(tr("Notes", "الملاحظات"), event.notes)
                    field(tr("Issued / received by", "تم التسليم أو الاستلام بواسطة"), event.issuerName)
                    if (y + 123f > bottom) begin(true)
                    val c = requireNotNull(page).canvas
                    signature(c, event.custodianSignature, tr("Custodian signature", "توقيع المستلم"), left, y)
                    signature(c, event.issuerSignature, tr("Issuer / receiver signature", "توقيع المسؤول"), left + 270f, y)
                } finally { finish() }
            }
            pdf.writeTo(output)
        } finally { pdf.close() }
    }
}
