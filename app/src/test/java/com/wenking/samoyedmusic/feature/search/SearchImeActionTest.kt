package com.wenking.samoyedmusic.feature.search

import androidx.compose.ui.text.input.ImeAction
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchImeActionTest {
    @Test
    fun missingSubmitHandler_usesDoneAction() {
        assertEquals(ImeAction.Done, searchImeActionFor(hasSubmitHandler = false))
    }

    @Test
    fun availableSubmitHandler_usesSearchAction() {
        assertEquals(ImeAction.Search, searchImeActionFor(hasSubmitHandler = true))
    }
}
