package com.wenking.samoyedmusic.feature.video.download.library

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadAssetInspectorTest {
    @Test
    fun exactMatchingRowWithPositiveMatchingSizeAndReadableDescriptorIsAvailableAndPreservesMime() {
        val completed = completed(container = "mp4", byteSize = 800L)
        val query = FakeExactAssetQuery().apply {
            queryResult = ExactVideoDownloadAssetQueryResult.Found(
                ExactVideoDownloadAssetRow(
                    mediaStoreId = completed.asset.mediaStoreId,
                    byteSize = 800L,
                    mimeType = "video/webm",
                    displayName = "provider-name.webm",
                ),
            )
        }

        val result = ExactVideoDownloadAssetInspector(query).inspect(completed)

        val available = result as VideoDownloadAssetAvailability.Available
        assertEquals("video/webm", available.metadata.mimeType)
        assertEquals(800L, available.metadata.byteSize)
        assertEquals("provider-name.webm", available.metadata.displayName)
        assertEquals(listOf(completed.asset.contentUri), query.queriedUris)
        assertEquals(listOf(completed.asset.contentUri), query.openedUris)
    }

    @Test
    fun exactQueryWithNoRowIsMissingAndNeverSearchesOrOpensAnotherAsset() {
        val completed = completed()
        val query = FakeExactAssetQuery().apply { queryResult = ExactVideoDownloadAssetQueryResult.Missing }

        val result = ExactVideoDownloadAssetInspector(query).inspect(completed)

        assertEquals(VideoDownloadAssetAvailability.Missing, result)
        assertEquals(listOf(completed.asset.contentUri), query.queriedUris)
        assertTrue(query.openedUris.isEmpty())
    }

    @Test
    fun coherentExactRowWhoseReadOnlyOpenFailsIsUnreadable() {
        val completed = completed()
        val query = FakeExactAssetQuery().apply {
            queryResult = found(completed, mimeType = "video/mp4")
            readability = ExactVideoDownloadReadability.Unreadable("descriptor denied")
        }

        val result = ExactVideoDownloadAssetInspector(query).inspect(completed)

        val unreadable = result as VideoDownloadAssetAvailability.Unreadable
        assertEquals(completed.asset.mediaStoreId, unreadable.metadata.mediaStoreId)
        assertEquals("descriptor denied", unreadable.detail)
    }

    @Test
    fun persistedUriCanonicalMismatchReturnedIdMismatchSizeMismatchAndMalformedUriAreInconsistent() {
        val completed = completed(byteSize = 800L)

        val mismatchedUri = completed.copy(
            asset = completed.asset.copy(contentUri = "content://media/external_primary/video/media/99999"),
        )
        val uriQuery = FakeExactAssetQuery().apply { queryResult = found(completed) }
        assertTrue(ExactVideoDownloadAssetInspector(uriQuery).inspect(mismatchedUri) is VideoDownloadAssetAvailability.Inconsistent)
        assertTrue(uriQuery.queriedUris.isEmpty())

        val malformedUri = completed.copy(asset = completed.asset.copy(contentUri = "not-a-media-store-uri"))
        val malformedQuery = FakeExactAssetQuery().apply { queryResult = found(completed) }
        assertTrue(ExactVideoDownloadAssetInspector(malformedQuery).inspect(malformedUri) is VideoDownloadAssetAvailability.Inconsistent)
        assertTrue(malformedQuery.queriedUris.isEmpty())

        val mismatchedVolume = completed.copy(
            asset = completed.asset.copy(volumeName = "external"),
        )
        val volumeQuery = FakeExactAssetQuery().apply { queryResult = found(completed) }
        assertTrue(ExactVideoDownloadAssetInspector(volumeQuery).inspect(mismatchedVolume) is VideoDownloadAssetAvailability.Inconsistent)
        assertTrue(volumeQuery.queriedUris.isEmpty())

        val idQuery = FakeExactAssetQuery().apply {
            queryResult = ExactVideoDownloadAssetQueryResult.Found(
                ExactVideoDownloadAssetRow(
                    mediaStoreId = completed.asset.mediaStoreId + 1L,
                    byteSize = 800L,
                    mimeType = "video/mp4",
                    displayName = "wrong-id.mp4",
                ),
            )
        }
        assertTrue(ExactVideoDownloadAssetInspector(idQuery).inspect(completed) is VideoDownloadAssetAvailability.Inconsistent)
        assertTrue(idQuery.openedUris.isEmpty())

        val sizeQuery = FakeExactAssetQuery().apply {
            queryResult = ExactVideoDownloadAssetQueryResult.Found(
                ExactVideoDownloadAssetRow(
                    mediaStoreId = completed.asset.mediaStoreId,
                    byteSize = 801L,
                    mimeType = "video/mp4",
                    displayName = "wrong-size.mp4",
                ),
            )
        }
        assertTrue(ExactVideoDownloadAssetInspector(sizeQuery).inspect(completed) is VideoDownloadAssetAvailability.Inconsistent)
        assertTrue(sizeQuery.openedUris.isEmpty())
    }

    @Test
    fun unavailableOptionalSizeAndMimeAreNotMissingAndUnknownMimeRemainsUnknown() {
        val completed = completed(container = "webm", byteSize = 800L)
        val query = FakeExactAssetQuery().apply {
            queryResult = ExactVideoDownloadAssetQueryResult.Found(
                ExactVideoDownloadAssetRow(
                    mediaStoreId = completed.asset.mediaStoreId,
                    byteSize = 0L,
                    mimeType = null,
                    displayName = null,
                ),
            )
        }

        val result = ExactVideoDownloadAssetInspector(query).inspect(completed)

        val available = result as VideoDownloadAssetAvailability.Available
        assertNull(available.metadata.byteSize)
        assertNull(available.metadata.mimeType)
        assertEquals(listOf(completed.asset.contentUri), query.openedUris)
    }

    @Test
    fun absentMediaStoreMimeMayDeriveOnlyFromEstablishedDurableContainerMapping() {
        val completed = completed(container = "mp4")
        val query = FakeExactAssetQuery().apply {
            queryResult = found(completed, mimeType = null)
        }

        val result = ExactVideoDownloadAssetInspector(query).inspect(completed)

        assertEquals("video/mp4", (result as VideoDownloadAssetAvailability.Available).metadata.mimeType)
    }

    @Test
    fun queryFailureIsInspectionErrorRatherThanFabricatedMissing() {
        val completed = completed()
        val query = FakeExactAssetQuery().apply {
            queryResult = ExactVideoDownloadAssetQueryResult.Failed("provider unavailable")
        }

        val result = ExactVideoDownloadAssetInspector(query).inspect(completed)

        val error = result as VideoDownloadAssetAvailability.InspectionError
        assertEquals("provider unavailable", error.detail)
        assertTrue(query.openedUris.isEmpty())
    }

    private fun found(
        completed: CompletedVideoDownload,
        mimeType: String? = "video/mp4",
    ) = ExactVideoDownloadAssetQueryResult.Found(
        ExactVideoDownloadAssetRow(
            mediaStoreId = completed.asset.mediaStoreId,
            byteSize = completed.asset.byteSize,
            mimeType = mimeType,
            displayName = "asset.mp4",
        ),
    )

    private fun completed(
        container: String? = "mp4",
        byteSize: Long = 800L,
    ): CompletedVideoDownload {
        val operationId = VideoDownloadOperationId("vdo_asset_inspector_00000001")
        val rendition = VideoRendition(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "asset-video"),
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1280,
            height = 720,
            bitrate = 1_000_000L,
            filesize = byteSize,
            providerHash = "asset-hash",
            containerFamily = container,
        )
        val identity = VideoDownloadIdentity.from(rendition, byteSize)
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation("Asset Video", 120_000L),
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = 42L,
                contentUri = "content://media/external_primary/video/media/42",
                byteSize = byteSize,
            ),
            completedAtEpochMillis = 10L,
        )
    }

    private class FakeExactAssetQuery : ExactVideoDownloadAssetQuery {
        var queryResult: ExactVideoDownloadAssetQueryResult = ExactVideoDownloadAssetQueryResult.Missing
        var readability: ExactVideoDownloadReadability = ExactVideoDownloadReadability.Readable
        val queriedUris = mutableListOf<String>()
        val openedUris = mutableListOf<String>()

        override fun canonicalContentUri(volumeName: String, mediaStoreId: Long): String =
            "content://media/$volumeName/video/media/$mediaStoreId"

        override fun queryExact(contentUri: String): ExactVideoDownloadAssetQueryResult {
            queriedUris += contentUri
            return queryResult
        }

        override fun openReadOnly(contentUri: String): ExactVideoDownloadReadability {
            openedUris += contentUri
            return readability
        }
    }
}
