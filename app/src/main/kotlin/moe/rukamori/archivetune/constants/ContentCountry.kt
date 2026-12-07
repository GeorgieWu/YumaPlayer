/*
 * YumaPlayer (2026) | Modified work by GeorgieWu
 * GPL-3.0 License | Contributors: see git history
 */

package moe.rukamori.archivetune.constants

import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import java.util.Locale

internal fun String.toYouTubeRequestCountry(systemCountry: String = Locale.getDefault().country): String =
    if (this == SYSTEM_DEFAULT) {
        systemCountry.takeIf { it in CountryCodeToName } ?: YouTubeLocale.DEFAULT_COUNTRY
    } else {
        this
    }
