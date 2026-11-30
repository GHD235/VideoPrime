package org.schabi.newpipe.videoprime

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * PulsePlay: a button or chip label on ONE line that shrinks (down to [minSize]) to fit its
 * space next to its icon, instead of breaking into two lines; only if even [minSize] does not
 * fit, it ends with "…".
 */
@Composable
fun FitText(
    text: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    minSize: TextUnit = 10.sp
) {
    Text(
        text,
        modifier = modifier,
        color = color,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        textAlign = textAlign,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = LocalTextStyle.current.copy(fontSize = size),
        autoSize = TextAutoSize.StepBased(minFontSize = minSize, maxFontSize = size, stepSize = 0.5.sp)
    )
}
