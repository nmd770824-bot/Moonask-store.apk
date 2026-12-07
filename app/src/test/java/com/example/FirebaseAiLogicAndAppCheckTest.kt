package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.GeminiStoreAssistant
import com.example.data.firebase.FirebaseStoreManager
import com.example.data.firebase.configureAppCheck
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirebaseAiLogicAndAppCheckTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        FirebaseStoreManager.init(context)
    }

    @Test
    fun `provisioned Firebase resources match project gen-lang-client-0685686989 and named Firestore DB`() {
        val dbId = context.getString(R.string.firestore_database_id)
        val recaptchaKey = context.getString(R.string.recaptcha_site_key)

        assertEquals("ai-studio-android-moonasks-83abb4d1-ee6e-4456-bd96-42fd46138bb4", dbId)
        assertTrue(recaptchaKey.isNotBlank())
        assertEquals("gen-lang-client-0685686989", FirebaseStoreManager.PROJECT_ID)
        assertEquals("507915417955", FirebaseStoreManager.PROJECT_NUMBER)
        assertNotNull(FirebaseStoreManager.firestoreOrNull(context))
    }

    @Test
    fun `configureAppCheck synchronously persists launch intent debug token before provider setup`() {
        val app = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context)
        assertNotNull(app)
        val persistenceKey = app!!.persistenceKey
        val prefsName = "com.google.firebase.appcheck.debug.store.$persistenceKey"
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()

        val testToken = "00000000-1111-2222-3333-444444444444"
        val launchIntent = Intent().putExtra("FIREBASE_APPCHECK_DEBUG_TOKEN", testToken)
        configureAppCheck(context, launchIntent)

        val storedToken = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
        assertEquals(testToken, storedToken)
    }

    @Test
    fun `GeminiStoreAssistant fails over only on transient errors and never on App Check 403 or 400`() {
        assertTrue(GeminiStoreAssistant.isTransientAiFailure(RequestTimeoutException("Timed out")))
        assertTrue(GeminiStoreAssistant.isTransientAiFailure(QuotaExceededException("429 quota exceeded")))
        assertTrue(GeminiStoreAssistant.isTransientAiFailure(ServerException("503 Service Unavailable")))
        assertTrue(GeminiStoreAssistant.isTransientAiFailure(ServerException("HTTP 429 rate limit exceeded")))

        assertFalse(GeminiStoreAssistant.isTransientAiFailure(ServerException("HTTP 403 App Check token is invalid")))
        assertFalse(GeminiStoreAssistant.isTransientAiFailure(ServerException("HTTP 400 Invalid thinkingLevel")))
        assertFalse(GeminiStoreAssistant.isTransientAiFailure(IllegalStateException("Local failure")))
    }

    @Test
    fun `GeminiStoreAssistant parses raw JSON schema response and rejects blank prompts without mocks`() {
        val rawJson = """
            {
              "suggestedCategory": "productivity",
              "optimizedShortDesc": "Fast offline Markdown notes with instant search.",
              "optimizedFullDesc": "Organize thoughts offline with instant Markdown preview and local backup.",
              "seoKeywords": ["markdown", "notes", "offline", "productivity", "android"],
              "distributionTips": "Add a short walkthrough Reel showcasing keyboard shortcuts."
            }
        """.trimIndent()

        val parsed = GeminiStoreAssistant.parseStoreListingJson(rawJson, fallbackCategory = "tools")
        assertEquals("productivity", parsed.suggestedCategory)
        assertEquals("Fast offline Markdown notes with instant search.", parsed.optimizedShortDesc)
        assertEquals(5, parsed.seoKeywords.size)
        assertTrue(parsed.seoKeywords.contains("markdown"))

        val assistant = GeminiStoreAssistant()
        val blankResult = runBlocking { assistant.queryStore("   ", emptyList()) }
        assertTrue(blankResult.isFailure)
    }
}
