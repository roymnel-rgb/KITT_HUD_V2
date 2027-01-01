package com.kitt.hud.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kitt.hud.data.model.NavState
import com.kitt.hud.ui.theme.LocalKittColors
import java.util.Locale

/**
 * The green navigation info banner from the DRIVE screen (maneuver/lane arrows,
 * current street, remaining distance • time • ETA). Shared so the NAVIGATION (AR)
 * screen shows the same trip information while guiding — Roy found it missing
 * there on the road, 2027-01-01.
 */
@Composable
fun NavInfoBanner(
    navState: NavState,
    bannerTag: String,
    laneTag: String,
    maneuverTag: String,
    streetTag: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalKittColors.current
    val streetLabel = navState.currentStreet.ifBlank { navState.destinationName }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(colors.panelSurface, RoundedCornerShape(10.dp))
            .border(1.dp, colors.navGreenStrip, RoundedCornerShape(10.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp)
            .testTag(bannerTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Lane-guidance arrows replace the single maneuver arrow when the provider
        // supplies lane data (near junctions); otherwise the single arrow stays.
        if (navState.routeLaneRecommendations.isNotEmpty()) {
            LaneGuidanceArrows(
                lanes = navState.routeLaneRecommendations,
                testTag = laneTag
            )
        } else {
            Icon(
                imageVector = maneuverArrowIcon(navState.maneuver),
                contentDescription = navState.maneuver.name,
                tint = colors.navGreenStrip,
                modifier = Modifier
                    .size(30.dp)
                    .testTag(maneuverTag)
            )
        }
        if (streetLabel.isNotBlank()) {
            Text(
                text = streetLabel.uppercase(Locale.US),
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colors.textPrimary,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .basicMarquee()
                    .testTag(streetTag)
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        Text(
            text = "${navState.remainingDistanceText} • NEXT TURN ${navState.nextTurnDistanceText} • ${navState.remainingTimeText} • ETA ${navState.etaText}",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textMuted,
            maxLines = 1,
            softWrap = false
        )
    }
}
