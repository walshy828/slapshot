package com.slapshot.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slapshot.app.R
import kotlinx.coroutines.launch

private val OnDark = Color(0xFFE8F1FA)
private val OnDarkMuted = Color(0xFF9FB4CC)
private val Panel = Color(0x1AFFFFFF)

private data class Page(@DrawableRes val icon: Int, val eyebrow: String, val title: String, val body: String)

private val pages = listOf(
    Page(R.drawable.ic_stick, "Technique check", "Film from the side.\nGet scored like a coach would.", "Seven parts of the shot rated 0-10, from stance and weight transfer to release and follow-through, with the drills that fix your weakest link."),
    Page(R.drawable.ic_net, "Shooting session", "Film from behind.\nSee where every shot went.", "Shots counted and timed from sound. Add shot tracking and each one is called goal, post or miss, with placement and speed."),
    Page(R.drawable.ic_progress, "Progress", "Every session on the board.", "Compare any two sessions side by side, follow your trend per category, and chase new personal bests."),
)

/**
 * First-run flow: a brand intro, one page per feature, then what leaves the phone and agreement. Always drawn on the
 * dark rink palette so it looks the same whatever the system theme.
 */
@Composable
fun WelcomeFlow(onAccept: () -> Unit) {
    val total = pages.size + 2
    val pager = rememberPagerState(pageCount = { total })
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == total - 1

    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0F3A63), Color(0xFF08111F), Color(0xFF050B15))))
            .rinkMarkings(Color(0x1F89C9FF), RedLine.copy(alpha = 0.18f)),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().widthIn(max = 560.dp).align(Alignment.TopCenter)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Wordmark(sizeSp = 20)
                Spacer(Modifier.weight(1f))
                if (pager.currentPage in 1 until total - 1) {
                    TextButton(onClick = { scope.launch { pager.animateScrollToPage(total - 1) } }) { Text("Skip", color = OnDarkMuted) }
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
                when (i) {
                    0 -> IntroPage()
                    total - 1 -> PrivacyPage()
                    else -> FeaturePage(pages[i - 1], i - 1)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
                repeat(total) { i -> PuckDot(i == pager.currentPage) }
            }
            Button(
                onClick = { if (last) onAccept() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (last) RedLine else IceBlue, contentColor = if (last) Color.White else Color(0xFF00233A)),
                shape = RoundedCornerShape(18.dp),
            ) {
                Text(
                    when {
                        pager.currentPage == 0 -> "Drop the puck"
                        last -> "I agree. Let's go"
                        else -> "Next"
                    },
                    fontWeight = FontWeight.Bold, fontSize = 16.sp,
                )
            }
            if (last) {
                Text(
                    "Tap to confirm you're an adult, or a parent or guardian of the player.",
                    color = OnDarkMuted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                )
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** Page indicator: a puck that stretches on the current page. */
@Composable
private fun PuckDot(active: Boolean) {
    val w by animateDpAsState(if (active) 26.dp else 8.dp, label = "dot")
    val c by animateColorAsState(if (active) IceBlue else Color(0x55FFFFFF), label = "dotColor")
    Box(Modifier.padding(horizontal = 4.dp).size(width = w, height = 8.dp).clip(RoundedCornerShape(50)).background(c))
}

@Composable
private fun IntroPage() {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BrandMark(size = 132.dp)
        Spacer(Modifier.height(28.dp))
        Wordmark(sizeSp = 44)
        Spacer(Modifier.height(10.dp))
        Text("Your shot, analyzed.", color = OnDark, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        Text(
            "Record a few shots on your phone. SlapShot breaks down your technique, tracks where the puck goes and shows you getting better, session after session.",
            color = OnDarkMuted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun FeaturePage(page: Page, index: Int) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.fillMaxWidth().weight(1f, fill = false).aspectRatio(1.35f).clip(RoundedCornerShape(28.dp)).background(Panel),
            contentAlignment = Alignment.Center,
        ) {
            when (index) {
                0 -> TechniquePreview()
                1 -> NetPreview()
                else -> TrendPreview()
            }
        }
        Spacer(Modifier.height(28.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(IceBlue.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                AppIcon(page.icon, null, tint = IceBlue, size = 18.dp)
            }
            Spacer(Modifier.width(10.dp))
            Eyebrow(page.eyebrow, color = IceBlue)
        }
        Spacer(Modifier.height(10.dp))
        Text(page.title, color = OnDark, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(10.dp))
        Text(page.body, color = OnDarkMuted, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Mock report: a score ring and a few category bars. */
@Composable
private fun TechniquePreview() {
    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
        ScoreRingOnDark(0.78f, "7.8")
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("Stance" to 0.82f, "Weight transfer" to 0.64f, "Release" to 0.9f, "Follow-through" to 0.48f).forEach { (label, v) ->
                Column {
                    Text(label, color = OnDarkMuted, style = MaterialTheme.typography.labelMedium)
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Color(0x22FFFFFF))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(v).clip(RoundedCornerShape(50)).background(if (v >= 0.75f) GoalColor else if (v >= 0.5f) IceBlue else IronColor))
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreRingOnDark(fraction: Float, label: String) {
    Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = 9.dp.toPx()
            val arc = androidx.compose.ui.geometry.Size(size.width - s, size.height - s)
            drawArc(Color(0x22FFFFFF), 135f, 270f, false, Offset(s / 2, s / 2), arc, style = Stroke(s, cap = StrokeCap.Round))
            drawArc(GoalColor, 135f, 270f * fraction, false, Offset(s / 2, s / 2), arc, style = Stroke(s, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Color.White, fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = 34.sp)
            Text("/ 10", color = OnDarkMuted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Mock net chart with a scatter of goals, posts and misses. */
@Composable
private fun NetPreview() {
    val shots = listOf(
        Triple(0.12f, 0.18f, GoalColor), Triple(0.86f, 0.16f, GoalColor), Triple(0.80f, 0.28f, GoalColor),
        Triple(0.22f, 0.74f, GoalColor), Triple(0.55f, 0.82f, GoalColor), Triple(0.92f, 0.86f, GoalColor),
        Triple(1.0f, 0.4f, IronColor), Triple(0.45f, 0.0f, IronColor), Triple(-0.14f, 0.55f, MissColor),
        Triple(1.16f, 0.12f, MissColor), Triple(0.62f, -0.16f, MissColor),
    )
    Canvas(Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 34.dp)) {
        val w = size.width; val h = size.height
        val grid = Color(0x33FFFFFF)
        for (f in listOf(1f / 3, 2f / 3)) {
            drawLine(grid, Offset(w * f, 0f), Offset(w * f, h), 1.dp.toPx())
            drawLine(grid, Offset(0f, h * f), Offset(w, h * f), 1.dp.toPx())
        }
        drawLine(Color(0x88CFEFFF), Offset(-w * 0.2f, h), Offset(w * 1.2f, h), 2.dp.toPx())
        val frame = Path().apply { moveTo(0f, h); lineTo(0f, 0f); lineTo(w, 0f); lineTo(w, h) }
        drawPath(frame, NetRed, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
        shots.forEach { (x, y, c) ->
            drawCircle(c, 7.dp.toPx(), Offset(w * x, h * y))
            drawCircle(Color.White.copy(alpha = 0.9f), 7.dp.toPx(), Offset(w * x, h * y), style = Stroke(1.dp.toPx()))
        }
    }
}

/** Mock trend line climbing session by session. */
@Composable
private fun TrendPreview() {
    val values = listOf(5.2f, 5.6f, 5.4f, 6.3f, 6.1f, 7.0f, 7.6f)
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Improving", color = GoalColor, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            Text("+2.4", color = GoalColor, fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        }
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val w = size.width; val h = size.height
            for (g in 0..3) drawLine(Color(0x22FFFFFF), Offset(0f, h * g / 3f), Offset(w, h * g / 3f), 1.dp.toPx())
            fun pt(i: Int) = Offset(w * i / (values.size - 1), h - (values[i] - 4f) / 4.5f * h)
            val area = Path().apply {
                moveTo(0f, h); values.indices.forEach { lineTo(pt(it).x, pt(it).y) }; lineTo(w, h); close()
            }
            drawPath(area, Brush.verticalGradient(listOf(IceBlue.copy(alpha = 0.35f), Color.Transparent)))
            val line = Path().apply { values.indices.forEach { if (it == 0) moveTo(pt(it).x, pt(it).y) else lineTo(pt(it).x, pt(it).y) } }
            drawPath(line, IceBlue, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            values.indices.forEach { drawCircle(IceBlue, 4.dp.toPx(), pt(it)) }
            drawCircle(Color.White, 6.dp.toPx(), pt(values.size - 1))
            drawCircle(IceBlue, 4.dp.toPx(), pt(values.size - 1))
        }
    }
}

/** What leaves the phone and what stays on it. The agreement itself is the main button below. */
@Composable
private fun PrivacyPage() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(RedLine.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                AppIcon(R.drawable.ic_shield, null, tint = RedLine, size = 18.dp)
            }
            Spacer(Modifier.width(10.dp))
            Eyebrow("Before you hit the ice", color = RedLine)
        }
        Text("Your video, your call.", color = OnDark, style = MaterialTheme.typography.headlineMedium)
        PrivacyBlock(
            "What leaves this phone",
            "With AI review on (the default), SlapShot sends the technique video you record to Google's Gemini AI. On-device only mode, in Settings, uploads nothing.",
            "Shooting sessions never go to the cloud. If you set up shot tracking, those clips go only to the service you run on your own network.",
        )
        PrivacyBlock(
            "What stays on it",
            "Player profiles, scores and history stay on this device. Videos are deleted after analysis unless you turn on \"Keep videos\" in Settings.",
            "Body angles (knee bend, lean, stance, weight transfer) are measured on this phone with pose tracking.",
        )
        PrivacyBlock(
            "Good to know",
            "If the player is under 18, a parent or guardian should agree before any video of them is uploaded.",
            "This is a training aid, not a replacement for a coach.",
        )
    }
}

@Composable
private fun PrivacyBlock(title: String, vararg lines: String) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = OnDark, style = MaterialTheme.typography.titleMedium)
        lines.forEach { Text(it, color = OnDarkMuted, style = MaterialTheme.typography.bodyMedium) }
    }
}
