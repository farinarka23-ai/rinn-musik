package com.auvalys.music.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector

/*
 * Auvalys's own line icons (drawn for this app) for the few keys the Lucide and Ionicons sets of the Line and iOS styles
 * do not have, the bottom-bar icons of the iOS style (the older iOS look: filled house and person when selected, a
 * beamed music note for the library) and the iOS-style transport (double triangles, as on the old Auralys).
 * Same compact format as IconData.kt.
 */
internal object OwnData {
    private const val CLOUD = "M7 19h10.5a4 4 0 0 0 .6-7.95A6 6 0 0 0 6.6 9.1A5 5 0 0 0 7 19Z"

    fun get(key: String): String? =
        when (key) {
            "cloud" -> "24,24,0;S1.9,rr|$CLOUD"
            "cloud_off" -> "24,24,0;S1.9,rr|$CLOUD;S1.9,rr|M3.5 3.5l17 17"
            "cloud_check" -> "24,24,0;S1.9,rr|$CLOUD;S1.9,rr|M9.3 14.2l2 2 3.6-3.6"
            "database" ->
                "24,24,0;S1.9,rr|M4.5 5.8a7.5 2.6 0 1 0 15 0a7.5 2.6 0 1 0 -15 0Z;S1.9,rr|M4.5 5.8v12.4c0 1.4 3.4 2.6 7.5 2.6s7.5-1.2 7.5-2.6V5.8;" +
                    "S1.9,rr|M4.5 12c0 1.4 3.4 2.6 7.5 2.6s7.5-1.2 7.5-2.6"
            "trending_up" -> "24,24,0;S1.9,rr|M3 17l6-6 4 4 8-8;S1.9,rr|M15 7h6v6"
            "upload" -> "24,24,0;S1.9,rr|M12 15V4;S1.9,rr|M7 9l5-5 5 5;S1.9,rr|M5 15v3a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-3"
            "edit" -> "24,24,0;S1.9,rr|M11 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-5;S1.9,rr|M18.4 3.6a2 2 0 0 1 2.9 2.9L12 15.8l-3.8.9.9-3.8Z"
            "file_export" -> "24,24,0;S1.9,rr|M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8Z;S1.9,rr|M14 3v5h5;S1.9,rr|M12 17v-6;S1.9,rr|M9.5 13.5L12 11l2.5 2.5"
            "queue_add" -> "24,24,0;S1.9,rr|M3 6h12;S1.9,rr|M3 11h12;S1.9,rr|M3 16h7;S1.9,rr|M16 18a2 2 0 1 0 4 0a2 2 0 1 0 -4 0Z;S1.9,rr|M20 18V8l2.5 1"
            "moon" -> "24,24,0;S1.9,rr|M20.5 14.2A8.5 8.5 0 1 1 9.8 3.5a6.8 6.8 0 0 0 10.7 10.7Z"
            // the bottom bar: a rounded frame with a bar across its lower part (thin line version)
            // the player menu: Dengar bersama (two people) and Ekualiser sistem (a phone with equaliser bars)
            "people" -> "24,24,0;S2,rr|M9.5 4.9a3.2 3.2 0 1 0 0 6.4a3.2 3.2 0 1 0 0-6.4Z;S2,rr|M3 19.5c.4-3.6 3-5.6 6.5-5.6s6.1 2 6.5 5.6;S2,rr|M15.9 5.2a2.9 2.9 0 0 1 0 5.6;S2,rr|M17.6 14.2c2 .5 3.4 2.2 3.7 4.6"
            "phone_eq" -> "24,24,0;S2,rr|M7 2.8h10a2 2 0 0 1 2 2v14.4a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4.8a2 2 0 0 1 2-2Z;S2,rr|M8.9 14.8v2.4;S2,rr|M12 8.8v8.4;S2,rr|M15.1 11.8v5.4"
            "nav_bar" -> "24,24,0;S1.6,rr|M5.6 3h12.8a2.6 2.6 0 0 1 2.6 2.6v12.8a2.6 2.6 0 0 1-2.6 2.6H5.6A2.6 2.6 0 0 1 3 18.4V5.6A2.6 2.6 0 0 1 5.6 3Z;S1.6,|M3 15h18"
            else -> null
        }

    // the older iOS look of the bottom bar
    const val HOUSE = "24,24,0;S1.8,rr|M4 10.6L12 4l8 6.6V19.3a1.2 1.2 0 0 1-1.2 1.2H14.8v-6H9.2v6H5.2A1.2 1.2 0 0 1 4 19.3Z"
    const val HOUSE_FILLED = "24,24,0;F0,rr|M12 2.9L2.9 10.4V19.6A1.4 1.4 0 0 0 4.3 21H9.4V14.6h5.2V21h5.1a1.4 1.4 0 0 0 1.4-1.4V10.4Z"
    const val MAGNIFIER = "24,24,0;S2.2,rr|M10.6 3.6a7 7 0 1 0 0 14a7 7 0 1 0 0-14Z;S2.6,rr|M15.7 15.7L21 21"
    const val NOTE =
        "24,24,0;F0,rr|M3.8 18a3 2.5 0 1 0 6 0a3 2.5 0 1 0 -6 0Z;F0,rr|M14.2 16a3 2.5 0 1 0 6 0a3 2.5 0 1 0 -6 0Z;" +
            "S1.8,rr|M9.8 18V6.6L20.2 4.2V16;S2.8,rr|M9.8 6.6L20.2 4.2"
    const val PERSON = "24,24,0;S1.8,rr|M12 3.4a4 4 0 1 0 0 8a4 4 0 1 0 0-8Z;S1.8,rr|M4 20.4c0-3.9 3.6-6.4 8-6.4s8 2.5 8 6.4"
    const val PERSON_FILLED =
        "24,24,0;F0,rr|M12 2.8a4.3 4.3 0 1 0 0 8.6a4.3 4.3 0 1 0 0-8.6Z;" +
            "F0,rr|M3.4 20.3c0-4.3 3.9-7.1 8.6-7.1s8.6 2.8 8.6 7.1c0 .7-.5 1.2-1.2 1.2H4.6c-.7 0-1.2-.5-1.2-1.2Z"

    // the iOS-style bottom bar as on the old Auralys: house with eaves and a door (filled body under the roof when
    // selected), a lighter magnifier, beamed eighth notes (outlined, filled when selected) and a filled person
    const val TAB_HOUSE = "24,24,0;S1.45,rr|M2.7 12.6L12 3.3L21.3 12.6;S1.45,rr|M4.45 10.9V19.4a1.6 1.6 0 0 0 1.6 1.6H17.95a1.6 1.6 0 0 0 1.6-1.6V10.9;" +
        "S1.45,rr|M9.65 21V16.5a1.3 1.3 0 0 1 1.3-1.3h2.1a1.3 1.3 0 0 1 1.3 1.3V21"
    const val TAB_HOUSE_FILLED = "24,24,0;S1.6,rr|M2.7 12.9L12 3.7L21.3 12.9;" +
        "F0,rr|M12 6.0L20.25 14.25V20.4a1.6 1.6 0 0 1-1.6 1.6H14.3V17.6a1.2 1.2 0 0 0-1.2-1.2h-2.2a1.2 1.2 0 0 0-1.2 1.2V22H5.35a1.6 1.6 0 0 1-1.6-1.6V14.25Z"
    const val TAB_MAGNIFIER = "24,24,0;S1.6,rr|M10.35 3.4a6.75 6.75 0 1 0 0 13.5a6.75 6.75 0 1 0 0-13.5Z;S2.2,rr|M15.1 14.9L19.9 19.9"
    const val TAB_NOTES = "24,24,0;S1.4,rr|M3.62 20.63A2.9 2.0 -25 1 0 8.88 18.17A2.9 2.0 -25 1 0 3.62 20.63Z;" +
        "S1.4,rr|M14.22 17.93A2.9 2.0 -25 1 0 19.48 15.47A2.9 2.0 -25 1 0 14.22 17.93Z;" +
        "S1.4,rr|M8.85 18.6V5.1L19.5 1.95V15.9;S1.4,rr|M8.85 8.4L19.5 5.25"
    const val TAB_NOTES_FILLED = "24,24,0;F0,rr|M2.94 20.82A3.6 2.7 -25 1 0 9.46 17.78A3.6 2.7 -25 1 0 2.94 20.82Z;" +
        "F0,rr|M13.54 18.12A3.6 2.7 -25 1 0 20.06 15.08A3.6 2.7 -25 1 0 13.54 18.12Z;" +
        "S1.6,rr|M8.85 18.6V5.6;S1.6,rr|M19.55 15.9V2.3;F0,rr|M8.05 5.0L18.95 1.65a1.05 1.05 0 0 1 1.4 1.0V7.2L8.05 9.6Z"
    const val TAB_PERSON = "24,24,0;F0,rr|M12 1.1a4.7 4.7 0 1 0 0 9.4a4.7 4.7 0 1 0 0-9.4Z;" +
        "F0,rr|M3.5 20.3C3.5 15.6 7.3 12.0 12 12.0S20.5 15.6 20.5 20.3C20.5 21.5 16.8 22.5 12 22.5S3.5 21.5 3.5 20.3Z"

    // the Garis bottom bar: the selected house filled (no door), the library as three upright lines and a leaning one
    const val LINE_HOUSE_FILLED =
        "24,24,0;B1.75,rr|M3 10a2 2 0 0 1 .709-1.528l7-6a2 2 0 0 1 2.582 0l7 6A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
    const val LINE_LIBRARY = "24,24,0;S1.75,rr|M16 6l4 14;S1.75,rr|M12 6v14;S1.75,rr|M8 8v12;S1.75,rr|M4 4v16"

    /** The bottom bar in the Bulat weight: a 2.4 frame with a 2.4 bar across its lower part. */
    const val NAV_BAR_ROUND = "24,24,0;S2.4,rr|M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z;S2.4,|M4 15.1h16"
}

/** Icons built in code from [OwnData]. */
internal object OwnIcons {
    /**
     * Next / previous of the iOS style as the old app drew them (measured on screen): two equal triangles side by side,
     * 10.6 x 13.9 units each, the second starting where the first ends, nearly sharp corners (a 1 unit round pen).
     */
    val Forward: ImageVector by lazy {
        IconFamily.parse("forward", "24,24,0;B1,rr|M1.9 5.96L11.09 12L1.9 18.04Z;B1,rr|M12.5 5.96L21.69 12L12.5 18.04Z", null)
    }
    val Backward: ImageVector by lazy {
        IconFamily.parse("backward", "24,24,0;B1,rr|M22.1 5.96L12.91 12L22.1 18.04Z;B1,rr|M11.5 5.96L2.31 12L11.5 18.04Z", null)
    }
}
