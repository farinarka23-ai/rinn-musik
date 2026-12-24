package com.auvalys.music.feature.poster.enhance

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.feature.poster.PLabel
import com.auvalys.music.feature.poster.PosterViewModel
import com.auvalys.music.ui.components.AuSegmented

/** The Photo tab's "Tingkatkan kualitas" row (FEATURES.md 22.13): Mati | Tajam | HD, an iOS segmented control. */
@Composable
fun EnhanceRow(vm: PosterViewModel) {
    PLabel(stringResource(R.string.poster_enhance))
    AuSegmented(
        EnhanceLevel.entries,
        vm.doc.photo.enhance,
        { level -> vm.change { it.copy(photo = it.photo.copy(enhance = level)) } },
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        dark = true,
    ) {
        stringResource(
            when (it) {
                EnhanceLevel.OFF -> R.string.poster_enhance_off
                EnhanceLevel.SHARP -> R.string.poster_enhance_sharp
                EnhanceLevel.HD -> R.string.poster_enhance_hd
            },
        )
    }
}
