package com.wenking.samoyedmusic.feature.profile

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileBackgroundSourceTest {
    @Test
    fun acceptsOnlyResolvableNetworkRepresentationsAndPreservesSignedUrls() {
        val signed = "https://image.example.com/crop.jpg?expires=123&sign=AbCd%2F%3D"
        assertEquals(signed, resolveProfileBackgroundImageSource("  $signed  ").url)
        assertEquals(ProfileBackgroundUrlKind.AbsoluteHttps, resolveProfileBackgroundImageSource(signed).kind)
        assertEquals(
            "https://image.example.com/background.webp?token=xyz",
            resolveProfileBackgroundImageSource("//image.example.com/background.webp?token=xyz").url,
        )
        assertEquals(
            ProfileBackgroundUrlKind.SchemeRelativeHttps,
            resolveProfileBackgroundImageSource("//image.example.com/background.webp").kind,
        )
        assertEquals(
            ProfileBackgroundUrlKind.AbsoluteHttp,
            resolveProfileBackgroundImageSource("http://image.example.com/background.png").kind,
        )
    }

    @Test
    fun unknownProviderRelativeTemplateAndAnimatedRepresentationsFailClosed() {
        val cases = listOf(
            "background/scene.webp" to ProfileBackgroundUrlKind.RelativeUnsupported,
            "/user/bg.png" to ProfileBackgroundUrlKind.RelativeUnsupported,
            "https://image.example.com/{size}/bg.jpg" to ProfileBackgroundUrlKind.TemplateUnsupported,
            "https://image.example.com/live.gif?token=xyz" to ProfileBackgroundUrlKind.AnimatedGifUnsupported,
            "content://some.provider/private" to ProfileBackgroundUrlKind.Invalid,
            "https:///" to ProfileBackgroundUrlKind.Invalid,
            "" to ProfileBackgroundUrlKind.Absent,
        )
        cases.forEach { (input, expected) ->
            val result = resolveProfileBackgroundImageSource(input)
            assertNull(result.url)
            assertEquals(expected, result.kind)
        }
    }

    @Test
    fun avatarModeReusesNetworkResolutionWithoutBlockingGifOrChangingSignedPath() {
        val url = "//image.example.com/avatar.gif?sig=AA%2Fbc%3D"
        val source = resolveProfileBackgroundImageSource(url, allowAnimatedGif = true)
        assertEquals("https:$url", source.url)
        assertEquals(ProfileBackgroundUrlKind.SchemeRelativeHttps, source.kind)
        assertNull(resolveProfileBackgroundImageSource(url).url)
        val http = resolveProfileBackgroundImageSource("http://image.example.com/avatar.png?sig=AA%2Fbc%3D", allowAnimatedGif = true)
        val transport = chooseProfileBackgroundTransport(http.url) { false }
        assertEquals("https://image.example.com/avatar.png?sig=AA%2Fbc%3D", transport.url)
    }

    @Test
    fun failuresReturnOnlySanitizedReasonClasses() {
        assertEquals(ProfileBackgroundLoadFailure.Network, classifyProfileBackgroundLoadFailure(IOException("secret-url")))
        assertEquals(ProfileBackgroundLoadFailure.Unknown, classifyProfileBackgroundLoadFailure(IllegalStateException("private")))
        assertEquals(ProfileBackgroundLoadFailure.Http, classifyProfileBackgroundLoadFailure(IllegalStateException("wrapper", SimulatedHttpException())))
        assertEquals(ProfileBackgroundLoadFailure.Decode, classifyProfileBackgroundLoadFailure(SimulatedDecodeException()))
    }

    private class SimulatedHttpException : IllegalStateException()
    private class SimulatedDecodeException : IllegalStateException()
}
