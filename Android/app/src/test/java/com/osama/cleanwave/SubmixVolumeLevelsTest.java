package com.osama.cleanwave;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class SubmixVolumeLevelsTest {
    @Test public void initialSubmixDoesNotRaiseTheActiveLevel() {
        SubmixVolumeLevels levels = new SubmixVolumeLevels(6, 6, 15);
        assertEquals(6, levels.initialSubmixIndex(10));
        assertEquals(3, levels.initialSubmixIndex(3));
        assertEquals(-1, levels.initialSubmixIndex(16));
        assertEquals(0, new SubmixVolumeLevels(0, 0, 15).initialSubmixIndex(10));
    }

    @Test public void mirrorsUserChangesIncludingMuteAndMaximum() {
        SubmixVolumeLevels levels = new SubmixVolumeLevels(6, 6, 15);
        levels.startedAt(6);
        assertEquals(-1, levels.nextSpeakerIndex(6));
        assertEquals(13, levels.nextSpeakerIndex(13));
        levels.observed(13);
        assertEquals(-1, levels.nextSpeakerIndex(13));
        assertEquals(-1, levels.nextSpeakerIndex(16));
        assertEquals(15, levels.nextSpeakerIndex(15));
        assertEquals(0, levels.nextSpeakerIndex(0));
    }

    @Test public void normalStopCarriesTheUserChoiceAndPreservesExternalChanges() {
        SubmixVolumeLevels levels = new SubmixVolumeLevels(6, 6, 15);
        levels.startedAt(6);
        assertEquals(-1, levels.handoffIndex(6));
        levels.observed(13);
        assertEquals(13, levels.handoffIndex(6));
        assertEquals(13, levels.handoffIndex(13));
        assertEquals(-1, levels.handoffIndex(8));
        levels.observed(0);
        assertEquals(0, levels.handoffIndex(6));
    }

    @Test public void failureReleasesOnlyAnOwnedIncrease() {
        SubmixVolumeLevels levels = new SubmixVolumeLevels(6, 6, 15);
        levels.startedAt(6);
        levels.applied(13);
        assertEquals(6, levels.restoreIndex(13, false));
        assertEquals(-1, levels.restoreIndex(11, false));
        levels.applied(2);
        assertEquals(-1, levels.restoreIndex(2, false));
        assertEquals(6, levels.restoreIndex(2, true));
        levels.released();
        assertFalse(levels.hasOverride());
    }

    @Test public void returningToTheSpeakerCanReapplyTheChosenVolume() {
        SubmixVolumeLevels levels = new SubmixVolumeLevels(6, 6, 15);
        levels.startedAt(6);
        levels.applied(13);
        levels.observed(13);
        levels.released();
        assertEquals(13, levels.nextSpeakerIndex(13));
        levels.observed(13);
        assertEquals(-1, levels.nextSpeakerIndex(13));
    }
}
