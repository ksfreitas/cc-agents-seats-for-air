package br.com.ksfreitas.ccagentsseatsforair.bridge.i18n

import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.text.MessageFormat
import java.util.Locale
import java.util.PropertyResourceBundle
import java.util.ResourceBundle

/**
 * Localized bridge messages, loaded from `i18n/bridge*.properties` as UTF-8.
 *
 * Values are [MessageFormat] patterns. A locale without its own bundle falls back to
 * the English base bundle, never to the JVM default locale.
 *
 * @param localeTag a BCP 47 tag such as `pt-BR`; blank means English.
 */
class BridgeMessages(localeTag: String) {

    /** The locale parsed from [localeTag]; blank means [Locale.ENGLISH]. */
    val locale: Locale =
        if (localeTag.isBlank()) Locale.ENGLISH else Locale.forLanguageTag(localeTag)

    private val bundle: ResourceBundle =
        ResourceBundle.getBundle(BASE_NAME, lookupLocale(locale), UTF8_CONTROL)

    /**
     * Formats the message for [key] with [MessageFormat] in [locale].
     * An unknown key returns the key itself.
     */
    fun get(key: String, vararg args: Any): String {
        if (!bundle.containsKey(key)) return key
        return MessageFormat(bundle.getString(key), locale).format(args)
    }

    private companion object {
        const val BASE_NAME = "i18n.bridge"

        /** Every Portuguese locale (pt, pt-PT, pt-BR, ...) is looked up as pt_BR, the only Portuguese bundle. */
        fun lookupLocale(locale: Locale): Locale =
            if (locale.language == "pt") {
                Locale.forLanguageTag("pt-BR")
            } else {
                locale
            }

        /** Reads .properties bundles as UTF-8 and turns off the JVM-default-locale fallback. */
        val UTF8_CONTROL: ResourceBundle.Control = object : ResourceBundle.Control() {
            override fun newBundle(
                baseName: String,
                locale: Locale,
                format: String,
                loader: ClassLoader,
                reload: Boolean
            ): ResourceBundle? {
                if (format != "java.properties") {
                    return super.newBundle(baseName, locale, format, loader, reload)
                }
                val resourceName = toResourceName(toBundleName(baseName, locale), "properties")
                return loader.getResourceAsStream(resourceName)?.use { stream ->
                    PropertyResourceBundle(InputStreamReader(stream, StandardCharsets.UTF_8))
                }
            }

            override fun getFallbackLocale(baseName: String, locale: Locale): Locale? = null
        }
    }
}
