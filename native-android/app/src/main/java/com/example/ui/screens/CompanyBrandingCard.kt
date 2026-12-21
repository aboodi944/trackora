package com.example.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppDatabase
import com.example.data.CompanyBranding
import com.example.data.CompanyBrandingRepository
import com.example.data.CompanyBrandingResult
import com.example.data.CompanyBrandingValidation
import com.example.data.WorkspaceCurrency
import com.example.data.WorkspaceScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn

internal val LocalCompanyBrandingRepository = staticCompositionLocalOf<CompanyBrandingRepository?> { null }

@Composable
internal fun CompanyBrandingCard(
    scope: WorkspaceScope,
    isCurrent: () -> Boolean,
    allowLogoPicker: Boolean = true
) {
    val context = LocalContext.current
    val injected = LocalCompanyBrandingRepository.current
    val repository = remember(context, injected) {
        injected ?: CompanyBrandingRepository(AppDatabase.getDatabase(context))
    }
    val stored by remember(repository, scope.id) { repository.observe(scope) }
        .collectAsState(initial = null)
    var companyName by remember(scope.id, stored?.revision) {
        mutableStateOf(stored?.companyName ?: CompanyBranding.DEFAULT_NAME)
    }
    var logo by remember(scope.id, stored?.revision) { mutableStateOf(stored?.logoPngBase64) }
    var currency by remember(scope.id, stored?.revision) {
        mutableStateOf(stored?.currencyCode ?: WorkspaceCurrency.DEFAULT)
    }
    var busy by remember(scope.id) { mutableStateOf(false) }
    var error by remember(scope.id) { mutableStateOf<Int?>(null) }
    val coroutine = rememberCoroutineScope()

    fun save(name: String, selectedLogo: String?, selectedCurrency: String) {
        if (busy) return
        busy = true; error = null
        // Resume on the UI thread after the IO save: the Toast and Compose state need it.
        coroutine.launch(Dispatchers.Main.immediate) {
            val result = withContext(Dispatchers.IO) {
                repository.save(scope, stored?.revision, name, selectedLogo,
                    System.currentTimeMillis(), selectedCurrency, isCurrent)
            }
            busy = false
            when (result) {
                is CompanyBrandingResult.Saved -> Toast.makeText(context, R.string.branding_saved, Toast.LENGTH_LONG).show()
                CompanyBrandingResult.Invalid -> error = R.string.branding_invalid
                CompanyBrandingResult.Stale -> error = R.string.branding_stale
                CompanyBrandingResult.WorkspaceChanged -> error = R.string.branding_workspace_changed
            }
        }
    }

    val picker = if (allowLogoPicker) rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !busy) coroutine.launch(Dispatchers.Main.immediate) {
            busy = true; error = null
            try {
                val normalized = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use(CompanyBrandingValidation::normalizeLogo)
                }
                if (normalized == null) error = R.string.branding_logo_invalid else logo = normalized
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = R.string.branding_logo_invalid }
            finally { busy = false }
        }
    } else null

    Card(
        modifier = Modifier.fillMaxWidth().testTag("company_branding_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.branding_title), style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(stringResource(R.string.branding_notice), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = companyName, onValueChange = { if (it.length <= 120) companyName = it },
                    label = { Text(stringResource(R.string.branding_company_name)) },
                    enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("branding_name")
                )
                if (logo != null) {
                    val bitmap = remember(logo) {
                        runCatching { Base64.decode(logo, Base64.NO_WRAP) }.getOrNull()?.let {
                            BitmapFactory.decodeByteArray(it, 0, it.size)
                        }
                    }
                    if (bitmap != null) Image(bitmap.asImageBitmap(), stringResource(R.string.branding_logo_preview),
                        Modifier.size(72.dp).testTag("branding_logo_preview"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picker?.launch("image/*") }, enabled = !busy && picker != null,
                        modifier = Modifier.testTag("branding_choose_logo")) {
                        Text(stringResource(if (logo == null) R.string.branding_choose_logo else R.string.branding_replace_logo))
                    }
                    if (logo != null) OutlinedButton(onClick = { logo = null }, enabled = !busy,
                        modifier = Modifier.testTag("branding_remove_logo")) {
                        Text(stringResource(R.string.branding_remove_logo))
                    }
                }
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("branding_error")) }
                Text(stringResource(R.string.branding_currency), style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceCurrency.codes.forEach { code ->
                        FilterChip(
                            selected = currency == code,
                            onClick = { if (!busy) currency = code },
                            label = { Text(code) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("branding_currency_$code")
                        )
                    }
                }
                Button(onClick = { save(companyName, logo, currency) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag("branding_save")) {
                    Text(stringResource(R.string.branding_save))
                }
        }
    }
}
