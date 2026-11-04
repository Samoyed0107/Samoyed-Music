package com.wenking.samoyedmusic.feature.account.mvcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.feature.search.RoutedSearchVideoResult
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch

/**
 * Test-source-only seam for exercising code that consumes already-issued qualification.
 *
 * Production callers cannot access this helper because it is compiled only in the unit-test
 * source set. Reflection is intentionally confined here so production APIs do not expose
 * caller-injectable Provider/Search authority.
 */
internal object MvCollectTrustedTestFixtures {
    fun fromProviderRelation(
        songRef: RemoteCatalogRef,
        videoRef: RemoteCatalogRef,
    ): MvCollectIdentity? = fromProviderBatch(
        songRef = songRef,
        videoRef = videoRef,
        batch = VideoRelationBatch(
            relationsBySong = mapOf(songRef to listOf(SongVideoRelation(songRef, videoRef))),
            renditionsByVideo = emptyMap(),
        ),
    )

    fun fromProviderBatch(
        songRef: RemoteCatalogRef,
        videoRef: RemoteCatalogRef,
        batch: VideoRelationBatch,
    ): MvCollectIdentity? {
        val provenance = MvCollectProvenance.issueFromProviderBatch(
            issuer = trustedIssuer(),
            songRef = songRef,
            expectedVideoRef = videoRef,
            batch = batch,
        ) ?: return null
        return construct(videoRef, provenance)
    }

    fun fromRoutedSearch(row: RoutedSearchVideoResult): MvCollectIdentity? {
        val provenance = MvCollectProvenance.issueFromRoutedSearch(
            issuer = trustedIssuer(),
            row = row,
        ) ?: return null
        return construct(row.result.video.remoteRef, provenance)
    }

    private fun construct(
        videoRef: RemoteCatalogRef,
        provenance: MvCollectProvenance,
    ): MvCollectIdentity? {
        val id = videoRef.nativeId.toLongOrNull()?.takeIf { it > 0L } ?: return null
        val constructor = MvCollectIdentity::class.java.getDeclaredConstructor(
            RemoteCatalogRef::class.java,
            MvCollectProvenance::class.java,
            Long::class.javaPrimitiveType,
        )
        constructor.isAccessible = true
        return constructor.newInstance(videoRef, provenance, id)
    }

    private fun trustedIssuer(): Any {
        val issuerClass = Class.forName(
            "com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_TRUSTED_ISSUER",
        )
        val field = issuerClass.getDeclaredField("INSTANCE")
        field.isAccessible = true
        return requireNotNull(field.get(null))
    }
}
