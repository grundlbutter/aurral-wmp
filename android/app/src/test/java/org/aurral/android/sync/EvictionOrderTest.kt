package org.aurral.android.sync

import org.aurral.android.data.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class EvictionOrderTest {
    private fun track(id: String, syncedAt: Long) = TrackEntity(
        id = id, title = id, artist = "", albumArtist = "", album = "", albumId = null, track = 0, disc = 1,
        duration = 0, year = null, coverArt = null, uri = "content://$id", size = 1, syncedAt = syncedAt,
    )

    @Test
    fun leastRecentlyPlayedGoesFirstAndProtectedSongsNeverGo() {
        val kept = listOf(track("a", 10), track("b", 20), track("c", 30), track("d", 5))
        val lastPlayed = mapOf("a" to 500L, "b" to 100L)
        val order = evictionOrder(kept, protectedIds = setOf("d"), lastPlayed = lastPlayed)
        // c was never played after it was kept, so its keep time (30) counts; d is synced on purpose.
        assertEquals(listOf("c", "b", "a"), order.map { it.id })
    }
}
