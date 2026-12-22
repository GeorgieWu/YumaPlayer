package re.muwmix.yuma.innertube.models

import java.util.Locale

object YouTubeMusicRegion {
    // Music rejects unsupported gl values with HTTP 400 on account_menu and browse.
    // Region codes checked against MetrolistGroup/Metrolist#5228.
    val supported = setOf(
        "AE", "AM", "AR", "AT", "AU", "AZ", "BA", "BD", "BE", "BG", "BH", "BO", "BR", "BY",
        "CA", "CH", "CL", "CO", "CR", "CY", "CZ", "DE", "DK", "DO", "DZ", "EC", "EE", "EG",
        "ES", "FI", "FR", "GB", "GE", "GH", "GR", "GT", "HK", "HN", "HR", "HU", "ID", "IE",
        "IL", "IN", "IQ", "IS", "IT", "JM", "JO", "JP", "KE", "KH", "KR", "KW", "KZ", "LA",
        "LB", "LI", "LK", "LT", "LU", "LV", "LY", "MA", "MD", "ME", "MK", "MT", "MX", "MY",
        "NG", "NI", "NL", "NO", "NP", "NZ", "OM", "PA", "PE", "PG", "PH", "PK", "PL", "PR",
        "PT", "PY", "QA", "RO", "RS", "RU", "SA", "SE", "SG", "SI", "SK", "SN", "SV", "TH",
        "TN", "TR", "TW", "TZ", "UA", "UG", "US", "UY", "VE", "VN", "YE", "ZA", "ZW",
    )

    private val localesByLanguage by lazy {
        Locale.getAvailableLocales().filter { it.country in supported }.groupBy { it.language }
    }

    // Accept legacy preferences without rewriting them or changing the device locale.
    fun selected(country: String?): String? = when (val code = country?.trim()?.uppercase(Locale.ROOT)) {
        "CN", "MO" -> "HK"
        "KP" -> "KR"
        else -> code?.takeIf { it in supported }
    }

    fun resolve(country: String?, system: Locale = Locale.getDefault()): String {
        selected(country)?.let { return it }
        selected(system.country)?.let { return it }
        if (system.language.isEmpty()) return "US"
        val matches = localesByLanguage[system.language].orEmpty()
        val sameScript = matches.filter { it.script == system.script }
        return sameScript.ifEmpty { matches }.minOfOrNull { it.country } ?: "US"
    }
}
