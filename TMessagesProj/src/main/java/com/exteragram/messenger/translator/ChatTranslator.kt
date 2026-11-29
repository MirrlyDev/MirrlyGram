package com.exteragram.messenger.translator

object ChatTranslator {
    @JvmStatic
    fun translate(
        tag: Any,
        texts: List<String>,
        language: String,
        translator: Any? = null,
        callback: (List<String?>, Any?) -> Unit
    ) {
        callback(texts, null)
    }
}
