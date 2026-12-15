package top.steeefanie.leafreader.drive

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PreferenceWritesTest {
    @Test fun pendingSyncIsWrittenOnceAndCommitFailureIsReported() {
        val calls = mutableListOf<String>()
        var succeeds = true
        val editor = proxy<SharedPreferences.Editor> { receiver, name ->
            calls += name
            when (name) {
                "putBoolean", "putLong", "remove" -> receiver
                "commit" -> succeeds
                else -> error("Unexpected editor method $name")
            }
        }
        val preferences = proxy<SharedPreferences> { _, name ->
            check(name == "edit")
            editor
        }
        val queue = FullSyncQueue(preferences)
        kotlinx.coroutines.runBlocking { queue.request("fixture", 42) }
        assertEquals(listOf("putBoolean", "putLong", "commit"), calls)

        calls.clear()
        succeeds = false
        val failure = assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { queue.complete("fixture") }
        }
        assertEquals("同步待办保存失败", failure.message)
        assertEquals(listOf("remove", "remove", "commit"), calls)
    }

    private inline fun <reified T> proxy(crossinline invoke: (Any, String) -> Any): T =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { receiver, method, _ ->
            invoke(receiver, method.name)
        } as T
}
