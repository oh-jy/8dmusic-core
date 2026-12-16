package j5i.spatial8d.audio

internal object MediaMetadataText {
    private val unknownArtists = setOf(
        "", "未知歌手", "未知艺术家", "未知藝人", "未知", "佚名", "unknown", "unknown artist", "n/a", "null", "<unknown>"
    )

    fun artist(value: String?): String = value?.trim().orEmpty()
        .takeUnless { it.lowercase() in unknownArtists } ?: ""

    fun title(title: String?, artist: String?): String {
        val displayTitle = Lyrics.displayTitle(title.orEmpty()).replace(Regex("\\s+"), " ").trim()
        val displayArtist = artist(artist)
        if (displayArtist.isEmpty()) return displayTitle
        val escaped = Regex.escape(displayArtist)
        return displayTitle.replace(
            Regex("^\\s*$escaped\\s*[-–—·:：|/]\\s*", RegexOption.IGNORE_CASE), ""
        ).trim().ifEmpty { displayTitle }
    }
}
