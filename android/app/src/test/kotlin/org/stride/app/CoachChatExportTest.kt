package org.stride.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.export.DataExporter
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.shared.export.DataExport
import org.stride.core.shared.export.StrideExport
import org.stride.core.testing.ScreenshotDefaults
import org.stride.feature.coach.ChatSpace
import org.stride.feature.coach.ChatStore
import org.stride.feature.coach.ChatTurn
import org.stride.feature.coach.ReplyKind

/** On the real graph, "Export all data" holds the coach chat, and "Delete all data" deletes it. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], application = HiltTestApplication::class)
class CoachChatExportTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @Inject lateinit var exporter: DataExporter

    @Inject lateinit var chat: ChatStore

    @Inject lateinit var cleaners: Set<@JvmSuppressWildcards LocalDataCleaner>

    @Test
    fun theChatIsExportedAndWipedButHealthQuestionsAreNotExported() {
        hilt.inject()
        runBlocking {
            for ((question, kind) in listOf("How is my week?" to ReplyKind.COACH, "I have a fever" to ReplyKind.SAFETY)) {
                chat.add(ChatTurn(day = "2026-11-01", question = question, answer = "Steady.", kind = kind), ChatSpace.Real)
            }
            val json = exporter.exportJson()
            val exported = DataExport.JSON.decodeFromString(StrideExport.serializer(), json).coachChat
            assertEquals(listOf("How is my week?"), exported.map { it.question })
            assertFalse("fever" in json)
            cleaners.forEach { it.clean() }
            assertFalse("coachChat" in exporter.exportJson())
        }
    }
}
