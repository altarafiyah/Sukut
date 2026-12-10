package com.osama.cleanwave

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerTestReportTest {
    private val header = "Sukut ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) speaker test"

    @Test fun completedReportContainsOnlyVersionAndAnswers() {
        assertEquals("$header\nFilter off: yes\nFilter on: no", SpeakerTestReport.format(true, false, null))
    }

    @Test fun incompleteReportUsesOnlyTheFixedFailureStage() {
        assertEquals(
            "$header\nFilter off: no\nFilter on: unanswered\nFailed step: START_FILTER",
            SpeakerTestReport.format(false, null, SpeakerTestReport.Failure.START_FILTER)
        )
    }
}