package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri

enum class TrackoraPublicPage(val url: String) {
    PRIVACY_POLICY("https://trackora-privacy.pairedparsley5.chatgpt.site/"),
    ACCOUNT_DELETION("https://trackora-privacy.pairedparsley5.chatgpt.site/delete-account")
}

object TrackoraPublicLinks {
    /** Opens only Trackora's fixed public compliance pages; no user data is added to the URL. */
    fun open(context: Context, page: TrackoraPublicPage): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(page.url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
