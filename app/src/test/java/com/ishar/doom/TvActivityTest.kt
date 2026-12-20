package com.ishar.doom

import org.junit.Assert.assertTrue
import org.junit.Test

class TvActivityTest {

    @Test
    fun tvActivityInheritsAllMainActivityBehaviour() {
        assertTrue(MainActivity::class.java.isAssignableFrom(TvActivity::class.java))
    }
}
