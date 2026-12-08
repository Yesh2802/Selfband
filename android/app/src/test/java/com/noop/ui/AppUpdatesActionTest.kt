package com.noop.ui

import com.noop.update.SelfUpdater
import org.junit.Assert.assertEquals
import org.junit.Test

class AppUpdatesActionTest {
    @Test fun `the main button offers the next step`() {
        assertEquals(UpdateAction.INSTALL, primaryAction(SelfUpdater.State.WaitingForYou("1.4.2")))
        assertEquals(UpdateAction.ALLOW, primaryAction(SelfUpdater.State.NeedsPermission("1.4.2")))
        assertEquals(UpdateAction.CHECK, primaryAction(SelfUpdater.State.Idle))
        assertEquals(UpdateAction.CHECK, primaryAction(SelfUpdater.State.UpToDate("1.4.2")))
        assertEquals(UpdateAction.CHECK, primaryAction(SelfUpdater.State.Failed(SelfUpdater.Reason.INSTALL)))
    }
}
