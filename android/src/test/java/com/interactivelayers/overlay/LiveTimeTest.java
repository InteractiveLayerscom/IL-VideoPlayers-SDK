package com.interactivelayers.overlay;

import static org.junit.Assert.assertEquals;

import androidx.media3.common.C;
import org.junit.Test;

// The session feed is asked with the programme time of the frame on screen: the clock of the live window's first
// segment plus the player's position in that window.
public final class LiveTimeTest {
    private static final long WINDOW_START = 1_796_071_400_000L;

    @Test public void aPositionInTheWindowIsTheWindowsClockPlusThePosition() {
        assertEquals(WINDOW_START, OverlayController.liveTime(WINDOW_START, 0));
        assertEquals(WINDOW_START + 54_321, OverlayController.liveTime(WINDOW_START, 54_321));
    }

    // A player kept a minute behind the live sits near the start of a list that is a minute long. Once it loses a
    // few seconds the window has moved on past it and Media3 reports a negative position: the frame on screen still
    // has its programme time. On 2026-11-30 the Android TV pilot stopped showing ads there and never resumed.
    @Test public void aPlayerBehindTheStartOfTheWindowStillHasItsProgrammeTime() {
        assertEquals(WINDOW_START - 7_300, OverlayController.liveTime(WINDOW_START, -7_300));
        assertEquals(WINDOW_START - 180_000, OverlayController.liveTime(WINDOW_START, -180_000));
    }

    @Test public void withoutAWindowClockOrAPositionThereIsNoProgrammeTime() {
        assertEquals(C.TIME_UNSET, OverlayController.liveTime(C.TIME_UNSET, 54_321));
        assertEquals(C.TIME_UNSET, OverlayController.liveTime(C.TIME_UNSET, -7_300));
        assertEquals(C.TIME_UNSET, OverlayController.liveTime(WINDOW_START, C.TIME_UNSET));
    }
}
