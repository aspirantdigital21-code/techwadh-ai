package com.techwadh.ai
import org.junit.Assert.*
import org.junit.Test
class SearchRulesTest {
    @Test fun currentNews(){assertTrue(SearchRules.fresh("latest India news today"));assertTrue(SearchRules.shouldSearch("आज की खबर"))}
    @Test fun generalChat(){assertFalse(SearchRules.shouldSearch("Explain Kotlin coroutines"));assertFalse(SearchRules.fresh("Hello"))}
    @Test fun webRequest(){assertTrue(SearchRules.shouldSearch("search the web"));assertTrue(SearchRules.shouldSearch("weather near me"))}
}
