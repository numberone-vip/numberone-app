package com.numberone.numberone.presentation.screens.auth

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.numberone.numberone.core.localization.tr

private const val TURNSTILE_SITE_KEY = "0x4AAAAAAHJmlgoR317CDvPZ"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TurnstileDialog(
    onToken: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val html = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0">
          <script src="https://challenges.cloudflare.com/turnstile/v0/api.js" async defer></script>
          <style>
            body { display:flex; justify-content:center; align-items:center; margin:0; min-height:120px; background:transparent; }
          </style>
        </head>
        <body>
          <div class="cf-turnstile"
               data-sitekey="$TURNSTILE_SITE_KEY"
               data-callback="onTurnstileSuccess"></div>
          <script>
            function onTurnstileSuccess(token) {
              if (window.AndroidBridge && window.AndroidBridge.onToken) {
                window.AndroidBridge.onToken(token);
              }
            }
          </script>
        </body>
        </html>
    """.trimIndent()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("التحقق الأمني")) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .padding(top = 8.dp),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            addJavascriptInterface(object {
                                @JavascriptInterface
                                fun onToken(token: String) {
                                    post { onToken(token) }
                                }
                            }, "AndroidBridge")
                            loadDataWithBaseURL(
                                "https://numberone.vip/",
                                html,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    }
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("إلغاء"))
            }
        }
    )
}
