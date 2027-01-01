package dev.seal.store

import dev.seal.domain.DayPercent
import dev.seal.domain.Project
import dev.seal.domain.ProjectKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate

@Repository
class ProjectStore(
    private val jdbc: JdbcClient,
) {
    private fun project(rs: ResultSet) =
        Project(
            id = rs.getLong("id"),
            name = rs.getString("name"),
            kind = ProjectKind.valueOf(rs.getString("kind")),
            alias = rs.text("alias"),
            startedOn = rs.day("started_on")!!,
            deadline = rs.day("deadline")!!,
            orderDone = rs.getBoolean("order_done"),
            artworkDone = rs.getBoolean("artwork_done"),
            coverId = rs.id("cover_item_id"),
            parked = rs.getBoolean("parked"),
            releasedAt = rs.time("released_at"),
            releasePath = rs.text("release_path"),
        )

    fun all(): List<Project> = jdbc.list("SELECT * FROM projects ORDER BY id DESC", row = ::project)

    fun find(id: Long): Project? = jdbc.list("SELECT * FROM projects WHERE id = ?", id, row = ::project).firstOrNull()

    fun insert(project: Project): Long =
        jdbc.insert(
            "INSERT INTO projects (name, kind, alias, started_on, deadline) VALUES (?, ?, ?, ?, ?) RETURNING id",
            project.name,
            project.kind,
            project.alias,
            project.startedOn,
            project.deadline,
        )

    fun update(project: Project) {
        jdbc.run(
            "UPDATE projects SET name = ?, alias = ?, deadline = ?, order_done = ?, artwork_done = ?, cover_item_id = ?, " +
                "parked = ?, released_at = ? WHERE id = ?",
            project.name,
            project.alias,
            project.deadline,
            project.orderDone,
            project.artworkDone,
            project.coverId,
            project.parked,
            project.releasedAt,
            project.id,
        )
    }

    /** Where its end files are. */
    fun setReleasePath(
        id: Long,
        path: String,
    ) {
        jdbc.run("UPDATE projects SET release_path = ? WHERE id = ?", path, id)
    }

    fun delete(id: Long) {
        jdbc.run("DELETE FROM projects WHERE id = ?", id)
    }

    /** Keeps each day's latest percentage, so the first day ends on where the project really started. */
    fun logPercent(
        projectId: Long,
        day: DayPercent,
    ) {
        jdbc.run(
            "INSERT INTO progress_log (project_id, day, percent) VALUES (?, ?, ?) " +
                "ON CONFLICT (project_id, day) DO UPDATE SET percent = excluded.percent",
            projectId,
            day.day,
            day.percent,
        )
    }

    /** Its percentage on each day that Seal looked, oldest first. */
    fun percents(projectId: Long): List<DayPercent> =
        jdbc.list("SELECT day, percent FROM progress_log WHERE project_id = ? ORDER BY day", projectId) {
            DayPercent(LocalDate.parse(it.getString("day")), it.getInt("percent"))
        }

    fun firstPercent(projectId: Long): DayPercent? = percents(projectId).firstOrNull()
}
