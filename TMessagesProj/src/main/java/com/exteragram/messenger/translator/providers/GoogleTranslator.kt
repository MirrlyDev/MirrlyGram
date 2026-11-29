package com.exteragram.messenger.translator.providers

import com.exteragram.messenger.translator.core.HttpTranslator

class GoogleTranslator private constructor() : HttpTranslator() {
    companion object {
        private val instance = GoogleTranslator()
        @JvmStatic
        fun getInstance(): GoogleTranslator = instance
    }
}
