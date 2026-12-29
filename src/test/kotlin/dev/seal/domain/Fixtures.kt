package dev.seal.domain

import java.time.LocalDate
import java.time.LocalDateTime

val NOON: LocalDateTime = LocalDateTime.parse("2027-01-06T12:00:00")

fun track(
    id: Long = 1,
    stages: Set<Stage> = emptySet(),
    sections: List<Boolean> = emptyList(),
) = Track(
    id = id,
    name = "Track $id",
    alias = null,
    projectId = 1,
    position = 1,
    focusedAt = null,
    lockedAt = null,
    lastSavedAt = null,
    stages = stages,
    sections = sections.mapIndexed { index, done -> Section(index.toLong(), "Part $index", done) },
)

fun project(kind: ProjectKind = ProjectKind.EP) =
    Project(1, "Record", kind, null, LocalDate.parse("2027-01-01"), LocalDate.parse("2027-04-01"), false, false, null, false, null)
