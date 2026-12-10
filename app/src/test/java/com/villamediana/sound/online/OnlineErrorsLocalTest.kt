package com.villamediana.sound.online

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException

/** YouTube's refusals in Portuguese / Spanish (FreeVideo asks YouTube in the app's language). */
class OnlineErrorsLocalTest {
    private fun kind(msg: String) = OnlineErrors.kindOf(ContentNotAvailableException(msg))

    @Test
    fun refusalsInTheAppsLanguageAreToldApart() {
        assertEquals(OnlineException.Kind.RATE_LIMITED, kind("Got error LOGIN_REQUIRED: \"Faça login para confirmar que você não é um bot\""))
        assertEquals(OnlineException.Kind.RATE_LIMITED, kind("Got error LOGIN_REQUIRED: \"Inicia sesión para confirmar que no eres un bot\""))
        assertEquals(OnlineException.Kind.AGE_RESTRICTED, kind("Got error LOGIN_REQUIRED: \"Faça login para confirmar sua idade\""))
        assertEquals(OnlineException.Kind.NOT_FOUND, kind("Got error: \"Este vídeo não existe.\""))
        assertEquals(OnlineException.Kind.UNAVAILABLE, kind("Got error: \"Vídeo indisponível\""))
    }
}
