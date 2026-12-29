package dev.seal.domain

import kotlin.math.roundToInt

/** The stages of a track and what finishing each one adds to its percentage. */
enum class Stage(
    val label: String,
    private val epWeight: Int,
    private val singleWeight: Int,
) {
    IDEA("Idea", 10, 10),
    BUILD("Build out", 20, 15),
    ARRANGEMENT("Arrangement", 30, 25),
    POLISH("Polish", 10, 10),
    MIX("Mix", 15, 15),
    MASTER("Master", 10, 10),
    ARTWORK("Artwork", 0, 10),
    ;

    fun weight(kind: ProjectKind): Int = if (kind == ProjectKind.EP) epWeight else singleWeight

    companion object {
        /** An EP shares one cover, so artwork is a step of the EP and not of its tracks. */
        fun of(kind: ProjectKind): List<Stage> = entries.filter { it.weight(kind) > 0 }
    }
}

object Progress {
    val DEFAULT_SECTIONS = listOf("Intro", "Drop 1", "Break", "Drop 2", "Outro")
    private const val FULL = 100
    private const val TRACKS_SHARE = 0.85
    private const val STEP = 5

    /** The last 5% of a track is closing it, so nothing reaches 100% while it can still be changed. */
    fun ofTrack(
        track: Track,
        kind: ProjectKind,
    ): Int = if (track.locked) FULL else Stage.of(kind).sumOf { earned(it, track, kind) }.roundToInt()

    private fun earned(
        stage: Stage,
        track: Track,
        kind: ProjectKind,
    ): Double = stage.weight(kind) * share(stage, track)

    /** How much of [stage] is done, from 0 to 1: the arrangement counts its sections when it has any. */
    private fun share(
        stage: Stage,
        track: Track,
    ): Double =
        when {
            stage == Stage.ARRANGEMENT && track.sections.isNotEmpty() -> {
                track.sections.count { it.done }.toDouble() / track.sections.size
            }

            stage in track.stages -> {
                1.0
            }

            else -> {
                0.0
            }
        }

    fun isDone(
        stage: Stage,
        track: Track,
    ): Boolean = track.locked || share(stage, track) == 1.0

    /** The first stage still open, or null when all that is left is closing the track. */
    fun current(
        track: Track,
        kind: ProjectKind,
    ): Stage? = Stage.of(kind).firstOrNull { !isDone(it, track) }

    /** The kanban column of an open track: its first open stage, or its last one when only closing is left. */
    fun column(
        track: Track,
        kind: ProjectKind,
    ): Stage = current(track, kind) ?: Stage.of(kind).last()

    fun ofProject(
        project: Project,
        tracks: List<Track>,
    ): Int {
        if (project.releasedAt != null) return FULL
        if (tracks.isEmpty()) return 0
        val average = tracks.map { ofTrack(it, project.kind) }.average()
        if (project.kind == ProjectKind.SINGLE) return average.roundToInt()
        val steps = listOf(project.orderDone, project.artworkDone).count { it } * STEP
        return (average * TRACKS_SHARE).roundToInt() + steps
    }
}
