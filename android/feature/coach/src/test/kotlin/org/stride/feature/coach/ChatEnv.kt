package org.stride.feature.coach

import androidx.test.core.app.ApplicationProvider
import java.util.Optional
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.stride.core.data.testing.InMemoryPreferences
import org.stride.core.datastore.DemoLock
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.shared.coach.CoachPlanPreview
import org.stride.core.testing.FakeStrideClock

/** The chat over fakes and files in memory. */
internal class ChatEnv(
    val llm: FakeChatLlm = FakeChatLlm(),
    val source: FakeChatFacts = FakeChatFacts(),
    val checkIn: CoachCheckIn = FakeCheckIn(),
    val preview: CoachPlanPreview? = null,
    private val realFile: InMemoryPreferences = InMemoryPreferences(),
    lock: DemoLock? = null
) {
    private val demoFile = InMemoryPreferences()
    val prefs = UserPreferences(InMemoryPreferences())
    val secrets = SecretStore(InMemoryPreferences(), Cipher, demoLock = lock)
    val store get() = ChatStore(realFile, demoFile)
    val clock = FakeStrideClock()
    val fakeCheckIn get() = checkIn as FakeCheckIn
    val reported get() = fakeCheckIn.reported

    fun vm() = ChatViewModel(
        prefs,
        secrets,
        store,
        source,
        ChatEngine(llm, source),
        checkIn,
        ChatAnswers(ApplicationProvider.getApplicationContext()),
        Optional.ofNullable(preview),
        clock
    )

    /** The next start of the app over the runner's same file, with another check-in. */
    fun copy(checkIn: CoachCheckIn) = ChatEnv(checkIn = checkIn, realFile = realFile)

    /** As `DemoMode` does it: the data first, then the setting. */
    suspend fun demo(on: Boolean) {
        (checkIn as? FakeCheckIn)?.side?.value = on
        if (on) store.startDemo()
        prefs.setDemoMode(on)
    }

    suspend fun realFile() = realFile.data.first()

    suspend fun turnedOn(): ChatEnv {
        secrets.saveAnthropicKey("sk-ant-1")
        store.setConsent(true)
        return this
    }
}

private object Cipher : SecretCipher {
    override fun encrypt(plaintext: String, associatedData: String) = "enc:" + plaintext.reversed()

    override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.removePrefix("enc:").reversed()
}

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun TestScope.ask(vm: ChatViewModel, question: String) {
    vm.uiState.first { !it.loading }
    vm.onEvent(ChatEvent.InputChanged(question))
    vm.onEvent(ChatEvent.Send)
    advanceUntilIdle()
}
