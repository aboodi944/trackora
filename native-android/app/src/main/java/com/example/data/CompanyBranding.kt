package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.io.ByteArrayOutputStream
import androidx.room.ColumnInfo
import java.io.InputStream

@Entity(tableName = "company_branding", primaryKeys = ["workspaceId"])
data class CompanyBranding(
    val workspaceId: String,
    val companyName: String,
    val logoPngBase64: String?,
    val revision: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "'KWD'") val currencyCode: String = WorkspaceCurrency.DEFAULT
) {
    companion object { const val DEFAULT_NAME = "Trackora" }
}

data class CompanyBrandingSnapshot(
    val companyName: String = CompanyBranding.DEFAULT_NAME,
    val logoPngBase64: String? = null
)

@Dao
interface CompanyBrandingDao {
    @Query("SELECT * FROM company_branding WHERE workspaceId = :workspace LIMIT 1")
    fun observe(workspace: String): Flow<CompanyBranding?>

    @Query("SELECT * FROM company_branding WHERE workspaceId = :workspace LIMIT 1")
    suspend fun current(workspace: String): CompanyBranding?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(value: CompanyBranding)
}

sealed interface CompanyBrandingResult {
    data class Saved(val value: CompanyBranding) : CompanyBrandingResult
    data object Invalid : CompanyBrandingResult
    data object Stale : CompanyBrandingResult
    data object WorkspaceChanged : CompanyBrandingResult
}

/** Workspace-local settings. Every signed custody event copies this value as an immutable snapshot. */
class CompanyBrandingRepository(private val db: AppDatabase) {
    fun observe(scope: WorkspaceScope): Flow<CompanyBranding?> = db.brandingDao().observe(scope.id)

    suspend fun save(
        scope: WorkspaceScope,
        expectedRevision: Long?,
        companyName: String,
        logoPngBase64: String?,
        now: Long,
        currencyCode: String? = null,
        isCurrent: () -> Boolean
    ): CompanyBrandingResult = try { db.withTransaction {
        if (!isCurrent()) return@withTransaction CompanyBrandingResult.WorkspaceChanged
        val name = companyName.trim()
        if (!CompanyBrandingValidation.validName(name) || !CompanyBrandingValidation.validLogo(logoPngBase64))
            return@withTransaction CompanyBrandingResult.Invalid
        val chosenCurrency = if (currencyCode == null) null else WorkspaceCurrency.normalize(currencyCode)
        if (currencyCode != null && chosenCurrency == null) return@withTransaction CompanyBrandingResult.Invalid
        val existing = db.brandingDao().current(scope.id)
        if (expectedRevision != existing?.revision) return@withTransaction CompanyBrandingResult.Stale
        val saved = CompanyBranding(scope.id, name, logoPngBase64, (existing?.revision ?: 0) + 1, now,
            chosenCurrency ?: existing?.currencyCode ?: WorkspaceCurrency.DEFAULT)
        if (!isCurrent()) return@withTransaction CompanyBrandingResult.WorkspaceChanged
        db.brandingDao().upsert(saved)
        if (!isCurrent()) throw WorkspaceChangedAbort()
        CompanyBrandingResult.Saved(saved)
    } } catch (_: WorkspaceChangedAbort) { CompanyBrandingResult.WorkspaceChanged }

    private class WorkspaceChangedAbort : RuntimeException()
}

object CompanyBrandingValidation {
    const val MAX_SOURCE_BYTES = 2 * 1024 * 1024
    const val MAX_PNG_BYTES = 512 * 1024
    const val MAX_DIMENSION = 2048
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    fun validName(value: String): Boolean = value.length in 2..120 &&
        !Regex("[\\p{Cc}\\p{Cf}]").containsMatchIn(value)

    fun validLogo(value: String?): Boolean {
        if (value == null) return true
        val bytes = try { Base64.decode(value, Base64.NO_WRAP) } catch (_: IllegalArgumentException) { return false }
        if (bytes.size !in pngHeader.size..MAX_PNG_BYTES || bytes.take(pngHeader.size) != pngHeader.toList()) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth in 1..512 && bounds.outHeight in 1..512
    }

    fun normalizeLogo(input: InputStream): String? {
        val source = input.readBytes(MAX_SOURCE_BYTES + 1)
        if (source.isEmpty() || source.size > MAX_SOURCE_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        if (bounds.outWidth !in 1..MAX_DIMENSION || bounds.outHeight !in 1..MAX_DIMENSION) return null
        val decoded = BitmapFactory.decodeByteArray(source, 0, source.size) ?: return null
        return try {
            val maxSide = 512
            val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
            val normalized = if (scale < 1f) Bitmap.createScaledBitmap(
                decoded, (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1), true
            ) else decoded
            try {
                val output = ByteArrayOutputStream()
                if (!normalized.compress(Bitmap.CompressFormat.PNG, 100, output)) return null
                val png = output.toByteArray()
                if (png.size > MAX_PNG_BYTES) null else Base64.encodeToString(png, Base64.NO_WRAP)
            } finally { if (normalized !== decoded) normalized.recycle() }
        } finally { decoded.recycle() }
    }

    fun decodeLogo(value: String?): Bitmap? {
        if (!validLogo(value) || value == null) return null
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}

private fun InputStream.readBytes(limit: Int): ByteArray {
    val output = ByteArrayOutputStream(minOf(limit, 8192))
    val buffer = ByteArray(8192)
    while (output.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (read < 0) break
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}
