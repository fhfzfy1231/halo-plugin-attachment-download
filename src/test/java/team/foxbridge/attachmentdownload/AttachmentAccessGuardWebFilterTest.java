package team.foxbridge.attachmentdownload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for the path/extension matching logic of the attachment access guard.
 */
class AttachmentAccessGuardWebFilterTest {

    @Test
    void protectsDownloadableFileTypes() {
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/原神.zip"));
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/蔚蓝档案.zip"));
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/流萤.sr2-mod"));
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.pdf"));
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.flac"));
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.psd"));
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.mp3"));
    }

    @Test
    void keepsEmbeddableMediaPublic() {
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/image-hHQg.png"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.jpg"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.jpeg"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.gif"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.webp"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.avif"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.svg"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.woff2"));
    }

    @Test
    void ignoresPathsOutsideUploadDirectory() {
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/apis/api.content.halo.run/v1alpha1/posts"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/themes/Flow/assets/images/demo-banner.png"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/archive.zip"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication(null));
    }

    @Test
    void matchesExtensionCaseInsensitively() {
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/A.ZIP"));
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/A.Pdf"));
    }

    @Test
    void stripsQueryStringBeforeMatching() {
        assertTrue(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.zip?download=1"));
        assertFalse(AttachmentAccessGuardWebFilter.requiresAuthentication("/upload/a.png?width=1200"));
    }

    @Test
    void extensionOfHandlesEdgeCases() {
        assertEquals("zip", AttachmentAccessGuardWebFilter.extensionOf("/upload/a.zip"));
        assertEquals("sr2-mod", AttachmentAccessGuardWebFilter.extensionOf("/upload/流萤.sr2-mod"));
        assertEquals("png", AttachmentAccessGuardWebFilter.extensionOf("/upload/a.png?width=400"));
        assertNull(AttachmentAccessGuardWebFilter.extensionOf("/upload/no-extension"));
        assertNull(AttachmentAccessGuardWebFilter.extensionOf("/upload/.hidden"));
        assertNull(AttachmentAccessGuardWebFilter.extensionOf("/upload/trailing."));
    }

    @Test
    void filterOrderRunsEarly() {
        assertTrue(new AttachmentAccessGuardWebFilter().getOrder() < 0);
    }
}
