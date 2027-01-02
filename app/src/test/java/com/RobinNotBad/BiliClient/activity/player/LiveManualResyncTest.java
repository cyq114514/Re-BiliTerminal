package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveManualResyncTest {
    @Test public void onlyOnlineFirstPartyLiveOffersResync() {
        for (int flags = 0; flags < 8; flags++) {
            assertEquals(flags == 3, LiveManualResync.supports((flags & 1) != 0,
                    (flags & 2) != 0, (flags & 4) != 0));
        }
    }

    @Test public void closedOrReplacedDialogCannotAuthorizeQueuedClickBeforeDismissListener() {
        Object d = new Object();
        assertTrue(LiveManualResync.matchesShownDialog(d, d, true));
        assertFalse(LiveManualResync.matchesShownDialog(d, d, false));
        assertFalse(LiveManualResync.matchesShownDialog(d, new Object(), true));
        assertFalse(LiveManualResync.matchesShownDialog(null, null, true));
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        LiveManualResync.Request click = gate.begin(player, 1);
        assertFalse(gate.claim(click, player, 1, LiveManualResync.matchesShownDialog(d,d,false)));
        assertFalse(gate.claim(click, player, 1, true));
    }

    @Test public void successfulConfirmationIsConsumedOnce() {
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        LiveManualResync.Request click = gate.begin(player, 1);
        assertTrue(gate.claim(click, player, 1, true));
        assertFalse(gate.claim(click, player, 1, true));
    }

    @Test public void cancelledOrBackgroundedConfirmationCannotRevive() {
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        LiveManualResync.Request first = gate.begin(player, 1);
        gate.cancel(first);
        assertFalse(gate.claim(first, player, 1, true));
        LiveManualResync.Request second = gate.begin(player, 1);
        gate.invalidate(); // Activity pause or native retirement.
        assertFalse(gate.claim(second, player, 1, true));
    }

    @Test public void earlierDialogDismissalCannotCancelLatestConfirmation() {
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        LiveManualResync.Request obsolete = gate.begin(player, 1);
        LiveManualResync.Request active = gate.begin(player, 1);
        gate.cancel(obsolete);
        assertFalse(gate.claim(obsolete, player, 1, true));
        assertTrue(gate.claim(active, player, 1, true));
    }

    @Test public void stalePlayerOrRetirementGenerationCannotReconnect() {
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        assertFalse(gate.claim(gate.begin(player, 1), new Object(), 1, true));
        assertFalse(gate.claim(gate.begin(player, 1), player, 2, true));
        assertFalse(gate.claim(gate.begin(null, 1), null, 1, true));
    }

    @Test public void temporarilyIneligibleConfirmationRequiresNewExplicitRequest() {
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        LiveManualResync.Request paused = gate.begin(player, 1);
        assertFalse(gate.claim(paused, player, 1, false));
        assertFalse(gate.claim(paused, player, 1, true));
    }
    @Test public void detailsRequestOnlyAuthorizesOpeningANewConfirmation() {
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        LiveManualResync.Request info = gate.begin(player, 1);
        assertTrue(gate.claim(info, player, 1, true));
        LiveManualResync.Request confirmation = gate.begin(player, 1);
        gate.cancel(info); // delayed dismissal from the first stage
        assertFalse(gate.claim(info, player, 1, true));
        assertTrue(gate.claim(confirmation, player, 1, true));
        assertFalse(gate.claim(confirmation, player, 1, true));
    }

    @Test public void ownerRetirementBetweenDetailAndConfirmationRejectsResync() {
        LiveManualResync gate = new LiveManualResync();
        Object player = new Object();
        assertTrue(gate.claim(gate.begin(player, 1), player, 1, true));
        LiveManualResync.Request confirmation = gate.begin(player, 1);
        assertFalse(gate.claim(confirmation, player, 2, true));
        assertFalse(gate.claim(confirmation, player, 1, true));
    }
}
