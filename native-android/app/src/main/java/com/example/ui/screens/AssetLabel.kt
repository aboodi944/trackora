package com.example.ui.screens

import com.example.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.*
import android.print.pdf.PrintedPdfDocument
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.AssetEntity
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import java.io.OutputStream
import kotlinx.coroutines.*

internal class AssetLabel(val asset: AssetEntity, val compact: Boolean, val copies: Int) {
    init { require(copies in listOf(1, 2, 5) && asset.assetTag.isNotBlank()) }
    private val writer = MultiFormatWriter()
    private val qr = writer.encode(asset.assetTag, BarcodeFormat.QR_CODE, 1, 1,
        mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 4))
    private val bars = asset.assetTag.takeIf { it.length <= 24 && it.all { ch -> ch in ' '..'~' } }
        ?.let { writer.encode(it, BarcodeFormat.CODE_128, 1, 1, mapOf(EncodeHintType.MARGIN to 20)) }

    private fun drawMark(canvas: Canvas, matrix: BitMatrix, x: Float, y: Float, w: Float, h: Float) {
        val ink = Paint().apply { color = Color.BLACK }
        val dx = w / matrix.width
        val dy = h / matrix.height
        for (r in 0 until matrix.height) for (c in 0 until matrix.width) {
            if (matrix[c, r]) canvas.drawRect(x + c*dx, y + r*dy, x + (c+1)*dx, y + (r+1)*dy, ink)
        }
    }

    private fun draw(canvas: Canvas) {
        val width = if (compact) 510f else 760f
        val height = if (compact) 260f else 510f
        val side = if (compact) 178f else 296f
        val left = side + 18f
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawRect(1f, 1f, width-1, height-1, Paint().apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 2f
        })
        drawMark(canvas, qr, 10f, 10f, side, side)
        fun line(value: String, y: Float, size: Float, bold: Boolean = false) {
            paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paint.textSize = size
            val text = value.replace('\n', ' ').replace('\r', ' ')
            val fit = TextUtils.ellipsize(text, paint, width-left-16f, TextUtils.TruncateAt.END)
            canvas.drawText(fit.toString(), left, y, paint)
        }
        val step = if (compact) 40f else 67f
        line("Trackora", step, step*.55f, true)
        line(asset.assetTag, 2*step, step*.76f, true)
        line(asset.manufacturer + " " + asset.model, 3*step, step*.55f)
        if (asset.serialNumber.isNotBlank()) line("SN " + asset.serialNumber, 4*step, step*.5f)
        bars?.let { drawMark(canvas, it, 14f, side + 18f, width - 28f, height - side - 34f) }
    }

    fun grid(page: PrintedPdfDocument): Triple<Int, Int, Int> {
        val bounds = page.pageContentRect
        val w = ((if (compact) 51 else 76) * 72f / 25.4f).toInt()
        val h = ((if (compact) 26 else 51) * 72f / 25.4f).toInt()
        val cols = (bounds.width()+8)/(w+8)
        val rows = (bounds.height()+8)/(h+8)
        require(rows > 0 && cols > 0)
        return Triple(cols, rows, (copies + cols*rows - 1)/(cols*rows))
    }

    fun write(context: Context, attrs: PrintAttributes, output: OutputStream,
              ranges: Array<out PageRange> = arrayOf(PageRange.ALL_PAGES),
              cancelled: () -> Boolean = { false }): Array<PageRange> {
        val written = mutableListOf<PageRange>()
        val pdf = PrintedPdfDocument(context, attrs)
        try {
            val (cols, rows, count) = grid(pdf)
            for (i in 0 until count) {
                if (cancelled()) throw CancellationException()
                if (ranges.none { i in it.start..it.end }) continue
                val page = pdf.startPage(i)
                try {
                    for (j in 0 until minOf(cols*rows, copies-i*cols*rows)) {
                        if (cancelled()) throw CancellationException()
                        val scale = 72f/254f
                        val w = if (compact) 510 else 760
                        val h = if (compact) 260 else 510
                        page.canvas.save()
                        page.canvas.translate((j%cols)*(w*scale+8f), (j/cols)*(h*scale+8f))
                        page.canvas.scale(scale, scale)
                        draw(page.canvas)
                        page.canvas.restore()
                    }
                } finally { pdf.finishPage(page) }
                written += PageRange(i, i)
            }
            if (cancelled()) throw CancellationException()
            if (written.isNotEmpty()) pdf.writeTo(output)
        } finally { pdf.close() }
        return written.toTypedArray()
    }
}

internal fun labelPaper(): PrintAttributes = PrintAttributes.Builder()
    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
    .setResolution(PrintAttributes.Resolution("label", "Label", 300, 300))
    .setMinMargins(PrintAttributes.Margins(315, 315, 315, 315))
    .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME).build()

private class LabelAdapter(val context: Context, val label: AssetLabel, val error: String) : PrintDocumentAdapter() {
    private var paper = labelPaper()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, signal: CancellationSignal,
                          callback: LayoutResultCallback, extras: Bundle?) {
        if (signal.isCanceled) return callback.onLayoutCancelled()
        val count = try {
            val document = PrintedPdfDocument(context, new)
            try { label.grid(document).third } finally { document.close() }
        } catch (_: Exception) { return callback.onLayoutFailed(error) }
        paper = new
        callback.onLayoutFinished(PrintDocumentInfo.Builder("Trackora.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(count).build(), old != new)
    }
    override fun onWrite(pages: Array<out PageRange>, dest: ParcelFileDescriptor, signal: CancellationSignal,
                         callback: WriteResultCallback) {
        val attrs = paper
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.AutoCloseOutputStream(dest).use { out ->
                        label.write(context, attrs, out, pages) { signal.isCanceled || !isActive }
                    }
                }
                if (signal.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(result)
            } catch (_: CancellationException) { callback.onWriteCancelled() }
            catch (_: Exception) { if (signal.isCanceled) callback.onWriteCancelled() else callback.onWriteFailed(error) }
        }
    }
    override fun onFinish() { scope.cancel() }
}

@Composable
internal fun LabelButton(asset: AssetEntity) {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val labelSaved = stringResource(R.string.label_saved)
    val labelSaveFailed = stringResource(R.string.label_save_failed)
    val pickerFailed = stringResource(R.string.label_picker_failed)
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.label_print_title)
    val failed = stringResource(R.string.label_print_failed)
    var open by remember(asset) { mutableStateOf(false) }
    var compact by remember { mutableStateOf(false) }
    var copies by remember { mutableIntStateOf(1) }
    var pending by remember(asset) { mutableStateOf<AssetLabel?>(null) }
    fun feedback(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val selected = pending
        pending = null
        if (selected != null && uri != null && asset == selected.asset) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bytes = java.io.ByteArrayOutputStream()
                    selected.write(context, labelPaper(), bytes)
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { bytes.writeTo(it) }
                }
                feedback(labelSaved)
                open = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback(labelSaveFailed) }
        }
    }
    Button(
        onClick = { open = true },
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("print_label_button")
    ) {
        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title)
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(asset.assetTag, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.label_size_mm))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (small in listOf(false, true)) FilterChip(
                        selected = compact == small, onClick = { compact = small },
                        label = { Text(if (small) "51 × 26" else "76 × 51") })
                }
                Text(stringResource(R.string.label_copies))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in listOf(1, 2, 5)) FilterChip(selected = copies == n,
                        onClick = { copies = n }, label = { Text(n.toString()) })
                }
                OutlinedButton(onClick = {
                    try {
                        pending = AssetLabel(asset, compact, copies)
                        save.launch("Trackora-label.pdf")
                    } catch (_: Exception) {
                        pending = null
                        feedback(pickerFailed)
                    }
                }, modifier = Modifier.fillMaxWidth().testTag("save_label_pdf")) {
                    Text(stringResource(R.string.label_save_pdf))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    val manager = requireNotNull(activity).getSystemService(android.print.PrintManager::class.java)
                    val adapter = LabelAdapter(context.applicationContext, AssetLabel(asset, compact, copies), failed)
                    requireNotNull(manager?.print("Trackora", adapter, labelPaper()))
                    open = false
                } catch (_: Exception) { feedback(failed) }
            }, modifier = Modifier.testTag("confirm_label_print")) { Text(stringResource(R.string.label_print_action)) }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } }
    )
}
