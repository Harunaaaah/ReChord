package com.music.bitchord

import com.music.bitchord.data.local.LocalArtistSplitter
import com.music.bitchord.data.local.LocalGroups
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalArtistSplitterTest {

    private fun track(
        id: String,
        artist: String,
        album: String? = "Album",
        albumArtist: String? = null,
        artistSort: String? = null,
    ) = Song(
        videoId = id,
        title = "Track $id",
        artist = artist,
        thumbnailUrl = null,
        albumName = album,
        localAlbumArtist = albumArtist,
        localArtistSort = artistSort,
        localPath = "/storage/emulated/0/Music/$album/$id.flac",
    )

    @Test
    fun splitsCommaSemicolonSlashAndFeatCollaborations() {
        assertEquals(listOf("Bruno Mars", "Lady Gaga"), LocalArtistSplitter.split("Bruno Mars, Lady Gaga"))
        assertEquals(listOf("Daft Punk", "Pharrell Williams", "Nile Rodgers"), LocalArtistSplitter.split("Daft Punk; Pharrell Williams; Nile Rodgers"))
        assertEquals(listOf("Drake", "Rihanna"), LocalArtistSplitter.split("Drake (feat. Rihanna)"))
        assertEquals(listOf("Kanye West", "Pusha T"), LocalArtistSplitter.split("Kanye West ft. Pusha T"))
        assertEquals(listOf("Aimer", "SawanoHiroyuki[nZk]"), LocalArtistSplitter.split("Aimer / SawanoHiroyuki[nZk]"))
        assertEquals(listOf("Bruno Mars", "Lady Gaga"), LocalArtistSplitter.split("Bruno Mars/Lady Gaga"))
        // Case-insensitive deduplication preserves first spelling.
        assertEquals(listOf("TWICE"), LocalArtistSplitter.split("TWICE; twice"))
    }

    @Test
    fun protectsBuiltInAtomicCommaAndSlashBandsAndSuffixes() {
        assertEquals(listOf("Tyler, The Creator"), LocalArtistSplitter.split("Tyler, The Creator"))
        assertEquals(listOf("Earth, Wind & Fire"), LocalArtistSplitter.split("Earth, Wind & Fire"))
        assertEquals(listOf("Crosby, Stills, Nash & Young"), LocalArtistSplitter.split("Crosby, Stills, Nash & Young"))
        assertEquals(listOf("AC/DC"), LocalArtistSplitter.split("AC/DC"))
        assertEquals(listOf("K/DA"), LocalArtistSplitter.split("K/DA"))
        assertEquals(listOf("Sammy Davis, Jr."), LocalArtistSplitter.split("Sammy Davis, Jr."))
        assertEquals(listOf("Hank Williams, Sr."), LocalArtistSplitter.split("Hank Williams, Sr."))
        assertEquals(listOf("Gorillaz, Inc."), LocalArtistSplitter.split("Gorillaz, Inc."))
        // Protected band paired with a guest still splits cleanly around the band.
        assertEquals(
            listOf("Tyler, The Creator", "Playboi Carti"),
            LocalArtistSplitter.split("Tyler, The Creator, Playboi Carti"),
        )
        assertEquals(
            listOf("Earth, Wind & Fire", "The Emotions"),
            LocalArtistSplitter.split("Earth, Wind & Fire feat. The Emotions"),
        )
    }

    @Test
    fun protectsLibraryLearnedAlbumArtistsContainingCommas() {
        val library = listOf(
            track("1", "Hanoi, Rocks", albumArtist = "Hanoi, Rocks"),
            track("2", "Hanoi, Rocks, Guest Star", albumArtist = null),
        )
        val learned = LocalArtistSplitter.protectedNamesFromLibrary(library)
        assertEquals(listOf("Hanoi, Rocks"), LocalArtistSplitter.split("Hanoi, Rocks", learned))
        assertEquals(listOf("Hanoi, Rocks", "Guest Star"), LocalArtistSplitter.split("Hanoi, Rocks, Guest Star", learned))
    }

    @Test
    fun artistsTabSplitsCollaborationsMergesCaseAndKeepsSongsOfAligned() {
        LocalGroups.clearCaches()
        val songs = listOf(
            track("1", "Bruno Mars, Lady Gaga"),
            track("2", "Tyler, The Creator"),
            track("3", "TWICE"),
            track("4", "twice"),
        )
        val artists = LocalGroups.artistsOf("local:all", songs, albumArtists = false)
        assertEquals(
            listOf("Bruno Mars", "Lady Gaga", "TWICE", "Tyler, The Creator"),
            artists.map { it.title },
        )
        val twiceGroup = artists.first { it.title == "TWICE" }
        assertEquals(listOf("3", "4"), twiceGroup.songs.map { it.videoId })
        assertEquals(
            listOf("1"),
            LocalGroups.songsOf(LocalGroups.artistPageId("local:all", "Lady Gaga"), songs, useCachedGroup = false).map { it.videoId },
        )
        assertEquals(
            listOf("2"),
            LocalGroups.songsOf(LocalGroups.artistPageId("local:all", "Tyler, The Creator"), songs, useCachedGroup = false).map { it.videoId },
        )
    }

    @Test
    fun soloAlbumWithCommaCollabsKeepsSoloArtistWhileCompilationsStayVariousArtists() {
        val brunoAlbum = listOf(
            track("1", "Bruno Mars", album = "24K Magic"),
            track("2", "Bruno Mars, Cardi B", album = "24K Magic"),
            track("3", "Bruno Mars, Anderson .Paak", album = "24K Magic"),
        )
        assertEquals("Bruno Mars", LocalGroups.resolvedAlbumCredit(brunoAlbum))

        val tylerAlbum = listOf(
            track("1", "Tyler, The Creator", album = "IGOR"),
            track("2", "Tyler, The Creator, Playboi Carti", album = "IGOR"),
        )
        assertEquals("Tyler, The Creator", LocalGroups.resolvedAlbumCredit(tylerAlbum))

        val compilation = listOf(
            track("1", "Daft Punk", album = "Drive OST"),
            track("2", "Kavinsky", album = "Drive OST"),
            track("3", "College, Electric Youth", album = "Drive OST"),
        )
        assertEquals(LocalGroups.VARIOUS_ARTISTS, LocalGroups.resolvedAlbumCredit(compilation))

        // Shared featured guest or incidental cross-appearance must still resolve to Various Artists.
        val sharedGuestOnly = listOf(
            track("1", "Artist A feat. Guest C", album = "Collab Mix"),
            track("2", "Artist B feat. Guest C", album = "Collab Mix"),
        )
        assertEquals(LocalGroups.VARIOUS_ARTISTS, LocalGroups.resolvedAlbumCredit(sharedGuestOnly))

        val incidentalCross = listOf(
            track("1", "Artist A", album = "Split EP"),
            track("2", "Artist B feat. Artist A", album = "Split EP"),
        )
        assertEquals(LocalGroups.VARIOUS_ARTISTS, LocalGroups.resolvedAlbumCredit(incidentalCross))
    }

    @Test
    fun splitsPipeDoubleBackslashCjkPunctuationAndSpacedBullet() {
        assertEquals(listOf("Daft Punk", "Pharrell Williams"), LocalArtistSplitter.split("Daft Punk | Pharrell Williams"))
        assertEquals(listOf("Daft Punk", "Pharrell Williams"), LocalArtistSplitter.split("Daft Punk\\\\Pharrell Williams"))
        assertEquals(listOf("YOASOBI", "Ayase"), LocalArtistSplitter.split("YOASOBI、Ayase"))
        assertEquals(listOf("周杰倫", "費玉清"), LocalArtistSplitter.split("周杰倫，費玉清"))
        assertEquals(listOf("Aimer", "LiSA"), LocalArtistSplitter.split("Aimer；LiSA"))
        assertEquals(listOf("Aimer", "LiSA"), LocalArtistSplitter.split("Aimer／LiSA"))
        assertEquals(listOf("Artist A", "Artist B"), LocalArtistSplitter.split("Artist A • Artist B"))
        // Single backslash and decorative/unspaced bullets stay intact.
        assertEquals(listOf("Artist\\Name"), LocalArtistSplitter.split("Artist\\Name"))
        assertEquals(listOf("Name\\"), LocalArtistSplitter.split("Name\\"))
        assertEquals(listOf("A•B"), LocalArtistSplitter.split("A•B"))
        assertEquals(listOf("•NAME•"), LocalArtistSplitter.split("•NAME•"))
        // Atomic names remain protected adjacent to the new delimiters.
        assertEquals(
            listOf("Tyler, The Creator", "Playboi Carti"),
            LocalArtistSplitter.split("Tyler, The Creator | Playboi Carti"),
        )
        assertEquals(
            listOf("AC/DC", "Metallica"),
            LocalArtistSplitter.split("AC/DC\\\\Metallica"),
        )
        assertEquals(
            listOf("Tyler, The Creator", "YOASOBI"),
            LocalArtistSplitter.split("Tyler, The Creator、YOASOBI"),
        )
    }

    @Test
    fun libraryProtectedNamesIgnoreMultiValuePipeAndDoubleBackslash() {
        val library = listOf(
            track("1", "Tyler, The Creator | Guest", albumArtist = "Tyler, The Creator | Guest"),
            track("2", "AC/DC\\\\Guest", albumArtist = "AC/DC\\\\Guest"),
        )
        val learned = LocalArtistSplitter.protectedNamesFromLibrary(library)
        assertEquals(emptySet<String>(), learned)
    }

    @Test
    fun genericStructuralRulesHandleUnlistedBandsWithoutHardcodedLists() {
        // Unlisted tight initialism slashes stay intact; longer names split cleanly.
        assertEquals(listOf("KO/DA"), LocalArtistSplitter.split("KO/DA"))
        assertEquals(listOf("AC/DC", "Metallica"), LocalArtistSplitter.split("AC/DC/Metallica"))
        assertEquals(listOf("Earth, Wind & Fire", "Chicago"), LocalArtistSplitter.split("Earth, Wind & Fire/Chicago"))
        assertEquals(listOf("Sammy Davis, Jr.", "Frank & Dean"), LocalArtistSplitter.split("Sammy Davis, Jr., Frank & Dean"))
        assertEquals(listOf("Bruno Mars", "Adele", "Sia & Zayn"), LocalArtistSplitter.split("Bruno Mars, Adele, Sia & Zayn"))
        assertEquals(listOf("X/Y", "Guest"), LocalArtistSplitter.split("X/Y, Guest"))
        assertEquals(listOf("IU", "SUGA"), LocalArtistSplitter.split("IU/SUGA"))

        // Unlisted single-word + leading "The " epithets stay intact; multi-word collabs split.
        assertEquals(listOf("Alex, The Astronaut"), LocalArtistSplitter.split("Alex, The Astronaut"))
        assertEquals(listOf("Alex, The Astronaut", "Guest"), LocalArtistSplitter.split("Alex, The Astronaut, Guest"))
        assertEquals(listOf("Bruno Mars", "The Weeknd"), LocalArtistSplitter.split("Bruno Mars, The Weeknd"))
        assertEquals(listOf("Daft Punk", "The Weeknd"), LocalArtistSplitter.split("Daft Punk, The Weeknd"))

        // Unlisted single-word Oxford '&' / 'and' band series stay intact; multi-word solo collabs split.
        assertEquals(listOf("Lock, Stock & Barrel"), LocalArtistSplitter.split("Lock, Stock & Barrel"))
        assertEquals(listOf("Lock, Stock & Barrel", "Guest"), LocalArtistSplitter.split("Lock, Stock & Barrel, Guest"))
        assertEquals(
            listOf("Bruno Mars", "Cardi B & Anderson .Paak"),
            LocalArtistSplitter.split("Bruno Mars, Cardi B & Anderson .Paak"),
        )
        assertEquals(
            listOf("Drake", "Future & Young Thug"),
            LocalArtistSplitter.split("Drake, Future & Young Thug"),
        )

        // Unlisted reduplicated / echo names stay intact.
        assertEquals(listOf("Now, Now"), LocalArtistSplitter.split("Now, Now"))
        assertEquals(listOf("Echo, Echo", "Guest"), LocalArtistSplitter.split("Echo, Echo, Guest"))
    }

    @Test
    fun librarySoloArtistsDisambiguateAmbiguousCollaborationsFromAtomicBands() {
        val library = listOf(
            track("1", "Drake", album = "Views"),
            track("2", "The Weeknd", album = "After Hours"),
            track("3", "Drake, The Weeknd", album = "Take Care"),
            track("4", "Adele", album = "25"),
            track("5", "Adele, Sia & Zayn", album = "Collab"),
            track("6", "Tyler, The Creator", album = "IGOR"),
            track("7", "Earth, Wind & Fire", album = "All 'N All"),
        )
        val hints = LocalArtistSplitter.libraryHints(library)
        assertEquals(listOf("Drake", "The Weeknd"), LocalArtistSplitter.split("Drake, The Weeknd", hints))
        assertEquals(listOf("Adele", "Sia & Zayn"), LocalArtistSplitter.split("Adele, Sia & Zayn", hints))
        assertEquals(listOf("Drake", "Adele", "The Weeknd"), LocalArtistSplitter.split("Drake feat. Adele, The Weeknd", hints))
        assertEquals(listOf("Drake", "Adele", "The Weeknd"), LocalArtistSplitter.split("Drake ft. Adele, The Weeknd", hints))
        assertEquals(listOf("Tyler, The Creator"), LocalArtistSplitter.split("Tyler, The Creator", hints))
        assertEquals(listOf("Earth, Wind & Fire"), LocalArtistSplitter.split("Earth, Wind & Fire", hints))

        val artists = LocalGroups.artistsOf("local:all", library, albumArtists = false).map { it.title }
        assertEquals(
            listOf("Adele", "Drake", "Earth, Wind & Fire", "Sia & Zayn", "The Weeknd", "Tyler, The Creator"),
            artists,
        )
    }

    @Test
    fun libraryLearningProtectsConsistentMultiTrackAlbumArtistEvenWithoutAlbumArtistTag() {
        val library = listOf(
            track("1", "Black Country, New Road", album = "Ants From Up There", albumArtist = null),
            track("2", "Black Country, New Road", album = "Ants From Up There", albumArtist = null),
            track("3", "Daft Punk", album = "Homework", albumArtist = null),
            track("4", "Daft Punk, Pharrell Williams", album = "Collab EP", albumArtist = null),
            track("5", "Daft Punk, Pharrell Williams", album = "Collab EP", albumArtist = null),
        )
        val learned = LocalArtistSplitter.protectedNamesFromLibrary(library)
        assertEquals(setOf("Black Country, New Road"), learned)
        assertEquals(
            listOf("Black Country, New Road"),
            LocalArtistSplitter.split("Black Country, New Road", learned),
        )
        assertEquals(
            listOf("Daft Punk", "Pharrell Williams"),
            LocalArtistSplitter.split("Daft Punk, Pharrell Williams", learned),
        )
    }
}
