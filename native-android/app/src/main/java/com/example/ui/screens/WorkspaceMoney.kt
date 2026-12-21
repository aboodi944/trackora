package com.example.ui.screens

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.example.data.AppDatabase
import com.example.data.CompanyBrandingRepository
import com.example.data.WorkspaceCurrency
import com.example.data.WorkspaceScope

/** The workspace's money currency code, read from its branding (KWD until changed). */
@Composable
internal fun rememberWorkspaceCurrency(workspaceId: String): String {
    val context = LocalContext.current
    val injected = LocalCompanyBrandingRepository.current
    val repository = remember(context, injected) {
        injected ?: CompanyBrandingRepository(AppDatabase.getDatabase(context))
    }
    val scope = remember(workspaceId) { WorkspaceScope.fromId(workspaceId) }
    val branding by remember(repository, scope) { repository.observe(scope) }.collectAsState(initial = null)
    return branding?.currencyCode ?: WorkspaceCurrency.DEFAULT
}
