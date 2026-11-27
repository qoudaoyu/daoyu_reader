package com.daoyu.tingshu.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FormatClear
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.daoyu.tingshu.data.BookNote
import com.daoyu.tingshu.ui.Palette
import com.daoyu.tingshu.ui.ReaderTheme
import kotlin.math.hypot

/** A selected body range [start, end) in one chapter; markId = the underline/note it came from (tap on a mark). */
data class TextSel(val chapter: Int, val start: Int, val end: Int, val markId: Long? = null)

private val BarBg = Color(0xFF3A3A3C)

/**
 * Overlay shown while text is selected: drag handles, a dark action bar (复制 / 划线 / 写想法 / 听当前)
 * and, for a mark with a note, the note above the bar. Taps outside the selection close it.
 */
@Composable
fun SelectionLayer(
    ref: PageRef,
    sel: TextSel,
    mark: BookNote?,
    insets: PageInsets,
    onChange: (TextSel) -> Unit,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onUnderline: () -> Unit,
    onRemoveMark: () -> Unit,
    onThought: () -> Unit,
    onListen: () -> Unit,
    more: List<Pair<String, () -> Unit>>,
) {
    val density = LocalDensity.current
    val left = with(density) { insets.left.toPx() }
    val top = with(density) { insets.top.toPx() }
    val lineTop = ref.layout.layout.getLineTop(ref.page.startLine).toFloat()
    val dy = top - lineTop  // layout y -> screen y
    val bands = remember(ref.key, sel.chapter, sel.start, sel.end) { ref.layout.bands(sel.start, sel.end) }
    if (bands.isEmpty()) return
    val first = bands.first()
    val last = bands.last()
    val knob = with(density) { 7.dp.toPx() }
    val pad = ref.layout.layout.paint.textSize * 0.1f
    // handle anchors in screen coordinates
    val startX = first.left + left
    val startTop = first.top - pad + dy
    val startBottom = first.bottom + pad + dy
    val endX = last.right + left
    val endTop = last.top - pad + dy
    val endBottom = last.bottom + pad + dy

    val curSel by rememberUpdatedState(sel)
    val change by rememberUpdatedState(onChange)
    val dismiss by rememberUpdatedState(onDismiss)
    val geo by rememberUpdatedState(floatArrayOf(startX, startTop - knob, endX, endBottom + knob, (startTop + startBottom) / 2, (endTop + endBottom) / 2))

    Box(
        Modifier.fillMaxSize().pointerInput(ref.key) {
            val grab = 34.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val g = geo
                val dStart = minOf(hypot(down.position.x - g[0], down.position.y - g[1]), hypot(down.position.x - g[0], down.position.y - g[4]))
                val dEnd = minOf(hypot(down.position.x - g[2], down.position.y - g[3]), hypot(down.position.x - g[2], down.position.y - g[5]))
                var mode = when {
                    dStart < grab && dStart <= dEnd -> 1
                    dEnd < grab -> 2
                    else -> 0
                }
                // finger sits on the knob; aim at the middle of the text line instead
                val aimDy = if (mode == 1) g[4] - down.position.y else if (mode == 2) g[5] - down.position.y else 0f
                var moved = false
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (!ch.pressed) break
                    if (mode == 0) { if ((ch.position - down.position).getDistance() > 12.dp.toPx()) moved = true; continue }
                    moved = true
                    val lx = ch.position.x - left
                    val ly = ch.position.y + aimDy - dy
                    val off = ref.layout.bodyAt(ref.page, lx, ly)
                    val s = curSel
                    var ns = s.start; var ne = s.end
                    if (mode == 1) ns = off else ne = off
                    if (ns > ne) { val t = ns; ns = ne; ne = t; mode = 3 - mode }
                    if (ne <= ns) ne = (ns + 1).coerceAtMost(ref.page.endBody)
                    if (ne > ns && (ns != s.start || ne != s.end)) change(TextSel(s.chapter, ns, ne, null))
                }
                if (mode == 0 && !moved) dismiss()
            }
        }
    ) {
        val knobColor = Palette.Gold
        Canvas(Modifier.fillMaxSize()) {
            val w = 2.dp.toPx()
            drawLine(knobColor, Offset(startX, startTop), Offset(startX, startBottom), w)
            drawCircle(knobColor, knob, Offset(startX, startTop - knob))
            drawLine(knobColor, Offset(endX, endTop), Offset(endX, endBottom), w)
            drawCircle(knobColor, knob, Offset(endX, endBottom + knob))
        }
        val gapPx = with(density) { 24.dp.toPx() }
        ActionBarPlacement(selTop = startTop - knob * 2 - gapPx * 0.4f, selBottom = endBottom + knob * 2 + gapPx * 0.4f) {
            Column(Modifier.widthIn(max = 420.dp).width(androidx.compose.foundation.layout.IntrinsicSize.Max)) {
                if (mark != null && mark.note.isNotEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BarBg).clickable(onClick = onThought)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column {
                            Text("我的想法", color = Palette.Gold, fontSize = 12.sp)
                            Spacer(Modifier.height(4.dp))
                            Text(mark.note, color = Color.White, fontSize = 14.sp, lineHeight = 21.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                ActionBar(mark, onCopy, onUnderline, onRemoveMark, onThought, onListen, more, Modifier.fillMaxWidth())
            }
        }
    }
}

/** Puts the action bar under the selection, or above it when there is no room below. */
@Composable
private fun ActionBarPlacement(selTop: Float, selBottom: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    Layout(content, Modifier.fillMaxSize()) { measurables, constraints ->
        val margin = with(density) { 14.dp.roundToPx() }
        val p = measurables.first().measure(Constraints(maxWidth = (constraints.maxWidth - margin * 2).coerceAtLeast(0), maxHeight = constraints.maxHeight))
        val h = constraints.maxHeight
        val below = selBottom.toInt()
        val above = selTop.toInt() - p.height
        val y = when {
            below + p.height <= h - margin * 3 -> below
            above >= margin * 3 -> above
            else -> (h - p.height) / 2
        }
        layout(constraints.maxWidth, h) { p.place((constraints.maxWidth - p.width) / 2, y) }
    }
}

@Composable
private fun ActionBar(
    mark: BookNote?,
    onCopy: () -> Unit, onUnderline: () -> Unit, onRemoveMark: () -> Unit, onThought: () -> Unit, onListen: () -> Unit,
    more: List<Pair<String, () -> Unit>>,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(BarBg).padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        if (!expanded) {
            BarItem(Icons.Outlined.ContentCopy, "复制", onCopy)
            if (mark == null) BarItem(Icons.Outlined.FormatUnderlined, "划线", onUnderline)
            else BarItem(Icons.Outlined.FormatClear, if (mark.note.isEmpty()) "删除划线" else "删除", onRemoveMark)
            BarItem(Icons.Outlined.RateReview, "写想法", onThought)
            BarItem(Icons.Outlined.Headphones, "听当前", onListen)
            if (more.isNotEmpty()) BarItem(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) { expanded = true }
        } else {
            BarItem(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, null) { expanded = false }
            more.forEach { (t, on) ->
                Box(Modifier.height(56.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = on).padding(horizontal = 12.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text(t, color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun BarItem(icon: ImageVector, label: String?, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
            .padding(horizontal = if (label == null) 6.dp else 12.dp, vertical = 6.dp)
            .heightIn(min = 44.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(22.dp))
        if (label != null) {
            Spacer(Modifier.height(3.dp))
            Text(label, color = Color.White, fontSize = 12.sp)
        }
    }
}

/** 写想法 / 改想法 */
@Composable
fun ThoughtDialog(theme: ReaderTheme, quote: String, initial: String, onSave: (String) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = theme.bg, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                Text(if (initial.isEmpty()) "写想法" else "我的想法", color = theme.text, fontSize = 16.sp)
                Spacer(Modifier.height(10.dp))
                Row {
                    Box(Modifier.width(3.dp).height(40.dp).background(Palette.Gold.copy(alpha = 0.7f)))
                    Spacer(Modifier.width(10.dp))
                    Text(quote, color = theme.secondary, fontSize = 13.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    placeholder = { Text("写下你的想法…", color = theme.secondary) },
                    minLines = 4, maxLines = 10,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = theme.text, unfocusedTextColor = theme.text, cursorColor = Palette.Gold,
                        focusedBorderColor = Palette.Gold, unfocusedBorderColor = theme.secondary.copy(alpha = 0.4f),
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                )
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    if (onDelete != null) {
                        TextButton(onClick = onDelete) { Text("删除想法", color = theme.secondary) }
                        Spacer(Modifier.weight(1f))
                    }
                    TextButton(onClick = onDismiss) { Text("取消", color = theme.secondary) }
                    TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) {
                        Text("保存", color = if (text.isNotBlank()) Palette.Gold else theme.secondary.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
