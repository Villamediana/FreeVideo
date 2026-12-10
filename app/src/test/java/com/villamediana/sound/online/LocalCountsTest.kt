package com.villamediana.sound.online

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalCountsTest {
    @Test
    fun countsGetNewPipesLetters() {
        assertEquals("""{"content":"132M de visualizações"}""", LocalCounts.fix("""{"content":"132 mi de visualizações"}"""))
        assertEquals("""{"content":"1,2K visualizações"}""", LocalCounts.fix("""{"content":"1,2 mil visualizações"}"""))
        assertEquals("""{"content":"3,4B de visualizações"}""", LocalCounts.fix("""{"content":"3,4 bi de visualizações"}"""))
        assertEquals("""{"t":"12M de visualizaciones"}""", LocalCounts.fix("""{"t":"12 M de visualizaciones"}"""))
        assertEquals("""{"t":"1,5B de visualizaciones"}""", LocalCounts.fix("""{"t":"1,5 mil M de visualizaciones"}"""))
        assertEquals("""{"t":"312M de inscritos"}""", LocalCounts.fix("{\"t\":\"312 mi de inscritos\"}"))
        assertEquals("""{"t":"5,1K assistindo"}""", LocalCounts.fix("""{"t":"5,1 mil assistindo"}"""))
        // A like count alone.
        assertEquals("""{"likes":"1,2K"}""", LocalCounts.fix("""{"likes":"1,2 mil"}"""))
    }

    @Test
    fun titlesAndFullNumbersStayAsTheyAre() {
        val titles = """{"title":"Ganhe 1 mil reais hoje","t2":"Gastei 10 mil em 24 horas","v":"1.234.567 visualizações","d":"há 2 dias"}"""
        assertEquals(titles, LocalCounts.fix(titles))
    }
}
