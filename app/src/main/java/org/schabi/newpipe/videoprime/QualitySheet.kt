package org.schabi.newpipe.videoprime

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import java.util.function.Consumer
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.util.ThemeHelper

/**
 * PulsePlay: the video quality as a sheet from the bottom (like the speed one) instead of the
 * old menu with the container in every line ("MPEG-4 1080p60"). First "Automatic" (the highest
 * that plays smoothly, saying what plays now), then each resolution once, with its name (4K,
 * Full HD, HD). The chosen one has a violet tick ("on").
 */
object QualitySheet {

    /**
     * @param activity   where to show it
     * @param streams    the video's streams, best first (one line per resolution)
     * @param fixed      the resolution chosen by hand, or null when automatic
     * @param playingNow what plays now in automatic mode (e.g. "1080p60"), or null
     * @param onChosen   receives the chosen resolution, or null for automatic
     */
    @JvmStatic
    fun show(
        activity: FragmentActivity,
        streams: List<VideoStream>,
        fixed: String?,
        playingNow: String?,
        onChosen: Consumer<String?>
    ) {
        val dialog = NameSheet.dialog(activity)
        val colors = SheetColors(!ThemeHelper.isLightThemeSelected(activity))
        // one line per resolution (the same one may come in several containers)
        val lines = streams.distinctBy { it.getResolution() }
        dialog.setContentView(
            ComposeView(activity).apply {
                setContent {
                    VideoPrimeTheme(dark = colors.dark) {
                        SheetFrame(colors, stringResource(R.string.pulseplay_quality_title)) {
                            Column(
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Line(
                                    colors = colors,
                                    title = stringResource(R.string.pulseplay_quality_auto),
                                    subtitle = playingNow?.let {
                                        stringResource(R.string.pulseplay_quality_auto_now, it)
                                    } ?: stringResource(R.string.pulseplay_quality_auto_hint),
                                    badge = null,
                                    chosen = fixed == null
                                ) {
                                    dialog.dismiss()
                                    if (fixed != null) onChosen.accept(null)
                                }
                                lines.forEach { stream ->
                                    val resolution = stream.getResolution()
                                    Line(
                                        colors = colors,
                                        title = resolution,
                                        subtitle = null,
                                        badge = badgeOf(stream.height),
                                        chosen = fixed == resolution
                                    ) {
                                        dialog.dismiss()
                                        if (fixed != resolution) onChosen.accept(resolution)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        )
        dialog.show()
    }

    private fun badgeOf(height: Int): String? = when {
        height >= 2160 -> "4K"
        height >= 1440 -> "2K"
        height >= 1080 -> "Full HD"
        height >= 720 -> "HD"
        else -> null
    }

    @Composable
    private fun Line(
        colors: SheetColors,
        title: String,
        subtitle: String?,
        badge: String?,
        chosen: Boolean,
        onClick: () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (chosen) colors.raised else Color.Transparent)
                .focusRing(RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    if (badge != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            badge,
                            color = colors.muted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .border(1.dp, colors.outline, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
                if (subtitle != null) {
                    Text(subtitle, color = colors.muted, fontSize = 13.sp)
                }
            }
            if (chosen) {
                Text("✓", color = VideoPrimeColors.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
