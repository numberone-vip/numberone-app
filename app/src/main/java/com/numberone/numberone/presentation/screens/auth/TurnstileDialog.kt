package com.numberone.numberone.presentation.screens.auth

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.presentation.theme.NumberOneColors

private const val TURNSTILE_SITE_KEY = "0x4AAAAAAHJmlgoR317CDvPZ"
private const val TURNSTILE_BASE_URL = "https://numberone.vip/"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TurnstileDialog(
    onToken: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }

    val html = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0">
          <script src="https://challenges.cloudflare.com/turnstile/v0/api.js" async defer></script>
          <style>
            body {
              display: flex;
              justify-content: center;
              align-items: center;
              margin: 0;
              min-height: 120px;
              background: transparent;
            }
          </style>
        </head>
        <body>
          <div class="cf-turnstile"
               data-sitekey="$TURNSTILE_SITE_KEY"
               data-theme="dark"
               data-callback="onTurnstileSuccess"
               data-error-callback="onTurnstileError"></div>
          <script>
            function onTurnstileSuccess(token) {
              if (window.AndroidBridge && window.AndroidBridge.onToken) {
                window.AndroidBridge.onToken(token);
              }
            }
            function onTurnstileError(code) {
              if (window.AndroidBridge && window.AndroidBridge.onError) {
                window.AndroidBridge.onError(String(code || "turnstile_error"));
              }
            }
          </script>
        </body>
        </html>
    """.trimIndent()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = NumberOneColors.GoldMid.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "CF",
                        color = NumberOneColors.GoldMid,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Text(tr("التحقق الأمني"))
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.35f)),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(16.dp))
                    ) {
                        AndroidView(
                            key = reloadTick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp),
                            factory = { context ->
                                WebView(context).apply {
                                    setBackgroundColor(Color.TRANSPARENT)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_POLICY
                                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                                    webViewClient = object : WebViewClient() {
                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                post {
                                                    loadError = error?.description?.toString()
                                                        ?: tr("تعذر تحميل التحقق الأمني.")
                                                }
                                            }
                                        }
                                    }
                                    addJavascriptInterface(object {
                                        @JavascriptInterface
                                        fun onToken(token: String) {
                                            post { onToken(token) }
                                        }

                                        @JavascriptInterface
                                        fun onError(code: String) {
                                            post { loadError = code }
                                        }
                                    }, "AndroidBridge")
                                    loadDataWithBaseURL(
                                        TURNSTILE_BASE_URL,
                                        html,
                                        "text/html",
                                        "UTF-8",
                                        null
                                    )
                                }
                            }
                        )
                    }
                }

                loadError?.let { err ->
                    Text(
                        text = tr("تعذر الاتصال بالتحقق الأمني ($err). تحقق من الشبكة أو VPN."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            if (loadError != null) {
                OutlinedButton(
                    onClick = {
                        loadError = null
                        reloadTick += 1
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NumberOneColors.GoldMid.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NumberOneColors.GoldMid)
                ) {
                    Text(tr("إعادة المحاولة"))
                }
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(tr("إلغاء"))
            }
        }
    )
}
