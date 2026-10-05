package com.wenking.samoyedmusic.core.remote

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouRemoteProvenanceTest {
    @Test
    fun knownStandard_exposesExactBackend() {
        val provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD)

        assertEquals(KugouBackend.STANDARD, provenance.backendOrNull)
    }

    @Test
    fun knownLite_exposesExactBackend() {
        val provenance = KugouBackendProvenance.Known(KugouBackend.LITE)

        assertEquals(KugouBackend.LITE, provenance.backendOrNull)
    }

    @Test
    fun unknownLegacy_exposesNoExecutableBackend() {
        assertNull(KugouBackendProvenance.UnknownLegacy.backendOrNull)
    }

    @Test
    fun provenanceVariantsRemainDistinct() {
        val standard = KugouBackendProvenance.Known(KugouBackend.STANDARD)
        val lite = KugouBackendProvenance.Known(KugouBackend.LITE)
        val unknown = KugouBackendProvenance.UnknownLegacy

        assertNotEquals(standard, lite)
        assertNotEquals(unknown, standard)
        assertNotEquals(unknown, lite)
    }

    @Test
    fun nativeIdentityRoleDistinguishesSameRawValue() {
        val mixSong = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "123")
        val albumAudio = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "123")
        val provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD)

        assertNotEquals(mixSong, albumAudio)
        assertNotEquals(
            KugouRemoteBinding(provenance, mixSong),
            KugouRemoteBinding(provenance, albumAudio),
        )
    }

    @Test
    fun bindingEqualityIncludesBackendProvenance() {
        val identity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "123")
        val standard = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.STANDARD), identity)
        val lite = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.LITE), identity)

        assertNotEquals(standard, lite)
    }

    @Test
    fun unknownLegacyBindingNeverEqualsKnownBinding() {
        val identity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "123")
        val unknown = KugouRemoteBinding(KugouBackendProvenance.UnknownLegacy, identity)
        val standard = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.STANDARD), identity)

        assertNotEquals(unknown, standard)
    }

    @Test
    fun sameExplicitFieldsProduceEqualBinding() {
        val first = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "456"),
        )
        val second = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "456"),
        )

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
    }

    @Test
    fun roleSetCoversCurrentProviderIdentityDomainsWithoutConflation() {
        assertEquals(
            setOf(
                KugouNativeIdentityRole.MIX_SONG_ID,
                KugouNativeIdentityRole.SONG_ID,
                KugouNativeIdentityRole.ALBUM_ID,
                KugouNativeIdentityRole.ALBUM_AUDIO_ID,
                KugouNativeIdentityRole.AUDIO_ID,
                KugouNativeIdentityRole.TRACK_ID,
                KugouNativeIdentityRole.ARTIST_ID,
                KugouNativeIdentityRole.VIDEO_ID,
                KugouNativeIdentityRole.PLAYLIST_ID,
                KugouNativeIdentityRole.FILE_ID,
                KugouNativeIdentityRole.HASH,
            ),
            KugouNativeIdentityRole.entries.toSet(),
        )
    }

    @Test
    fun nativeIdentityRejectsBlankProviderValue() {
        val result = runCatching {
            KugouNativeIdentity(KugouNativeIdentityRole.SONG_ID, "   ")
        }

        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun bindingRequiresExplicitProvenanceAndHasNoDefaultBackendConstructor() {
        val constructors = KugouRemoteBinding::class.java.declaredConstructors

        assertEquals(1, constructors.size)
        assertEquals(
            listOf(KugouBackendProvenance::class.java, KugouNativeIdentity::class.java),
            constructors.single().parameterTypes.toList(),
        )
        assertFalse(constructors.single().parameterTypes.contains(KugouBackend::class.java))
    }

    @Test
    fun provenanceAndBindingCarriersExposeNoMutableInstanceFields() {
        listOf(
            KugouBackendProvenance.Known::class.java,
            KugouNativeIdentity::class.java,
            KugouRemoteBinding::class.java,
        ).forEach { type ->
            val mutableFields = type.declaredFields.filter { field ->
                !Modifier.isStatic(field.modifiers) && !Modifier.isFinal(field.modifiers)
            }
            assertTrue("${type.simpleName} contains mutable instance fields: $mutableFields", mutableFields.isEmpty())
        }
    }
}
