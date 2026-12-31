package dev.seal.web

import dev.seal.domain.BoardItem
import dev.seal.domain.Track
import dev.seal.store.BoardStore
import dev.seal.store.TrackStore
import org.springframework.stereotype.Component

/** What there is to choose from when putting a project together. */
@Component
class Shelves(
    private val tracks: TrackStore,
    private val board: BoardStore,
) {
    /** Tracks that are on no project, last saved first. */
    fun vault(): List<Track> = tracks.all().filter { it.projectId == null && !it.locked }

    /** What is pinned to a project or to one of its tracks. */
    fun pinned(view: ProjectView): List<BoardItem> {
        val members = view.tracks.map { it.track.id }.toSet()
        return board.all().filter { it.projectId == view.project.id || it.trackId in members }
    }

    /** Images marked as a cover that aren't the project's cover yet. */
    fun covers(view: ProjectView): List<BoardItem> = pinned(view).filter { it.cover && it.id != view.project.coverItemId }
}
