package app.xicolab.studio

import app.xicolab.studio.model.OAuthUrlValidator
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
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", URI.create("http://verified-run.trycloudflare.com")))
    }

    @Test
    fun `4-arg overload enforces HTTPS scheme, matching host, and default port on currentPageUrl`() {
        // Pre-commit / uncommitted / Chromium error-page reload URLs must proceed when host & realm match
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, null))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, ""))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "   "))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "about:blank"))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "ABOUT:BLANK"))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "chrome-error://chromewebdata/"))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "chrome-error://chromewebdata"))

        // Pre-commit URLs must still be rejected if challenge host or realm does not match
        assertFalse(WorkbenchAuthGuard.shouldProceed("evil.trycloudflare.com", "XIcolab ComfyUI", workbench, "about:blank"))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "Other Realm", workbench, ""))

        // Committed matching HTTPS workbench URLs (including unencoded query spaces/brackets) must proceed
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "https://verified-run.trycloudflare.com"))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "https://verified-run.trycloudflare.com:443/queue"))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "HTTPS://VERIFIED-RUN.TRYCLOUDFLARE.COM/index.html"))
        assertTrue(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "https://verified-run.trycloudflare.com/view?filename=my image [1].png"))

        // Downgrade / off-host / alternate port / userInfo / invalid page URLs must be rejected
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "http://verified-run.trycloudflare.com/"))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "https://verified-run.trycloudflare.com:8443/"))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "https://evil.trycloudflare.com/"))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "https://sub.verified-run.trycloudflare.com/"))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "https://user:pass@verified-run.trycloudflare.com/"))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "chrome-error://other/"))
        assertFalse(WorkbenchAuthGuard.shouldProceed("verified-run.trycloudflare.com", "XIcolab ComfyUI", workbench, "javascript:alert(1)"))
    }

    @Test
    fun `navigation guard blocks non-HTTPS, off-host, and userInfo URLs while allowing unencoded query chars`() {
        assertTrue(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com/", workbench))
        assertTrue(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com:443/api/object_info", workbench))
        assertTrue(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com/view?filename=my image [1].png&type=output", workbench))
        assertTrue(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com/view?email=a@b.com", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("https://user:pass@verified-run.trycloudflare.com/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("https://evil.com@verified-run.trycloudflare.com/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com@evil.com/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com\\@evil.com/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com:/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("http://verified-run.trycloudflare.com/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("https://other.trycloudflare.com/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("https://verified-run.trycloudflare.com:8080/", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("file:///etc/passwd", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation("intent://scan/#Intent;end", workbench))
        assertFalse(WorkbenchAuthGuard.shouldAllowNavigation(null, workbench))
    }

    @Test
    fun `OAuth URL validator restricts system browser launches to Google HTTPS origin`() {
        assertTrue(OAuthUrlValidator.isAllowedOAuthUrl("https://accounts.google.com/o/oauth2/v2/auth?client_id=abc"))
        assertTrue(OAuthUrlValidator.isAllowedOAuthUrl("https://accounts.google.com:443/o/oauth2/v2/auth"))
        assertFalse(OAuthUrlValidator.isAllowedOAuthUrl("http://accounts.google.com/o/oauth2/v2/auth"))
        assertFalse(OAuthUrlValidator.isAllowedOAuthUrl("https://accounts.google.com.evil.test/o/oauth2/v2/auth"))
        assertFalse(OAuthUrlValidator.isAllowedOAuthUrl("https://user:pass@accounts.google.com/o/oauth2/v2/auth"))
        assertFalse(OAuthUrlValidator.isAllowedOAuthUrl("https://accounts.google.com:8443/o/oauth2/v2/auth"))
        assertFalse(OAuthUrlValidator.isAllowedOAuthUrl("javascript:alert(1)"))
        assertFalse(OAuthUrlValidator.isAllowedOAuthUrl(""))
        assertFalse(OAuthUrlValidator.isAllowedOAuthUrl(null))
    }
}
