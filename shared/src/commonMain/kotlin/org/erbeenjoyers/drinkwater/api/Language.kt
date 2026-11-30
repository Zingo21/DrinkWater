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
 * How to write a drink's [name] in a sentence, e.g. "I drank 250 ml coffee". The server's own drinks have Swedish names
 * (DatabaseFactory), translated here; drinks someone added themselves keep their name.
 */
fun drinkName(name: String, language: Language): String {
    val known = KNOWN_DRINKS.firstOrNull { (english, swedish) -> name.equals(english, ignoreCase = true) || name.equals(swedish, ignoreCase = true) }
        ?: return name
    return when (language) {
        Language.English -> known.first
        Language.Swedish -> known.second
    }
}

/** [drinkName] on its own, for a list of drinks to choose from: "Coffee", "Kaffe". */
fun drinkLabel(name: String, language: Language): String = drinkName(name, language).replaceFirstChar { it.uppercase() }

/** English and Swedish, as they read in a sentence. */
private val KNOWN_DRINKS = listOf(
    "water" to "vatten",
    "sparkling water" to "kolsyrat vatten",
    "coffee" to "kaffe",
    "tea" to "te",
    "milk" to "mjölk",
    "juice" to "juice",
    "soda" to "läsk",
)
