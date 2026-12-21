package ai.bluefox

import org.junit.Assert.*
import org.junit.Test

class EndpointTest {
    @Test fun normalizeCompletionUrl() {
        assertEquals("https://example.cn/v1", endpointOf(" https://example.cn/v1/chat/completions/ "))
    }
    @Test fun rejectInsecureOrAmbiguousUrls() {
        listOf("", "http://example.cn", "https://user@example.cn", "https://example.cn/?token=x",
            "https://example.cn/#fragment", "https://example.cn:70000", "https:///missing").forEach {
            assertThrows(Exception::class.java) { endpointOf(it) }
        }
    }
    @Test fun presetsHaveDistinctEndpoints() {
        val endpoints = presets.values.filter { it.first.isNotEmpty() }.map {
            assertTrue(it.second.isNotBlank())
            endpointOf(it.first)
        }
        assertEquals(endpoints.size, endpoints.distinct().size)
    }
    @Test fun listeningAndPlaybackAreOptIn() {
        val state = ScreenState()
        assertFalse(state.listening || state.recording || state.speaking || state.voiceEnabled || state.enrolled)
    }
}
