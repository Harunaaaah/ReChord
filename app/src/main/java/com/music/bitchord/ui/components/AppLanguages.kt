package com.music.bitchord.ui.components

import com.music.bitchord.R
import com.music.bitchord.data.LocaleTags

/** Language tag paired with its display-name string.
 *
 * Tags carry a region (`zh-CN` / `zh-TW`, not bare `zh-Hans` / `zh-Hant`):
 * Android Views understand script qualifiers (`values-b+zh+Hant`) but the
 * shared Compose resources only match language + region, so a region-less
 * script tag shows Traditional in Settings and Simplified on the player.
 * [LocaleTags.normalizeAppTag] maps both forms to the same script downstream.
 */
data class AppLanguage(val tag: String, val nameRes: Int)

val SUPPORTED_LANGUAGES = listOf(
    AppLanguage("en", R.string.english),
    AppLanguage("es", R.string.spanish),
    AppLanguage("fr", R.string.french),
    AppLanguage("de", R.string.german),
    AppLanguage("pl", R.string.polish),
    AppLanguage("pt", R.string.portuguese),
    AppLanguage("id", R.string.indonesian),
    AppLanguage("hi", R.string.hindi),
    AppLanguage("ja", R.string.japanese),
    AppLanguage("ru", R.string.russian),
    AppLanguage("zh-CN", R.string.chinese_simplified),
    AppLanguage("zh-TW", R.string.chinese_traditional),
    AppLanguage("he", R.string.hebrew),
    AppLanguage("it", R.string.italian),
    AppLanguage("tr", R.string.turkish),
    AppLanguage("th", R.string.thai),
    AppLanguage("vi", R.string.vietnamese),
    AppLanguage("ko", R.string.korean),
)

fun languageDisplayNameRes(languageTag: String): Int {
    val norm = LocaleTags.normalizeAppTag(languageTag)
    return SUPPORTED_LANGUAGES.firstOrNull {
        LocaleTags.normalizeAppTag(it.tag) == norm
    }?.nameRes ?: R.string.english
}
