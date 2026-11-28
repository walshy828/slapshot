package com.slapshot.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slapshot.app.ai.Rubric
import com.slapshot.app.data.ShotType
import com.slapshot.app.reference.ReferenceCatalog
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Expandable "what good looks like" card for a rubric category; renders nothing for an unknown [categoryKey]. */
@Composable
fun ReferenceToggle(categoryKey: String, shotType: ShotType, startOpen: Boolean = false) {
    if (ReferenceCatalog.forCategory(categoryKey, shotType) == null) return
    var open by remember(categoryKey) { mutableStateOf(startOpen) }
    Column {
        TextButton(onClick = { open = !open }) {
            Text(if (open) "Hide visual guide" else "Show what good looks like")
        }
        if (open) ReferenceCard(categoryKey, shotType)
    }
}

@Composable
fun ReferenceCard(categoryKey: String, shotType: ShotType, modifier: Modifier = Modifier) {
    val ref = ReferenceCatalog.forCategory(categoryKey, shotType) ?: return
    val context = LocalContext.current
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "${Rubric.label(categoryKey)}: ${shotType.name.lowercase()} shot",
                style = MaterialTheme.typography.titleSmall,
            )
            ReferenceDiagram(categoryKey, shotType, Modifier.padding(vertical = 8.dp))
            ref.checkpoints.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            OutlinedButton(
                onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ref.watchUrl)))
                    } catch (_: ActivityNotFoundException) {
                    }
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Watch an example") }
        }
    }
}

@Composable
fun ReferenceDiagram(categoryKey: String, shotType: ShotType, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val ink = Ink(body = scheme.onSurface, good = scheme.primary, accent = scheme.tertiary, muted = scheme.outline)
    val measurer = rememberTextMeasurer()
    Canvas(
        modifier.fillMaxWidth().aspectRatio(1.8f).clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceVariant.copy(alpha = 0.4f)),
    ) {
        val c = Ctx(ink, measurer)
        when (categoryKey) {
            "stance_balance" -> stance(c)
            "weight_transfer" -> weightTransfer(c)
            "puck_position" -> puckPosition(c, shotType)
            "stick_loading" -> stickLoading(c, shotType)
            "rotation" -> rotation(c)
            "release" -> release(c, shotType)
            "follow_through" -> followThrough(c, shotType)
        }
    }
}

// ---- drawing toolkit -------------------------------------------------------------------------------------------

private class Ink(val body: Color, val good: Color, val accent: Color, val muted: Color)

private class Ctx(val ink: Ink, val measurer: TextMeasurer)

private data class P(val x: Float, val y: Float)

/** A square region of the canvas; poses are drawn in 0..1 coordinates with the ice at about y = 0.88. */
private class Frame(val ox: Float, val oy: Float, val s: Float) {
    fun p(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
    fun p(pt: P) = p(pt.x, pt.y)
}

/** Skater facing right (towards the target) seen from the side. [blade] is the stick tip; the lower hand sits on the shaft. */
private class Pose(
    val head: P, val shoulder: P, val hip: P,
    val kneeF: P, val footF: P, val kneeB: P, val footB: P,
    val handT: P, val blade: P,
) {
    val handB = P(handT.x + (blade.x - handT.x) * 0.4f, handT.y + (blade.y - handT.y) * 0.4f)
}

private val READY = Pose(P(.50f, .17f), P(.50f, .30f), P(.47f, .55f), P(.58f, .72f), P(.62f, .88f), P(.37f, .72f), P(.32f, .88f), P(.66f, .46f), P(.80f, .88f))
private val LOADED = Pose(P(.40f, .17f), P(.42f, .30f), P(.36f, .55f), P(.50f, .73f), P(.56f, .88f), P(.28f, .72f), P(.24f, .88f), P(.30f, .46f), P(.15f, .88f))
private val DRIVING = Pose(P(.56f, .19f), P(.56f, .32f), P(.52f, .56f), P(.63f, .73f), P(.66f, .88f), P(.44f, .77f), P(.32f, .86f), P(.66f, .48f), P(.82f, .88f))

private fun DrawScope.singleFrame(): Frame {
    val s = size.height * 0.92f
    return Frame((size.width - s) / 2f, 0f, s)
}

private fun DrawScope.pairFrames(): Pair<Frame, Frame> {
    val s = minOf(size.width / 2f, size.height * 0.92f)
    val gap = (size.width - 2 * s) / 2f
    return Frame(gap / 2f, 0f, s) to Frame(gap / 2f + s + gap, 0f, s)
}

private fun curve(from: Offset, control: Offset, to: Offset) = Path().apply {
    moveTo(from.x, from.y)
    quadraticTo(control.x, control.y, to.x, to.y)
}

private fun DrawScope.line(a: Offset, b: Offset, color: Color, width: Float = 3.dp.toPx()) =
    drawLine(color, a, b, width, StrokeCap.Round)

private fun DrawScope.dashed(a: Offset, b: Offset, color: Color) =
    drawLine(color, a, b, 2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))

private fun DrawScope.arrow(from: Offset, to: Offset, color: Color, width: Float = 3.dp.toPx()) {
    line(from, to, color, width)
    val angle = atan2(to.y - from.y, to.x - from.x)
    val head = 9.dp.toPx()
    for (turn in listOf(2.64f, -2.64f)) {
        line(to, Offset(to.x + head * cos(angle + turn), to.y + head * sin(angle + turn)), color, width)
    }
}

private fun DrawScope.label(c: Ctx, text: String, at: Offset, color: Color = c.ink.body) {
    val r = c.measurer.measure(text, TextStyle(fontSize = 11.sp, color = color))
    val x = (at.x - r.size.width / 2f).coerceIn(2f, (size.width - r.size.width - 2f).coerceAtLeast(2f))
    val y = (at.y - r.size.height / 2f).coerceIn(0f, (size.height - r.size.height).coerceAtLeast(0f))
    drawText(r, topLeft = Offset(x, y))
}

private fun DrawScope.ice(f: Frame, c: Ctx) = line(f.p(.06f, .88f), f.p(.94f, .88f), c.ink.muted, 2.dp.toPx())

private fun DrawScope.puck(at: Offset, c: Ctx) {
    drawCircle(c.ink.accent, radius = 5.dp.toPx(), center = at)
}

private fun DrawScope.figure(f: Frame, pose: Pose, c: Ctx) {
    val body = c.ink.body
    drawCircle(body, radius = f.s * 0.055f, center = f.p(pose.head), style = Stroke(3.dp.toPx()))
    line(f.p(pose.shoulder), f.p(pose.hip), body)
    line(f.p(pose.hip), f.p(pose.kneeF), body)
    line(f.p(pose.kneeF), f.p(pose.footF), body)
    line(f.p(pose.hip), f.p(pose.kneeB), body)
    line(f.p(pose.kneeB), f.p(pose.footB), body)
    line(f.p(pose.shoulder), f.p(pose.handT), body)
    line(f.p(pose.shoulder), f.p(pose.handB), body)
    val topEnd = P(pose.handT.x - (pose.blade.x - pose.handT.x) * 0.12f, pose.handT.y - (pose.blade.y - pose.handT.y) * 0.12f)
    line(f.p(topEnd), f.p(pose.blade), c.ink.muted, 2.dp.toPx())
    drawCircle(c.ink.good, radius = 3.5.dp.toPx(), center = f.p(pose.handT))
    drawCircle(c.ink.good, radius = 3.5.dp.toPx(), center = f.p(pose.handB))
}

// ---- one diagram per rubric category ---------------------------------------------------------------------------

private fun DrawScope.stance(c: Ctx) {
    val f = singleFrame()
    ice(f, c)
    figure(f, READY, c)
    dashed(f.p(.47f, .58f), f.p(.47f, .88f), c.ink.good)
    label(c, "Centered", f.p(.47f, .95f), c.ink.good)
    label(c, "Head up", f.p(.50f, .05f), c.ink.good)
    label(c, "Knees bent", f.p(.20f, .68f), c.ink.good)
    arrow(f.p(.27f, .68f), f.p(.34f, .70f), c.ink.good, 2.dp.toPx())
    arrow(f.p(.43f, .83f), f.p(.32f, .83f), c.ink.accent, 2.dp.toPx())
    arrow(f.p(.51f, .83f), f.p(.62f, .83f), c.ink.accent, 2.dp.toPx())
    label(c, "Wide base", f.p(.78f, .68f), c.ink.accent)
}

private fun DrawScope.weightTransfer(c: Ctx) {
    val (left, right) = pairFrames()
    for ((f, pose) in listOf(left to LOADED, right to DRIVING)) {
        ice(f, c)
        figure(f, pose, c)
    }
    puck(left.p(.19f, .86f), c)
    puck(right.p(.87f, .86f), c)
    arrow(left.p(.40f, 1.0f), left.p(.40f, .92f), c.ink.good)
    label(c, "1. Load back", left.p(.40f, .05f), c.ink.good)
    arrow(right.p(.66f, 1.0f), right.p(.66f, .92f), c.ink.good)
    label(c, "2. Drive front", right.p(.58f, .05f), c.ink.good)
    arrow(Offset(size.width / 2f - 12.dp.toPx(), size.height * 0.45f), Offset(size.width / 2f + 12.dp.toPx(), size.height * 0.45f), c.ink.accent)
}

/** Top-down view, target to the right. */
private fun DrawScope.puckPosition(c: Ctx, type: ShotType) {
    val f = singleFrame()
    val puckX = when (type) {
        ShotType.WRIST -> .52f
        ShotType.SNAP -> .46f
        ShotType.SLAP -> .62f
    }
    val feetY = .72f
    for (x in listOf(.30f, .62f)) {
        drawOval(c.ink.body, f.p(x - .11f, feetY - .05f), Size(.22f * f.s, .10f * f.s), style = Stroke(3.dp.toPx()))
    }
    label(c, "Back foot", f.p(.30f, .86f), c.ink.muted)
    label(c, "Front foot", f.p(.62f, .86f), c.ink.muted)
    val blade = f.p(puckX - .05f, .36f)
    val top = f.p(.32f, .60f)
    line(top, blade, c.ink.muted, 2.dp.toPx())
    val lower = Offset(top.x + (blade.x - top.x) * 0.45f, top.y + (blade.y - top.y) * 0.45f)
    drawCircle(c.ink.good, radius = 5.dp.toPx(), center = top)
    drawCircle(c.ink.good, radius = 5.dp.toPx(), center = lower)
    puck(f.p(puckX, .36f), c)
    label(c, "Hands a forearm apart", f.p(.22f, .52f), c.ink.good)
    label(c, if (type == ShotType.SNAP) "Puck close to body" else "Puck by front foot", f.p(puckX, .22f), c.ink.accent)
    arrow(f.p(.80f, .45f), f.p(.97f, .45f), c.ink.muted)
    label(c, "Target", f.p(.89f, .35f), c.ink.muted)
}

private fun DrawScope.stickLoading(c: Ctx, type: ShotType) {
    val f = singleFrame()
    ice(f, c)
    val hand = f.p(.30f, .12f)
    val bladeX = if (type == ShotType.SLAP) .64f else .70f
    val blade = f.p(bladeX, .86f)
    dashed(hand, blade, c.ink.muted)
    val bow = when (type) {
        ShotType.SNAP -> .10f
        else -> .20f
    }
    drawPath(curve(hand, f.p(.50f - bow, .45f), blade), c.ink.body, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
    puck(f.p(bladeX + .06f, .86f), c)
    arrow(Offset(hand.x, 0f), Offset(hand.x, hand.y - 3.dp.toPx()), c.ink.good)
    label(c, "Press down", f.p(.14f, .07f), c.ink.good)
    label(c, if (type == ShotType.SLAP) "Strike behind puck" else "Shaft bows", f.p(.80f, .55f), c.ink.accent)
    label(c, "Straight shaft", f.p(.62f, .20f), c.ink.muted)
}

/** Top-down view, target to the right: hips lead, shoulders follow, both end facing the target. */
private fun DrawScope.rotation(c: Ctx) {
    val (left, right) = pairFrames()
    fun bar(f: Frame, degrees: Float, length: Float, color: Color, dash: Boolean = false) {
        val rad = Math.toRadians(degrees.toDouble())
        val dx = (cos(rad) * length / 2).toFloat()
        val dy = (sin(rad) * length / 2).toFloat()
        val a = f.p(.5f - dx, .52f + dy)
        val b = f.p(.5f + dx, .52f - dy)
        if (dash) dashed(a, b, color) else line(a, b, color, 5.dp.toPx())
    }
    for ((f, hips, shoulders) in listOf(Triple(left, 0f, 0f), Triple(right, 80f, 62f))) {
        bar(f, hips, .34f, c.ink.accent)
        bar(f, shoulders, .50f, c.ink.good)
        drawCircle(c.ink.body, radius = f.s * 0.05f, center = f.p(.5f, .52f), style = Stroke(3.dp.toPx()))
    }
    bar(right, 0f, .50f, c.ink.muted, dash = true)
    arrow(right.p(.80f, .30f), right.p(.92f, .30f), c.ink.muted)
    label(c, "Load", left.p(.5f, .08f))
    label(c, "Finish", right.p(.5f, .08f))
    label(c, "Shoulders", left.p(.5f, .30f), c.ink.good)
    label(c, "Hips lead", left.p(.5f, .78f), c.ink.accent)
    label(c, "Chest to target", right.p(.45f, .93f), c.ink.good)
}

private fun DrawScope.release(c: Ctx, type: ShotType) {
    val f = singleFrame()
    ice(f, c)
    when (type) {
        ShotType.WRIST -> {
            // blade seen side-on, puck rolling heel (left) to toe (right)
            drawPath(curve(f.p(.20f, .62f), f.p(.50f, .86f), f.p(.82f, .60f)), c.ink.body, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            listOf(.32f to .70f, .46f to .74f, .60f to .72f, .72f to .66f).forEachIndexed { i, (x, y) ->
                drawCircle(c.ink.accent.copy(alpha = 0.3f + 0.2f * i), radius = 6.dp.toPx(), center = f.p(x, y - .05f))
            }
            arrow(f.p(.28f, .36f), f.p(.74f, .36f), c.ink.good)
            label(c, "Heel", f.p(.22f, .50f), c.ink.muted)
            label(c, "Toe", f.p(.80f, .50f), c.ink.muted)
            label(c, "Puck rolls heel to toe, wrists snap", f.p(.5f, .22f), c.ink.good)
        }
        ShotType.SNAP -> {
            line(f.p(.30f, .84f), f.p(.46f, .84f), c.ink.body, 5.dp.toPx())
            puck(f.p(.50f, .82f), c)
            dashed(f.p(.50f, .82f), f.p(.28f, .82f), c.ink.muted)
            arrow(f.p(.50f, .60f), f.p(.80f, .60f), c.ink.good)
            label(c, "Short, quick release", f.p(.5f, .30f), c.ink.good)
            label(c, "Minimal wind-up", f.p(.30f, .72f), c.ink.muted)
        }
        ShotType.SLAP -> {
            drawPath(curve(f.p(.14f, .12f), f.p(.20f, .78f), f.p(.60f, .86f)), c.ink.good, style = Stroke(3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))))
            line(f.p(.56f, .86f), f.p(.66f, .86f), c.ink.body, 5.dp.toPx())
            puck(f.p(.70f, .84f), c)
            label(c, "Backswing", f.p(.22f, .22f), c.ink.muted)
            label(c, "Contact behind the puck", f.p(.62f, .70f), c.ink.good)
            arrow(f.p(.74f, .82f), f.p(.94f, .82f), c.ink.accent)
        }
    }
}

private fun DrawScope.followThrough(c: Ctx, type: ShotType) {
    val f = singleFrame()
    ice(f, c)
    val bladeY = when (type) {
        ShotType.WRIST -> .34f
        ShotType.SNAP -> .40f
        ShotType.SLAP -> .16f
    }
    val finish = Pose(
        P(.45f, .17f), P(.47f, .30f), P(.45f, .55f), P(.56f, .72f), P(.60f, .88f), P(.38f, .75f), P(.30f, .86f),
        P(.56f, .42f), P(.92f, bladeY),
    )
    figure(f, finish, c)
    val target = f.p(1.02f, bladeY)
    drawCircle(c.ink.accent, radius = 7.dp.toPx(), center = target, style = Stroke(3.dp.toPx()))
    dashed(f.p(finish.blade), target, c.ink.good)
    dashed(f.p(.51f, .15f), f.p(.96f, bladeY - .02f), c.ink.muted)
    label(c, "Blade points at target", f.p(.72f, if (type == ShotType.SLAP) .06f else bladeY - .12f), c.ink.good)
    label(c, "Eyes on target", f.p(.28f, .09f), c.ink.muted)
    label(c, "Finish matches shot height", f.p(.45f, .96f), c.ink.accent)
}
