/*
 * YumaPlayer (2026) | Modified work by GeorgieWu
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.constants

import re.muwmix.yuma.innertube.models.YouTubeLocale
import java.util.Locale

internal fun String.toYouTubeRequestCountry(systemCountry: String = Locale.getDefault().country): String =
    if (this == SYSTEM_DEFAULT) {
        systemCountry.takeIf { it in CountryCodeToName } ?: YouTubeLocale.DEFAULT_COUNTRY
    } else {
        this
    }
