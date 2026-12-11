package team.foxbridge.attachmentdownload;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import run.halo.app.core.extension.attachment.Attachment;
import run.halo.app.extension.Metadata;

class AttachmentDownloadEndpointTest {

    @TempDir
    Path tempDir;

    @Test
    void resolvesExistingLocalAttachmentFile() throws Exception {
        Path attachmentsRoot = tempDir.resolve("attachments");
        Path uploadDir = attachmentsRoot.resolve("upload");
        Files.createDirectories(uploadDir);
        Path zipFile = uploadDir.resolve("原神.zip");
        Files.writeString(zipFile, "dummy-zip-bytes");

        Attachment attachment = new Attachment();
        Metadata metadata = new Metadata();
        metadata.setName("att-1");
        metadata.setAnnotations(Map.of(
            AttachmentDownloadEndpoint.LOCAL_RELATIVE_PATH_ANNO, "upload/原神.zip"
        ));
        attachment.setMetadata(metadata);

        var resolved = AttachmentDownloadEndpoint.resolveLocalFile(attachmentsRoot, attachment);
        assertTrue(resolved.isPresent());
        assertEquals(zipFile.toAbsolutePath().normalize(), resolved.get());
    }

    @Test
    void rejectsPathTraversalOutsideAttachmentsRoot() throws Exception {
        Path attachmentsRoot = tempDir.resolve("attachments");
        Files.createDirectories(attachmentsRoot);
        Path secretFile = tempDir.resolve("secret.txt");
        Files.writeString(secretFile, "top-secret");

        Attachment attachment = new Attachment();
        Metadata metadata = new Metadata();
        metadata.setName("att-evil");
        metadata.setAnnotations(Map.of(
            AttachmentDownloadEndpoint.LOCAL_RELATIVE_PATH_ANNO, "../secret.txt"
        ));
        attachment.setMetadata(metadata);

        assertTrue(AttachmentDownloadEndpoint.resolveLocalFile(attachmentsRoot, attachment).isEmpty());
    }

    @Test
    void returnsEmptyWhenNoLocalAnnotationPresent() {
        Attachment attachment = new Attachment();
        Metadata metadata = new Metadata();
        metadata.setName("att-remote");
        metadata.setAnnotations(Map.of("githubstore.halo.run/path", "upload/2026/a.zip"));
        attachment.setMetadata(metadata);

        assertTrue(AttachmentDownloadEndpoint.resolveLocalFile(tempDir, attachment).isEmpty());
    }

    @Test
    void checksSameOriginAndBuildsSiteOriginReferer() {
        URI req = URI.create("https://jnoasa.cn/apis/api.attachment-download.foxbridge.team/v1alpha1/downloads/abc");
        URI same = URI.create("https://jnoasa.cn/upload/test.zip");
        URI external = URI.create("https://cdn.other.com/test.zip");

        assertTrue(AttachmentDownloadEndpoint.isSameOrigin(req, same));
        assertFalse(AttachmentDownloadEndpoint.isSameOrigin(req, external));
        assertEquals("https://jnoasa.cn/", AttachmentDownloadEndpoint.siteOrigin(req));
    }
}
