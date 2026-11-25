package app.xicolab.studio

import app.xicolab.studio.model.WorkbenchAuthGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class WorkbenchAuthGuardTest {
    private val workbench = URI.create("https://verified-run.trycloudflare.com")

    @Test
    fun `allows exact workbench host and XIcolab ComfyUI realm`() {
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench))
        assertTrue(WorkbenchAuthGuard.shouldProceed("VERIFIED-RUN.TRYCLOUDFLARE.COM", "XIcolab ComfyUI", workbench))
    }

    @Test
    fun `rejects mismatched host, spoofed subdomain, wrong realm, or null inputs`() {
        assertFalse(WorkbenchAuthGuard.shouldProceed("evil.trycloudflare.com", "XIcolab ComfyUI", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("sub.verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "Other Realm", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", null, workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed(null, "XIcolab ComfyUI", workbench))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", null))
    }
}
