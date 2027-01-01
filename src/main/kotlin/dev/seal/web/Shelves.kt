package dev.seal.web

import dev.seal.domain.Track
import dev.seal.store.TrackStore
import org.springframework.stereotype.Component

/** What there is to choose from when putting a project together. */
@Component
class Shelves(
    private val tracks: TrackStore,
) {
    /** Tracks that are on no project, last saved first. */
    fun vault(): List<Track> = tracks.all().filter { it.projectId == null && !it.locked }
}
