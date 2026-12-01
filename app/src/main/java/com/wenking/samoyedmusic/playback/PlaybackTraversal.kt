package com.wenking.samoyedmusic.playback

fun interface ShuffleOrderGenerator {
    fun generate(occurrenceIds: List<PlaybackQueueEntryId>): List<PlaybackQueueEntryId>
}

object RandomShuffleOrderGenerator : ShuffleOrderGenerator {
    override fun generate(occurrenceIds: List<PlaybackQueueEntryId>): List<PlaybackQueueEntryId> {
        if (occurrenceIds.size <= 1) return occurrenceIds.toList()
        val shuffled = occurrenceIds.shuffled()
        return if (shuffled == occurrenceIds) shuffled.drop(1) + shuffled.first() else shuffled
    }
}

enum class PlaybackTraversalCommand { AutomaticCompletion, ExplicitNext, ExplicitPrevious }

sealed interface PlaybackTraversalDecision {
    data class Play(val occurrenceId: PlaybackQueueEntryId) : PlaybackTraversalDecision
    data object End : PlaybackTraversalDecision
}

data class PlaybackTraversalSession(val shuffleOrder: List<PlaybackQueueEntryId>) {
    fun decide(
        command: PlaybackTraversalCommand,
        mode: PlaybackMode,
        entries: List<PlaybackQueueEntry>,
        currentOccurrenceId: PlaybackQueueEntryId?,
        wrapManual: Boolean = true,
    ): PlaybackTraversalDecision {
        if (currentOccurrenceId == null || entries.none { it.occurrenceId == currentOccurrenceId }) {
            return PlaybackTraversalDecision.End
        }
        if (command == PlaybackTraversalCommand.AutomaticCompletion && mode == PlaybackMode.SingleRepeat) {
            return PlaybackTraversalDecision.Play(currentOccurrenceId)
        }
        val order = if (mode == PlaybackMode.Shuffle) {
            shuffleOrder.filter { id -> entries.any { it.occurrenceId == id } }
        } else {
            entries.map(PlaybackQueueEntry::occurrenceId)
        }
        val cursor = order.indexOf(currentOccurrenceId)
        if (cursor < 0) return PlaybackTraversalDecision.End
        val target = when (command) {
            PlaybackTraversalCommand.ExplicitPrevious ->
                order.getOrNull(cursor - 1) ?: order.lastOrNull().takeIf { wrapManual }
            PlaybackTraversalCommand.ExplicitNext ->
                order.getOrNull(cursor + 1) ?: order.firstOrNull().takeIf { wrapManual }
            PlaybackTraversalCommand.AutomaticCompletion -> order.getOrNull(cursor + 1)
        }
        return target?.let(PlaybackTraversalDecision::Play) ?: PlaybackTraversalDecision.End
    }

    fun remove(occurrenceId: PlaybackQueueEntryId) = copy(shuffleOrder = shuffleOrder - occurrenceId)

    fun enqueueNext(currentOccurrenceId: PlaybackQueueEntryId?, additions: List<PlaybackQueueEntryId>): PlaybackTraversalSession {
        if (additions.isEmpty()) return this
        val cursor = shuffleOrder.indexOf(currentOccurrenceId)
        val insertAt = if (cursor >= 0) cursor + 1 else shuffleOrder.size
        return copy(shuffleOrder = shuffleOrder.toMutableList().apply { addAll(insertAt, additions) })
    }

    companion object {
        fun create(
            entries: List<PlaybackQueueEntry>,
            startOccurrenceId: PlaybackQueueEntryId?,
            generator: ShuffleOrderGenerator,
        ): PlaybackTraversalSession {
            val ids = entries.map(PlaybackQueueEntry::occurrenceId)
            val generated = generator.generate(ids)
            require(generated.size == ids.size && generated.toSet().size == ids.size && generated.toSet() == ids.toSet()) {
                "Shuffle generator must return every occurrence exactly once"
            }
            val start = generated.indexOf(startOccurrenceId)
            val rotated = if (start > 0) generated.drop(start) + generated.take(start) else generated
            return PlaybackTraversalSession(rotated)
        }

        val Empty = PlaybackTraversalSession(emptyList())
    }
}
