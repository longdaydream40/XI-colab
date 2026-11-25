package app.easycolab.studio

import app.easycolab.studio.model.WorkbenchAuthGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class WorkbenchAuthGuardTest {
    private val workbench = URI.create("https://verified-run.trycloudflare.com")

    @Test
    fun `allows exact workbench host and EasyColab ComfyUI realm`() {
        assertTrue(
            WorkbenchAuthGuard.shouldProceed(
                challengeHost = "verified-run.trycloudflare.com",
                challengeRealm = "EasyColab ComfyUI",
                workbenchUrl = workbench
            )
        )
        assertTrue(
            WorkbenchAuthGuard.shouldProceed(
                challengeHost = "VERIFIED-RUN.TRYCLOUDFLARE.COM",
                challengeRealm = "EasyColab ComfyUI",
                workbenchUrl = workbench
            )
        )
    }

    @Test
    fun `rejects mismatched host, spoofed subdomain, wrong realm, or null inputs`() {
        assertFalse(WorkbenchAuthGuard.shouldProceed("evil.trycloudflare.com", "EasyColab ComfyUI", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("sub.verified-run.trycloudflare.com", "EasyColab ComfyUI", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "Other Realm", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", null, workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed(null, "EasyColab ComfyUI", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "EasyColab ComfyUI", null))
    }
}
