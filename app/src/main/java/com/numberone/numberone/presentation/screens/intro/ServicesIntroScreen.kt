package com.numberone.numberone.presentation.screens.intro

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.theme.NumberOneColors
import kotlinx.coroutines.launch

private data class IntroPage(
    val icon: ImageVector,
    val title: String,
    val body: String
)

private val IntroBackground = Brush.verticalGradient(
    listOf(Color(0xFF000000), Color(0xFF14110A), Color(0xFF000000))
)

private val GoldGradient = Brush.linearGradient(
    listOf(NumberOneColors.GoldLight, NumberOneColors.GoldMid, NumberOneColors.GoldDeep)
)

/** Shown once, the first time a user opens the app. Three pages with a skip button. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ServicesIntroScreen(onContinue: () -> Unit) {
    val pages = listOf(
        IntroPage(
            icon = Icons.Filled.Star,
            title = tr("رقمك الدولي الخاص"),
            body = tr("امتلك رقماً دولياً خاصاً باسمك وحدك، يفصل حياتك الشخصية عن أعمالك وتجارتك بهوية راقية وخصوصية مطلقة.")
        ),
        IntroPage(
            icon = Icons.Filled.Call,
            title = tr("مكالمات دولية ورسائل نصية"),
            body = tr("أجرِ واستقبل مكالماتك الدولية ورسائلك النصية (SMS) بجودة صوت فائقة ووضوح تام في أي وقت ومن أي مكان.")
        ),
        IntroPage(
            icon = Icons.Filled.PhoneAndroid,
            title = tr("تفعيل كافة التطبيقات والمنصات"),
            body = tr("فعّل حساباتك في كافة التطبيقات والمنصات العالمية خلال ثوانٍ بأرقام فورية وسرية تامة.")
        )
    )

    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val isLast = pagerState.currentPage == pages.lastIndex

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(IntroBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Skip: always visible, goes straight to the app.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onContinue) {
                    Text(
                        tr("تخطي"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = NumberOneColors.GoldLight
                    )
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) { index ->
                IntroPageContent(page = pages[index])
            }

            // Page indicators
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                pages.indices.forEach { index ->
                    val active = index == pagerState.currentPage
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(if (active) 26.dp else 8.dp, 8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (active) GoldGradient
                                else Brush.linearGradient(listOf(Color(0xFF3A3424), Color(0xFF3A3424)))
                            )
                    )
                }
            }

            // Primary action: next page, or start on the last page.
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(GoldGradient)
                        .clickable {
                            if (isLast) onContinue()
                            else scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (isLast) tr("ابدأ الآن") else tr("التالي"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                        color = NumberOneColors.Obsidian
                    )
                }
            }
        }
    }
}

@Composable
private fun IntroPageContent(page: IntroPage) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Gold halo with a bold gold medallion behind the icon.
        Box(
            modifier = Modifier
                .size(170.dp)
                .clip(CircleShape)
                .background(NumberOneColors.GoldMid.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(124.dp)
                    .clip(CircleShape)
                    .background(GoldGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    page.icon,
                    contentDescription = null,
                    tint = NumberOneColors.Obsidian,
                    modifier = Modifier.size(58.dp)
                )
            }
        }

        Spacer(Modifier.height(40.dp))

        Text(
            page.title,
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 28.sp),
            fontWeight = FontWeight.Black,
            color = NumberOneColors.GoldLight,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(18.dp))

        Text(
            page.body,
            style = MaterialTheme.typography.bodyLarge,
            color = Color(0xFFE8E2D0),
            textAlign = TextAlign.Center,
            lineHeight = 26.sp
        )
    }
}
