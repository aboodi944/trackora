package com.example.ui.screens

import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CustodyEvent
import com.example.data.CustodyRepository
import com.example.data.CompanyBranding
import com.example.data.CompanyBrandingValidation
import com.example.data.WorkspaceScope
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date
import java.util.Locale

object CustodyDocument {
    private fun safe(value: String) = value.replace(Regex("[\\p{Cc}\\p{Cf}]+"), " ").take(500)
    private fun points(value: String) = value.split('|').map { stroke ->
        stroke.split(';').mapNotNull { pair ->
            val p = pair.split(',')
            if (p.size == 2) p[0].toFloatOrNull()?.let { x -> p[1].toFloatOrNull()?.let { y -> x to y } } else null
        }
    }

    /**
     * Stable, non-secret document reference derived from every immutable event field.
     * It lets a printed PDF be matched to the exact local history row without exposing
     * a workspace credential or claiming remote verification.
     */
    fun recordCode(event: CustodyEvent): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val fields = listOf(
            "trackora-custody-v1", event.workspaceId, event.id, event.kind,
            event.assetId, event.assetTag, event.serialNumber, event.personId,
            event.personName, event.employeeId, event.condition, event.notes,
            event.custodianSignature, event.issuerName, event.issuerSignature,
            event.createdAt.toString(), event.assignmentEventId.orEmpty()
        )
        val branding = if (event.brandingName != CompanyBranding.DEFAULT_NAME || event.brandingLogoPngBase64 != null)
            listOf("branding-v1", event.brandingName, event.brandingLogoPngBase64.orEmpty()) else emptyList()
        (fields + listOfNotNull(event.batchId) + branding).forEach { field ->
            val bytes = field.toByteArray(StandardCharsets.UTF_8)
            val size = bytes.size
            digest.update(byteArrayOf(
                (size ushr 24).toByte(), (size ushr 16).toByte(),
                (size ushr 8).toByte(), size.toByte()
            ))
            digest.update(bytes)
        }
        val shortDigest = digest.digest().take(12).joinToString("") { "%02X".format(it) }
        return "T2C-$shortDigest"
    }

    fun write(event: CustodyEvent, output: OutputStream, locale: Locale = Locale.ENGLISH) {
        require(event.workspaceId.isNotBlank() && event.id.isNotBlank())
        require(CompanyBrandingValidation.validName(event.brandingName) &&
            CompanyBrandingValidation.validLogo(event.brandingLogoPngBase64))
        val pdf = PdfDocument()
        try {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            try {
                val canvas = page.canvas
                val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK }
                val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.DKGRAY }
                fun text(value: String, x: Float, y: Float, size: Float = 12f, bold: Boolean = false) {
                    ink.textSize = size; ink.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    canvas.drawText(safe(value), x, y, ink)
                }
                val hasLogo = PdfBranding.drawLogo(canvas, event.brandingLogoPngBase64, 40f, 20f, 48f)
                text(event.brandingName, if (hasLogo) 100f else 40f, 48f, 22f, true)
                text(if (event.kind == CustodyEvent.ASSIGN) "Equipment handover" else "Equipment return", 40f, 78f, 18f, true)
                text("Document ${event.id}", 40f, 102f, 9f)
                text("Record code ${recordCode(event)}", 40f, 118f, 9f)
                event.batchId?.let { text("Batch reference $it", 40f, 134f, 9f) }
                val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(event.createdAt))
                val rows = buildList {
                    add("Date" to date)
                    if (event.kind == CustodyEvent.RETURN && event.assignmentEventId != null) {
                        add("Handover record" to event.assignmentEventId)
                    }
                    addAll(listOf(
                    "Asset tag" to event.assetTag,
                    "Serial number" to event.serialNumber.ifBlank { "—" },
                    "Person" to event.personName,
                    "Employee ID" to event.employeeId.ifBlank { "—" },
                    "Condition" to event.condition, "Notes" to event.notes.ifBlank { "—" },
                    "Issued / received by" to event.issuerName
                    ))
                }
                var y = 150f
                rows.forEach { (label, value) ->
                    muted.textSize = 10f; canvas.drawText(label, 40f, y, muted)
                    text(value, 190f, y, 11f); y += 30f
                }
                fun signature(title: String, encoded: String, top: Float) {
                    text(title, 40f, top, 11f, true)
                    val left = 40f; val width = 230f; val height = 90f
                    canvas.drawRect(left, top + 10f, left + width, top + 10f + height,
                        Paint().apply { color = android.graphics.Color.LTGRAY; style = Paint.Style.STROKE })
                    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f
                    }
                    points(encoded).forEach { stroke ->
                        if (stroke.size >= 2) {
                            val path = android.graphics.Path()
                            path.moveTo(left + stroke.first().first * width, top + 10f + stroke.first().second * height)
                            stroke.drop(1).forEach { path.lineTo(left + it.first * width, top + 10f + it.second * height) }
                            canvas.drawPath(path, pen)
                        }
                    }
                }
                signature("Custodian signature", event.custodianSignature, 430f)
                signature("Issuer / receiver signature", event.issuerSignature, 560f)
                text("Immutable local record • Workspace ${event.workspaceId.take(18)}", 40f, 790f, 8f)
            } finally { pdf.finishPage(page) }
            pdf.writeTo(output)
        } finally { pdf.close() }
    }
}

internal object PdfBranding {
    fun drawLogo(canvas: android.graphics.Canvas, encoded: String?, left: Float, top: Float, size: Float): Boolean {
        val bitmap = CompanyBrandingValidation.decodeLogo(encoded) ?: return false
        return try {
            val scale = minOf(size / bitmap.width, size / bitmap.height)
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + width, top + height),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            true
        } finally { bitmap.recycle() }
    }
}

@Composable
internal fun SignaturePad(value: String, onChange: (String) -> Unit, tag: String, enabled: Boolean = true) {
    val strokes = remember(value) { mutableStateListOf<MutableList<Offset>>().apply {
        if (value.isNotBlank()) value.split('|').forEach { encoded ->
            add(encoded.split(';').mapNotNull { item ->
                val pair = item.split(','); if (pair.size == 2) pair[0].toFloatOrNull()?.let { x -> pair[1].toFloatOrNull()?.let { y -> Offset(x, y) } } else null
            }.toMutableList())
        }
    } }
    fun encode() = strokes.filter { it.size >= 2 }.joinToString("|") { stroke ->
        stroke.take(256).joinToString(";") { p ->
            "%.5f,%.5f".format(Locale.US, p.x.coerceIn(0f, 1f), p.y.coerceIn(0f, 1f))
                .replace(Regex("0+$"), "").replace(Regex("\\.$"), "")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(130.dp).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .testTag(tag).pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { p -> strokes.add(mutableListOf(Offset(p.x / size.width, p.y / size.height))) },
                    onDrag = { change, _ -> change.consume(); strokes.lastOrNull()?.add(Offset(change.position.x / size.width, change.position.y / size.height)) },
                    onDragEnd = { onChange(encode()) }
                )
            }) {
            strokes.forEach { stroke -> if (stroke.size >= 2) {
                val path = Path().apply { moveTo(stroke.first().x * size.width, stroke.first().y * size.height) }
                stroke.drop(1).forEach { path.lineTo(it.x * size.width, it.y * size.height) }
                drawPath(path, Color.Black, style = Stroke(width = 3f))
            } }
        }
        TextButton(onClick = { strokes.clear(); onChange("") }, enabled = enabled) {
            Text(stringResource(R.string.custody_clear_signature))
        }
    }
}

@Composable
internal fun CustodyPdfButton(event: CustodyEvent) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { CustodyDocument.write(event, it) }
                }
                Toast.makeText(context, context.getString(R.string.custody_pdf_saved), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, context.getString(R.string.custody_pdf_failed), Toast.LENGTH_LONG).show() }
        }
    }
    TextButton(onClick = { launcher.launch("Trackora-${event.kind.lowercase()}-${event.assetTag}.pdf") },
        modifier = Modifier.testTag("custody_pdf_${event.id}")) { Text(stringResource(R.string.custody_save_pdf)) }
}


@Composable
internal fun CustodyBatchPdfButton(repository: CustodyRepository, workspace: WorkspaceScope,
    batchId: String, count: Int, isCurrent: () -> Boolean) {
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    var pending by remember { mutableStateOf<BatchCustodyDocument.Batch?>(null) }
    var busy by remember { mutableStateOf(false) }
    val locale = context.resources.configuration.locales[0]
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val selected = pending
        pending = null
        if (uri == null) {
            busy = false
        } else if (selected == null || !isCurrent()) {
            busy = false
            Toast.makeText(context, context.getString(R.string.custody_batch_unavailable), Toast.LENGTH_LONG).show()
        } else coroutine.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    ByteArrayOutputStream().use { output -> BatchCustodyDocument.write(selected, output, locale); output.toByteArray() }
                }
                if (!isCurrent()) {
                    Toast.makeText(context, context.getString(R.string.custody_batch_unavailable), Toast.LENGTH_LONG).show()
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    check(isCurrent())
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                Toast.makeText(context, context.getString(R.string.custody_pdf_saved), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, context.getString(R.string.custody_pdf_failed), Toast.LENGTH_LONG).show() }
            finally { busy = false }
        }
    }
    TextButton(onClick = {
        if (busy || !isCurrent()) return@TextButton
        busy = true
        coroutine.launch {
            try {
                val rows = repository.loadBatch(workspace, batchId, isCurrent)
                if (!isCurrent() || rows == null || rows.size != count) {
                    Toast.makeText(context, context.getString(R.string.custody_batch_unavailable), Toast.LENGTH_LONG).show()
                    busy = false
                    return@launch
                }
                val prepared = BatchCustodyDocument.prepare(workspace.id, batchId, rows)
                pending = prepared
                launcher.launch("Trackora-batch-${prepared.code}.pdf")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                pending = null; busy = false
                Toast.makeText(context, context.getString(R.string.custody_pdf_failed), Toast.LENGTH_LONG).show()
            }
        }
    }, enabled = !busy, modifier = Modifier.testTag("custody_batch_pdf_$batchId")) {
        Text(stringResource(R.string.custody_save_batch_pdf, count))
    }
}
