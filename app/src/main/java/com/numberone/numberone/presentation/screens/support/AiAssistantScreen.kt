package com.numberone.numberone.presentation.screens.support

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.numberone.numberone.BuildConfig
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.data.remote.SupabaseClientProvider
import com.numberone.numberone.presentation.components.NOScaffold
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class AiChatMsg(val role: String, val content: String)

@Composable
fun AiAssistantScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val welcomeText = tr("مرحباً بك في المساعد الذكي لتطبيق Number One! اسألني أي شيء عن المكالمات الدولية، الأرقام الافتراضية، شرائح eSIM، أو أي سؤال عام.")
    val messages = remember { mutableStateListOf(AiChatMsg("assistant", welcomeText)) }
    var input by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    val gold = Color(0xFFD4AF37)
    val cardDark = Color(0xFF141418)

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    fun sendPrompt(textToSend: String) {
        val clean = textToSend.trim()
        if (clean.isEmpty() || isSending) return
        messages.add(AiChatMsg("user", clean))
        input = ""
        isSending = true
        scope.launch {
            val reply = withContext(Dispatchers.IO) {
                try {
                    val token = runCatching { SupabaseClientProvider.client.auth.currentAccessTokenOrNull() }.getOrNull()?.takeIf { it.isNotBlank() } ?: BuildConfig.SUPABASE_ANON_KEY
                    val conn = (URL("${BuildConfig.SUPABASE_URL.trimEnd('/')}/functions/v1/ai-assistant").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"; connectTimeout = 15000; readTimeout = 25000; doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("Authorization", "Bearer $token")
                        setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    }
                    val arr = JSONArray().apply {
                        messages.takeLast(12).forEach { m -> put(JSONObject().put("role", m.role).put("content", m.content)) }
                    }
                    conn.outputStream.use { it.write(JSONObject().put("messages", arr).toString().toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    conn.disconnect()
                    if (code in 200..299 && resp.isNotBlank()) JSONObject(resp).optString("reply", "").trim().ifEmpty { tr("لم يصل رد واضح، حاول مرة أخرى.") }
                    else tr("المساعد الذكي مشغول حالياً، حاول بعد لحظات.")
                } catch (_: Exception) {
                    tr("تعذر الاتصال بالمساعد الذكي. تأكد من الإنترنت وحاول مرة أخرى.")
                }
            }
            messages.add(AiChatMsg("assistant", reply))
            isSending = false
        }
    }

    NOScaffold(
        title = tr("المساعد الذكي AI"),
        onBack = onBack,
        actions = {
            IconButton(onClick = { if (!isSending) { messages.clear(); messages.add(AiChatMsg("assistant", welcomeText)) } }) {
                Icon(Icons.Default.DeleteOutline, contentDescription = tr("مسح"), tint = gold)
            }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize().imePadding()) {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(messages) { msg ->
                    val isUser = msg.role == "user"
                    val shape = RoundedCornerShape(18.dp, 18.dp, if (isUser) 4.dp else 18.dp, if (isUser) 18.dp else 4.dp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
                        Box(modifier = Modifier.widthIn(max = 300.dp).background(if (isUser) gold else cardDark, shape).border(if (isUser) 0.dp else 1.dp, if (isUser) Color.Transparent else gold.copy(alpha = 0.35f), shape).padding(14.dp, 10.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!isUser) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Default.AutoAwesome, null, tint = gold, modifier = Modifier.size(14.dp))
                                        Text("Number One AI", color = gold, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(msg.content, color = if (isUser) Color(0xFF0B0B0D) else Color(0xFFF5F5F7), style = MaterialTheme.typography.bodyMedium, fontWeight = if (isUser) FontWeight.Medium else FontWeight.Normal)
                            }
                        }
                    }
                }
                if (isSending) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 6.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = gold, strokeWidth = 2.dp)
                            Text(tr("جاري التفكير..."), color = gold, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Surface(color = cardDark, tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp, 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f),
                        placeholder = { Text(tr("اكتب سؤالك هنا..."), color = Color.Gray) }, shape = RoundedCornerShape(22.dp), maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = gold, unfocusedBorderColor = gold.copy(alpha = 0.35f), focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = gold)
                    )
                    IconButton(onClick = { sendPrompt(input) }, enabled = input.isNotBlank() && !isSending, modifier = Modifier.size(48.dp).background(if (input.isNotBlank() && !isSending) gold else gold.copy(alpha = 0.25f), CircleShape)) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = tr("إرسال"), tint = Color(0xFF0B0B0D))
                    }
                }
            }
        }
    }
}
