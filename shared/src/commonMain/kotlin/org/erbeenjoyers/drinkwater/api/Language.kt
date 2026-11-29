package org.erbeenjoyers.drinkwater.api

/**
 * The languages DrinkWater speaks. The apps pick theirs from the device and send it as `Accept-Language` and with
 * device registrations, so that the server's error messages and push notifications match the rest of the app.
 */
enum class Language(val tag: String) {
    English("en"),
    Swedish("sv"),
    ;

    companion object {
        /** The language of a tag like `sv`, `sv-SE` or `en-US`; English for anything else. */
        fun of(tag: String?): Language {
            val primary = tag.orEmpty().trim().substringBefore('-').substringBefore('_').lowercase()
            return entries.firstOrNull { it.tag == primary } ?: English
        }

        /** The first language of an `Accept-Language` header that DrinkWater speaks, in the order given; else English. */
        fun fromAcceptLanguage(header: String?): Language {
            val wanted = header.orEmpty().split(',')
                .map { part -> part.substringBefore(';').trim().substringBefore('-').lowercase() }
            return wanted.firstNotNullOfOrNull { primary -> entries.firstOrNull { it.tag == primary } } ?: English
        }
    }
}

/**
 * How to write a drink's [name] in a sentence. The server's own drink was added as "Vatten" and is "water" in English;
 * drinks someone added themselves keep their name.
 */
fun drinkName(name: String, language: Language): String =
    if (name.equals("Vatten", ignoreCase = true) || name.equals("Water", ignoreCase = true)) {
        when (language) {
            Language.English -> "water"
            Language.Swedish -> "vatten"
        }
    } else {
        name
    }
