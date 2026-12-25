package com.mohen.mophotos

import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.data.db.FolderEntity
import com.mohen.mophotos.util.Formatters
import com.mohen.mophotos.util.NaturalSort
import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalSortAndFilterTest {

    @Test
    fun naturalSortOrdersNumericChaptersProperly() {
        val raw = listOf("第10集.mp4", "第2集.mp4", "第1集.mp4", "第20集.mp4", "003.jpg")
        val sorted = raw.sortedWith(NaturalSort.comparator)
        assertEquals(
            listOf("003.jpg", "第1集.mp4", "第2集.mp4", "第10集.mp4", "第20集.mp4"),
            sorted
        )
    }

    @Test
    fun formattersProduceCleanStrings() {
        assertEquals("04:05", Formatters.formatDuration(245_000L))
        assertEquals("1:02:03", Formatters.formatDuration(3_723_000L))
        assertEquals("1.50 GB", Formatters.formatBytes(1536L * 1024L * 1024L))
    }
}
