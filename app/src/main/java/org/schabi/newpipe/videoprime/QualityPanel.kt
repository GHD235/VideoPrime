package org.schabi.newpipe.videoprime

import android.view.ViewGroup
import android.widget.RelativeLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.function.Consumer
import kotlinx.coroutines.launch
import org.schabi.newpipe.R

/**
 * PulsePlay: the video quality as a panel that slides in from the right edge OVER the player
 * (it does not cover the whole screen as the bottom sheet did in landscape): "Automatic" first,
 * then one line per resolution. Tapping outside the panel, choosing, or Back closes it. While
 * it is open the player's controls underneath are out of the TV remote's reach.
 */
class QualityPanel(private val root: ViewGroup) {

    /** One line of the panel: "1080p60" and its size for the badge (1080). */
    class Choice(val label: String, val height: Int)

    private var view: ComposeView? = null
    private val blocked = mutableListOf<Pair<ViewGroup, Int>>()
    private var closing: (() -> Unit)? = null

    val isShowing: Boolean
        get() = view != null

    /**
     * @param choices    the resolutions of the video, best first
     * @param fixed      the resolution chosen by hand, or null when automatic
     * @param playingNow what plays now in automatic mode, or null
     * @param onChosen   receives the chosen resolution, or null for automatic
     */
    fun show(
        choices: List<Choice>,
        fixed: String?,
        playingNow: String?,
        onChosen: Consumer<String?>
    ) {
        remove()
        val lines = choices.distinctBy { it.label }
        val compose = ComposeView(root.context).apply {
            layoutParams = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setContent {
                VideoPrimeTheme(dark = true) {
                    Panel(lines, fixed, playingNow, onClose = { dismiss() }) { chosen ->
                        dismiss()
                        if (chosen != fixed) onChosen.accept(chosen)
                    }
                }
            }
        }
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i) as? ViewGroup ?: continue
            blocked += child to child.descendantFocusability
            child.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        root.addView(compose)
        compose.bringToFront()
        view = compose
    }

    /** Closes with the slide out; true if it was open (Back used it). */
    fun dismiss(): Boolean {
        if (view == null) return false
        val animateOut = closing
        if (animateOut != null) animateOut() else remove()
        return true
    }

    /** Takes it away at once (the player UI goes, another video...). */
    fun remove() {
        closing = null
        view?.let { root.removeView(it) }
        view = null
        blocked.forEach { (group, focusability) -> group.descendantFocusability = focusability }
        blocked.clear()
    }

    @Composable
    private fun Panel(
        lines: List<Choice>,
        fixed: String?,
        playingNow: String?,
        onClose: () -> Unit,
        onChosen: (String?) -> Unit
    ) {
        val slide = remember { Animatable(1f) }
        val scope = rememberCoroutineScope()
        val chosenFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            closing = {
                closing = null
                scope.launch {
                    slide.animateTo(1f, tween(160))
                    remove()
                }
            }
            slide.animateTo(0f, tween(200))
            runCatching { chosenFocus.requestFocus() }
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f * (1f - slide.value)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose
                )
        ) {
            val width = (maxWidth * 0.42f).coerceIn(230.dp, 340.dp).coerceAtMost(maxWidth)
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(width)
                    .fillMaxHeight()
                    .graphicsLayer { translationX = size.width * slide.value }
                    .clip(RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp))
                    .background(PANEL)
                    // taps inside the panel do not close it
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    stringResource(R.string.pulseplay_quality_title),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
                Line(
                    title = stringResource(R.string.pulseplay_quality_auto),
                    subtitle = playingNow?.let {
                        stringResource(R.string.pulseplay_quality_auto_now, it)
                    } ?: stringResource(R.string.pulseplay_quality_auto_hint),
                    badge = null,
                    chosen = fixed == null,
                    focus = if (fixed == null) chosenFocus else null
                ) { onChosen(null) }
                lines.forEach { choice ->
                    val resolution = choice.label
                    Line(
                        title = resolution,
                        subtitle = null,
                        badge = badgeOf(choice.height),
                        chosen = fixed == resolution,
                        focus = if (fixed == resolution) chosenFocus else null
                    ) { onChosen(resolution) }
                }
            }
        }
    }

    @Composable
    private fun Line(
        title: String,
        subtitle: String?,
        badge: String?,
        chosen: Boolean,
        focus: FocusRequester?,
        onClick: () -> Unit
    ) {
        val shape = RoundedCornerShape(14.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .let { if (focus != null) it.focusRequester(focus) else it }
                .clip(shape)
                .background(if (chosen) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                .focusRing(shape)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    if (badge != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            badge,
                            color = MUTED,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .border(1.dp, MUTED.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                if (subtitle != null) {
                    Text(subtitle, color = MUTED, fontSize = 12.sp)
                }
            }
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                if (chosen) {
                    Text("✓", color = VideoPrimeColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    private companion object {
        val PANEL = Color(0xF21A1726)
        val MUTED = Color(0xFFB4AFC6)

        fun badgeOf(height: Int): String? = when {
            height >= 2160 -> "4K"
            height >= 1440 -> "2K"
            height >= 1080 -> "Full HD"
            height >= 720 -> "HD"
            else -> null
        }
    }
}
