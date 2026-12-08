package com.arflix.tv.youtube

import org.junit.Assert.*
import org.junit.Test

class YoutubeCommentsTest {
    private val id = "abcdefghijk"
    @Test fun parsesTextOnlyAndDeduplicates() {
        val page = parseYoutubeComments("""{"videoId":"$id","commentCount":10,"continuation":"next+/=","comments":[{"commentId":"a","author":"Test","content":"Hello","contentHtml":"<script>bad</script>","likeCount":3,"replies":{"replyCount":2},"isPinned":true},{"commentId":"a","content":"Duplicate"},{"commentId":"b","contentHtml":"HTML only"}]}""", id)
        assertEquals(1, page.comments.size)
        assertEquals("Hello", page.comments.single().content)
        assertEquals(3L, page.comments.single().likes)
        assertEquals(2L, page.comments.single().replies)
        assertTrue(page.comments.single().pinned)
        assertEquals("next+/=", page.continuation)
        assertEquals(10L, page.count)
    }
    @Test fun invalidNumbersAndMissingTokens() {
        val page = parseYoutubeComments("""{"comments":[{"commentId":"a","content":"Text","likeCount":-1,"replies":{"replyCount":"10"}}],"continuation":" "}""", id)
        assertNull(page.comments.single().likes)
        assertNull(page.comments.single().replies)
        assertNull(page.continuation)
    }
    @Test fun rejectsInvalidAndMismatchedResponses() {
        for (json in listOf("[]", "{}", """{"error":"unavailable","comments":[]}""", """{"videoId":"other","comments":[]}"""))
            assertTrue(runCatching { parseYoutubeComments(json, id) }.isFailure)
    }
}
