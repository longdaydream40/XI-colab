package app.xicolab.studio.ui.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

enum class AppLanguage(val wireKey: String) {
    ZH("zh"),
    EN("en");

    val isEn: Boolean get() = this == EN

    companion object {
        fun fromWireKey(raw: String?): AppLanguage =
            if (raw.equals("en", ignoreCase = true)) EN else ZH
    }
}

val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.ZH }

fun pick(zh: String, en: String, lang: AppLanguage): String = if (lang.isEn) en else zh

@Composable
fun t(zh: String, en: String): String = if (LocalAppLanguage.current.isEn) en else zh
