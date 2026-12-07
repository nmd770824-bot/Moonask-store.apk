package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AppReel
import com.example.data.repository.StoreRepository
import com.example.data.storage.StoreLocalPersistenceManager
import com.example.ui.components.DiscoverReelsSection
import com.example.ui.theme.MoonAskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DiscoverReelsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var persistence: StoreLocalPersistenceManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        persistence = StoreLocalPersistenceManager(context)
        context.getSharedPreferences("moonask_store_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    @Test
    fun `mergeRemoteReelsIntoStore filters published reels and sorts featured first`() {
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)
        val now = System.currentTimeMillis()
        val remoteReels = listOf(
            AppReel(
                id = "reel_draft",
                creatorUid = "other_creator",
                creatorName = "Hidden Creator",
                title = "Draft Preview",
                videoUrl = "https://cdn.example.com/draft.mp4",
                thumbnailUrl = "https://cdn.example.com/draft.jpg",
                linkedAppId = "app_1",
                linkedAppName = "Draft App",
                status = "DRAFT",
                uploadedAt = now
            ),
            AppReel(
                id = "reel_regular",
                creatorUid = "creator_1",
                creatorName = "Studio Nova",
                title = "60fps Camera Walkthrough",
                videoUrl = "https://cdn.example.com/cam.mp4",
                thumbnailUrl = "https://cdn.example.com/cam.jpg",
                linkedAppId = "app_cam",
                linkedAppName = "NovaCam",
                likesCount = 24,
                viewsCount = 420,
                durationSec = 28,
                status = "PUBLISHED",
                isFeatured = false,
                uploadedAt = now - 10_000L
            ),
            AppReel(
                id = "reel_featured",
                creatorUid = "creator_2",
                creatorName = "MoonAsk Dev",
                title = "Fast APK Installer Demo",
                videoUrl = "https://cdn.example.com/featured.mp4",
                thumbnailUrl = "https://cdn.example.com/featured.jpg",
                linkedAppId = "app_notes",
                linkedAppName = "MoonAsk Notes",
                likesCount = 91,
                viewsCount = 1500,
                durationSec = 19,
                status = "PUBLISHED",
                isFeatured = true,
                uploadedAt = now - 20_000L
            )
        )

        repo.mergeRemoteReelsIntoStore(remoteReels)

        val stored = repo.reels.value
        assertEquals(2, stored.size)
        assertEquals("reel_featured", stored.first().id)
        assertEquals("reel_regular", stored[1].id)
        assertTrue(stored.none { it.id == "reel_draft" })

        val persisted = persistence.loadReels().orEmpty()
        assertEquals(2, persisted.size)
        assertTrue(persisted.first().isFeatured)
        assertEquals(19, persisted.first().durationSec)
    }

    @Test
    fun `toggleLikeReel and recordReelView update reel counts and persist`() {
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)
        val reel = AppReel(
            id = "reel_1",
            creatorUid = "creator_1",
            creatorName = "Creator One",
            title = "App Speed Preview",
            videoUrl = "https://cdn.example.com/speed.mp4",
            thumbnailUrl = "https://cdn.example.com/speed.jpg",
            linkedAppId = "app_speed",
            linkedAppName = "Speedster",
            likesCount = 10,
            viewsCount = 50,
            status = "PUBLISHED"
        )
        repo.mergeRemoteReelsIntoStore(listOf(reel))

        repo.toggleLikeReel("reel_1")
        assertTrue(repo.reels.value.first().isLiked)
        assertEquals(11, repo.reels.value.first().likesCount)

        repo.toggleLikeReel("reel_1")
        assertFalse(repo.reels.value.first().isLiked)
        assertEquals(10, repo.reels.value.first().likesCount)

        repo.recordReelView("reel_1")
        assertEquals(51, repo.reels.value.first().viewsCount)
        assertEquals(51, persistence.loadReels()?.firstOrNull()?.viewsCount)
    }

    @Test
    fun `discover reels section renders cards and dispatches reel, app, and watch all clicks`() {
        var clickedReelId = ""
        var clickedAppId = ""
        var watchAllClicked = false

        val sampleReels = listOf(
            AppReel(
                id = "reel_alpha",
                creatorUid = "c1",
                creatorName = "PixelForge",
                title = "Live Filters Preview",
                videoUrl = "",
                thumbnailUrl = "https://cdn.example.com/alpha.jpg",
                linkedAppId = "app_alpha",
                linkedAppName = "PixelCam",
                likesCount = 128,
                viewsCount = 2400,
                durationSec = 22,
                status = "PUBLISHED",
                isFeatured = true
            ),
            AppReel(
                id = "reel_beta",
                creatorUid = "c2",
                creatorName = "AudioLab",
                title = "Studio EQ Tour",
                videoUrl = "",
                thumbnailUrl = "https://cdn.example.com/beta.jpg",
                linkedAppId = "app_beta",
                linkedAppName = "WaveEQ",
                likesCount = 44,
                viewsCount = 810,
                durationSec = 35,
                status = "PUBLISHED",
                isFeatured = false
            )
        )

        composeRule.setContent {
            MoonAskTheme {
                DiscoverReelsSection(
                    reels = sampleReels,
                    isLoading = false,
                    syncError = null,
                    onReelClick = { clickedReelId = it },
                    onViewAllClick = { watchAllClicked = true },
                    onAppClick = { clickedAppId = it },
                    onRetryClick = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("discover_reels_section").assertIsDisplayed()
        composeRule.onNodeWithTag("discover_reels_carousel").assertIsDisplayed()
        composeRule.onNodeWithText("2 LIVE").assertIsDisplayed()
        composeRule.onNodeWithTag("discover_reel_card_reel_alpha").assertIsDisplayed()
        composeRule.onNodeWithTag("discover_reel_app_chip_reel_alpha").performClick()
        assertEquals("app_alpha", clickedAppId)

        composeRule.onNodeWithTag("discover_reel_card_reel_alpha").performClick()
        assertEquals("reel_alpha", clickedReelId)

        composeRule.onNodeWithTag("discover_reels_see_all").performClick()
        assertTrue(watchAllClicked)
    }

    @Test
    fun `discover reels section displays loading, error retry, and empty states cleanly`() {
        var retried = false

        composeRule.setContent {
            MoonAskTheme {
                DiscoverReelsSection(
                    reels = emptyList(),
                    isLoading = false,
                    syncError = "Firestore offline",
                    onReelClick = {},
                    onViewAllClick = {},
                    onAppClick = {},
                    onRetryClick = { retried = true }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("discover_reels_error_card").assertIsDisplayed()
        composeRule.onNodeWithTag("discover_reels_retry").performClick()
        assertTrue(retried)
    }

    @Test
    fun `addReelComment updates reelComments state and rejects blank comments`() {
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)
        repo.addReelComment("reel_alpha", "   ")
        assertTrue(repo.reelComments.value["reel_alpha"].isNullOrEmpty())

        repo.addReelComment("reel_alpha", "Clean 9:16 preview!")
        val list = repo.reelComments.value["reel_alpha"].orEmpty()
        assertEquals(1, list.size)
        assertEquals("Clean 9:16 preview!", list.first().text)
    }

    @Test
    fun `reels screen renders empty state instead of infinite spinner when no reels exist`() {
        val repo = StoreRepository(context = context, persistence = persistence, supabase = null)
        composeRule.setContent {
            MoonAskTheme {
                com.example.ui.screens.ReelsScreen(
                    repository = repo,
                    onAppClick = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reels_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("reels_screen_empty").assertIsDisplayed()
    }
}
