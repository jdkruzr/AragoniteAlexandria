package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.app.notes.caldav.CalDavCredentials
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.*

class CalendarConnectionTest {
    @Test fun connectionTestIsReadOnlyDepthZeroAndDoesNotAcceptLoginHtml()=runBlocking<Unit> {
        MockWebServer().use {server ->
            val credentials=CalDavCredentials(server.url("/tasks/").toString(),"fixture","fixture")
            server.enqueue(MockResponse().setResponseCode(207).setBody("<d:multistatus xmlns:d=\"DAV:\"/>"))
            testCalendar(credentials)
            val request=server.takeRequest();assertEquals("PROPFIND",request.method);assertEquals("0",request.getHeader("Depth"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("<html>Sign in</html>"))
            assertFails {testCalendar(credentials)}
        }
    }
}
