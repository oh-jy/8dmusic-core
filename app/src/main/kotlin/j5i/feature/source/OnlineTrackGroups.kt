package j5i.spatial8d.feature.source

import j5i.spatial8d.data.MusicItem
import java.util.Locale

internal data class OnlineTrackRow(
    val item: MusicItem,
    val sourceId: String,
    val trackId: String,
    val available: Boolean = true,
    val badges: List<String> = emptyList(),
    val details: String = "",
    val isCatalog: Boolean = false,
    val groupable: Boolean = true,
    val play: () -> Unit
)

private val titleSpacing = Regex("""[\p{Z}\s]+""")

internal fun normalizeOnlineTrackLabel(value: String): String = value.replace(titleSpacing, " ").trim().lowercase(Locale.ROOT)

internal fun groupOnlineTrackRows(rows: List<OnlineTrackRow>): Map<String, List<OnlineTrackRow>> = rows
    .distinctBy { Triple(it.sourceId, it.trackId, it.isCatalog) }
    .groupBy { row ->
        val title = normalizeOnlineTrackLabel(row.item.name)
        if (row.groupable && title.isNotEmpty()) "title:$title" else "item:${row.sourceId}:${row.trackId}:${row.isCatalog}"
    }
