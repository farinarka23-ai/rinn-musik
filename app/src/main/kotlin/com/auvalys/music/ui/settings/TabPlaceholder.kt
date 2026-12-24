package com.auvalys.music.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.ui.components.BackButton
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.nav.LocalNavigator
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.theme.Au

/**
 * Shown while the screen of a tab (Library, You) or a feature page is not there yet. The You placeholder still gives
 * the way into Settings and About.
 */
@Composable
fun TabPlaceholder(route: Route?, scope: ScreenScope) {
    val c = Au.colors
    val nav = LocalNavigator.current
    val title =
        when (route) {
            Route.Library -> R.string.look_tab_library
            Route.You -> R.string.look_tab_you
            else -> null
        }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (title == null) {
            BackButton(onBack = scope.back, onLongClick = { nav?.backToRoot() }, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
        } else {
            Text(stringResource(title), style = Au.type.display, color = c.text, modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 12.dp))
        }
        if (route == Route.You) {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surface)) {
                SettingsRow(stringResource(R.string.settings), icon = AuIcons.Settings, onClick = { scope.open(Route.Settings()) })
                SettingsRow(stringResource(R.string.settings_part_about), icon = AuIcons.Info, onClick = { scope.open(Route.Settings("about")) })
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(if (title == null) R.string.look_page_missing else R.string.coming_soon), style = Au.type.body, color = c.muted)
            }
        }
    }
}
