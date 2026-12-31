package com.numberone.numberone.presentation.components

import com.numberone.numberone.core.ui.theme.NewYear2027TopBar
import com.numberone.numberone.core.ui.theme.NewYear2027Sparkles

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight

@Composable
fun GuestAuthRequiredDialog(
    onDismiss: () -> Unit,
    onLoginClick: () -> Unit,
    title: String = "تسجيل الدخول مطلوب",
    message: String = "يمكنك تصفح الخدمات والأسعار بحرية كضيف. لإتمام الشراء أو شحن الرصيد يرجى تسجيل الدخول."
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(message) },
        confirmButton = {
            Button(onClick = onLoginClick) {
                Text("تسجيل الدخول")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("متابعة التصفح")
            }
        }
    )

    // طبقة البريق (تأكد من وضعها داخل Box الرئيسي لتكون فوق الخلفية)
    // NewYear2027Sparkles(isAuth = true)
}
