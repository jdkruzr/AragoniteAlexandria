package com.aragonite.alexandria.app.notes.transcription

import com.aragonite.alexandria.core.format.TranscriptionProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.*

class ModelCatalogTest {
    @Test fun openAiNormalizesEndpointAndDoesNotUploadAPage()=runBlocking {
        MockWebServer().use {server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"b"},{"id":"a"},{"id":"a"},{"id":""}]}"""))
            val models=ModelCatalog().list(TranscriptionConfig(TranscriptionProvider.OPENAI_COMPATIBLE,server.url("/v1/chat/completions").toString(),"","fixture"))
            assertEquals(listOf("a","b"),models)
            val request=server.takeRequest();assertEquals("GET",request.method);assertEquals("/v1/models",request.path)
            assertEquals("Bearer fixture",request.getHeader("Authorization"));assertEquals(0,request.bodySize)
        }
    }
    @Test fun anthropicPaginatesAndUsesItsOwnAuthentication()=runBlocking {
        MockWebServer().use {server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"first"}],"has_more":true,"last_id":"first"}"""))
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"second"}],"has_more":false}"""))
            assertEquals(listOf("first","second"),ModelCatalog().list(TranscriptionConfig(TranscriptionProvider.ANTHROPIC_COMPATIBLE,server.url("/v1/messages").toString(),"","fixture")))
            val first=server.takeRequest();assertEquals("fixture",first.getHeader("x-api-key"));assertNull(first.getHeader("Authorization"))
            assertEquals("2023-06-01",first.getHeader("anthropic-version"))
            assertEquals("/v1/models?limit=100&after_id=first",server.takeRequest().path)
        }
    }
    @Test fun rejectsRedirectsWithoutForwardingApiKeys()=runBlocking {
        MockWebServer().use {server -> MockWebServer().use {destination ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location",destination.url("/models")))
            assertFails {ModelCatalog().list(TranscriptionConfig(TranscriptionProvider.ANTHROPIC_COMPATIBLE,server.url("/").toString(),"","fixture"))}
            assertEquals(0,destination.requestCount)
        }}
    }
    @Test fun boundsModelResponseAndRejectsMalformedOrErrorPages()=runBlocking {
        MockWebServer().use {server ->
            val config=TranscriptionConfig(TranscriptionProvider.OPENAI_COMPATIBLE,server.url("/").toString(),"","")
            for(response in listOf(MockResponse().setBody("x".repeat(2_000_001)),MockResponse().setBody("{}"),MockResponse().setResponseCode(401))) {
                server.enqueue(response);assertFails {ModelCatalog().list(config)}
            }
        }
    }
    @Test fun repeatingPaginationFailsInsteadOfLooping()=runBlocking {
        MockWebServer().use {server ->
            repeat(2) {server.enqueue(MockResponse().setBody("""{"data":[{"id":"a"}],"has_more":true,"last_id":"a"}"""))}
            assertFails {ModelCatalog().list(TranscriptionConfig(TranscriptionProvider.ANTHROPIC_COMPATIBLE,server.url("/").toString(),"", ""))}
            assertEquals(2,server.requestCount)
        }
    }
}
