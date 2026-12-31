package re.muwmix.yuma.utils

import re.muwmix.yuma.constants.LanguageCodeToName
import re.muwmix.yuma.innertube.models.YouTubeLocale
import re.muwmix.yuma.innertube.models.YouTubeMusicRegion
import java.util.Locale

private fun normalizeLanguage(code: String): String = when (code) {
    "in" -> "id"
    "iw" -> "he"
    "ji" -> "yi"
    else -> code
}

internal fun youTubeContentLocale(country: String?, language: String?, system: Locale = Locale.getDefault()): YouTubeLocale {
    val tag = system.toLanguageTag().replace("-Hant", "")
    return YouTubeLocale(
        gl = YouTubeMusicRegion.resolve(country, system),
        hl = language?.let(::normalizeLanguage)?.takeIf { it in LanguageCodeToName }
            ?: normalizeLanguage(system.language).takeIf { it in LanguageCodeToName }
            ?: tag.takeIf { it in LanguageCodeToName }
            ?: normalizeLanguage(tag.substringBefore('-')).takeIf { it in LanguageCodeToName }
            ?: "en",
    )
}
