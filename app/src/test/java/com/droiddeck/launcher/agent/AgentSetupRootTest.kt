package com.droiddeck.launcher.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentSetupRootTest {
    @Test fun onlyStepsThatInstallPackagesRunAsGuestRoot() {
        assertEquals(listOf(AgentSetup.Step.INSTALL, AgentSetup.Step.BUILD_TOOLS),
            AgentSetup.Step.values().filter { AgentSetup.runsAsRoot(it) })
    }
}
