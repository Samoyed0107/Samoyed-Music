package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import java.util.Locale

/** A visible download choice bound to one concrete provider rendition. */
data class ExactRenditionOption(
    val label: String,
    val rendition: VideoRendition,
    val enabled: Boolean = true,
    val disabledReason: String? = null,
)

/**
 * Produces exact, currently supported video-download choices for one canonical Video.
 *
 * Candidates must belong to [videoRef], be AVC/H264, have a nonblank provider hash, and have
 * positive dimensions. Provider hashes use the durable identity's trim + Locale.ROOT lowercase
 * semantics and are reconciled before exact-dimension grouping; materially conflicting semantic
 * hash records fail closed. One candidate is then selected for each exact (width, height) pair using
 * positive bitrate descending, positive declared filesize descending, provider tier ascending
 * lexical order, then canonical provider-hash lexical order. Options are emitted in
 * height-descending, then width-descending order, independently of input ordering.
 */
object VideoDownloadRenditionOptions {
    fun project(
        videoRef: RemoteCatalogRef,
        renditions: Iterable<VideoRendition>,
    ): List<ExactRenditionOption> {
        val candidates = renditions.mapNotNull { rendition ->
            if (
                rendition.videoRef != videoRef ||
                rendition.codecFamily !in ACCEPTED_VIDEO_CODECS ||
                rendition.providerHash.isNullOrBlank()
            ) {
                return@mapNotNull null
            }

            val width = rendition.width?.takeIf { it > 0 } ?: return@mapNotNull null
            val height = rendition.height?.takeIf { it > 0 } ?: return@mapNotNull null
            Candidate(rendition, RenditionDimensions(width, height))
        }

        val canonicalHashCandidates = candidates
            .groupBy { candidate -> requireNotNull(candidate.rendition.providerHash).normalizedProviderHash() }
            .values
            .mapNotNull(::reconcileProviderHash)

        val selected = canonicalHashCandidates
            .groupBy(Candidate::dimensions)
            .values
            .map { sameDimensions -> sameDimensions.minWith(DIMENSION_REPRESENTATIVE_ORDER) }
            .sortedWith(
                compareByDescending<Candidate> { it.dimensions.height }
                    .thenByDescending { it.dimensions.width },
            )

        val dimensionsAtEachHeight = selected.groupingBy { it.dimensions.height }.eachCount()
        return selected.map { candidate ->
            ExactRenditionOption(
                label = candidate.label(dimensionsAtEachHeight.getValue(candidate.dimensions.height)),
                rendition = candidate.rendition,
            )
        }
    }

    private fun Candidate.label(dimensionsAtThisHeight: Int): String =
        if (dimensionsAtThisHeight == 1) {
            "${dimensions.height}p"
        } else {
            "${dimensions.width}×${dimensions.height}"
        }

    private data class Candidate(
        val rendition: VideoRendition,
        val dimensions: RenditionDimensions,
    )

    private data class RenditionDimensions(
        val width: Int,
        val height: Int,
    )

    /**
     * One normalized provider hash is one semantic provider source identity. Conflicting exact
     * dimensions or conflicting non-null container semantics would make that semantic identity name
     * materially different exact renditions, so the whole hash group is unsupported. Evidence-only
     * aliases are canonicalized to one exact existing rendition deterministically.
     *
     * HASH_RECONCILIATION_ORDER is total over every output-relevant field that can still differ
     * after the compatibility checks. Comparator equality therefore implies equal VideoRendition
     * values; encounter order cannot select a different exact output value.
     */
    private fun reconcileProviderHash(sameHash: List<Candidate>): Candidate? {
        if (sameHash.map(Candidate::dimensions).distinct().size != 1) return null

        val declaredContainers = sameHash
            .mapNotNull { it.rendition.containerFamily?.normalizedContainerFamily() }
            .distinct()
        if (declaredContainers.size > 1) return null

        return sameHash.minWith(HASH_RECONCILIATION_ORDER)
    }

    private fun Long?.positiveOrZero(): Long = if (this != null && this > 0L) this else 0L

    private fun String.normalizedProviderHash(): String = trim().lowercase(Locale.ROOT)

    private fun String.normalizedContainerFamily(): String = trim().lowercase(Locale.ROOT)

    /**
     * Semantic evidence is ranked first. The trailing raw-value keys are structural only: they make
     * nullable zero evidence and provider/container aliases canonical without claiming that one raw
     * spelling or null-presence state is a better provider rendition.
     */
    private val HASH_RECONCILIATION_ORDER =
        compareByDescending<Candidate> { it.rendition.bitrate.positiveOrZero() }
            .thenByDescending { it.rendition.filesize.positiveOrZero() }
            .thenBy { it.rendition.providerTier.orEmpty() }
            .thenByDescending { it.rendition.containerFamily != null }
            .thenBy { it.rendition.bitrate == null }
            .thenBy { it.rendition.bitrate ?: 0L }
            .thenBy { it.rendition.filesize == null }
            .thenBy { it.rendition.filesize ?: 0L }
            .thenBy { requireNotNull(it.rendition.providerHash) }
            .thenBy { it.rendition.containerFamily.orEmpty() }

    private val DIMENSION_REPRESENTATIVE_ORDER =
        compareByDescending<Candidate> { it.rendition.bitrate.positiveOrZero() }
            .thenByDescending { it.rendition.filesize.positiveOrZero() }
            .thenBy { it.rendition.codecFamily != AVC_H264 }
            .thenBy { it.rendition.providerTier.orEmpty() }
            .thenBy { requireNotNull(it.rendition.providerHash).normalizedProviderHash() }
            .thenBy { it.rendition.providerHash.orEmpty() }

    private const val AVC_H264 = "AVC_H264"
    private const val HEVC_H265 = "HEVC_H265"
    private val ACCEPTED_VIDEO_CODECS = setOf(AVC_H264, HEVC_H265)
}
