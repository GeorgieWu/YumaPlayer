package re.muwmix.yuma.utils

import re.muwmix.yuma.constants.LanguageCodeToName
import re.muwmix.yuma.innertube.models.YouTubeLocale
import re.muwmix.yuma.innertube.models.YouTubeMusicRegion
import java.util.Locale

internal fun youTubeContentLocale(country: String?, language: String?, system: Locale = Locale.getDefault()) =
    YouTubeLocale(
        gl = YouTubeMusicRegion.resolve(country, system),
        hl = language?.takeIf { it in LanguageCodeToName }
            ?: system.language.takeIf { it in LanguageCodeToName }
            ?: system.toLanguageTag().replace("-Hant", "").takeIf { it in LanguageCodeToName }
            ?: "en",
    )
