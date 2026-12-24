package com.auvalys.music.feature.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.auvalys.music.R
import com.auvalys.music.feature.you.FlameTiers
import com.auvalys.music.feature.you.Flames
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import java.text.NumberFormat

// The streak row of the public profile's summary card (FEATURES 41.9, round b57: the owner, "the flame must not be
// big"): one calm row like the figure rows under it. The decisions are in ProfileStreak and ProfileSummary (pure,
// tested); this file only draws them.

/**
 * "Streak" with the level's name and the longest streak (when longer) grey under it, and at the end the small flame
 * (the icon family's flame, 18 dp, in the level's own colour pulled until it stands out from the card at 3:1) before
 * "12 hari". A streak that went out ([ProfileStreak.Hero.lit] false): the grey flame and "Padam", "Terpanjang N hari"
 * under the label; never a 0. No glow, no motion, nothing per frame. Read as one sentence.
 */
@Composable
internal fun StreakRow(s: ProfileStatsData, numbers: NumberFormat) {
    val c = Au.colors
    val hero = remember(s.streak, s.best) { ProfileStreak.hero(s.streak, s.best) }
    val ink =
        remember(hero.lit, hero.level, c.sheetGroup, c.dark, c.faint) {
            if (hero.lit) Color(ProfileStreak.flameInk(FlameTiers[hero.level].accent.toArgb(), c.sheetGroup.toArgb(), c.dark)) else c.faint
        }
    val label = stringResource(R.string.profile_b57_streak)
    val levelName = if (hero.lit) stringResource(Flames.NAMES[hero.level]) else null
    val best =
        if (hero.best > 0) pluralStringResource(R.plurals.profile_streak_best, ProfileFigures.quantity(hero.best.toLong()), numbers.format(hero.best.toLong())) else null
    val sub = listOfNotNull(levelName, best).joinToString(" · ").ifEmpty { null }
    val number = if (hero.lit) numbers.format(hero.streak.toLong()) else null
    val unit = if (hero.lit) pluralStringResource(R.plurals.profile_b57_unit_days, hero.streak) else stringResource(Flames.NAMES[0])
    val spoken = listOfNotNull(label, listOfNotNull(number, unit).joinToString(" "), levelName, best).joinToString(", ")
    ProfileStatRow(label, sub, spoken) { ProfileStatValue(number, unit, AuIcons.Flame, ink) }
}
