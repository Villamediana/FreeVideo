package com.villamediana.sound.tube.online

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class SponsorBlockTest {
    @Test
    fun onlyThisVideosSkipStretchesAreKeptInOrder() {
        val body = """
            [
              {"videoID":"otherVideo1","segments":[{"category":"sponsor","segment":[1.0,20.0],"actionType":"skip"}]},
              {"videoID":"dQw4w9WgXcQ","segments":[
                {"category":"selfpromo","segment":[300.5,320.0],"actionType":"skip"},
                {"category":"sponsor","segment":[12.0,45.25],"actionType":"skip"},
                {"category":"sponsor","segment":[50.0,50.4],"actionType":"skip"},
                {"category":"sponsor","segment":[60.0,90.0],"actionType":"mute"}
              ]}
            ]
        """.trimIndent()
        val segments = SponsorBlock(OkHttpClient()).parse(body, "dQw4w9WgXcQ")
        assertEquals(listOf(SponsorBlock.Segment(12_000, 45_250), SponsorBlock.Segment(300_500, 320_000)), segments)
    }
}
