package team.foxbridge.attachmentdownload;

import static org.springframework.http.HttpHeaders.CACHE_CONTROL;
import static org.springframework.http.HttpHeaders.CONTENT_DISPOSITION;
import static org.springframework.http.HttpHeaders.COOKIE;
import static org.springframework.http.HttpHeaders.REFERER;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.attachment.Attachment;
import run.halo.app.core.extension.endpoint.CustomEndpoint;
import run.halo.app.extension.GroupVersion;
import run.halo.app.extension.ReactiveExtensionClient;

/**
 * Serves attachment bytes only after Halo's RBAC layer authorizes the request.
 */
@Component
public class AttachmentDownloadEndpoint implements CustomEndpoint {

    private static final GroupVersion GROUP_VERSION =
        new GroupVersion("api.attachment-download.foxbridge.team", "v1alpha1");

    static final String LOCAL_RELATIVE_PATH_ANNO = "storage.halo.run/local-relative-path";
    private static final int STREAM_BUFFER_SIZE = 65536;

    private final ReactiveExtensionClient client;
    private final WebClient webClient;
    private final Path attachmentsRoot;

    public AttachmentDownloadEndpoint(
        ReactiveExtensionClient client,
        @Value("${halo.work-dir:}") String haloWorkDir
    ) {
        this.client = client;
        this.webClient = WebClient.builder().build();
        this.attachmentsRoot = resolveAttachmentsRoot(haloWorkDir);
    }

    static Path resolveAttachmentsRoot(String haloWorkDir) {
        if (haloWorkDir != null && !haloWorkDir.isBlank()) {
            return Path.of(haloWorkDir).toAbsolutePath().normalize().resolve("attachments");
        }
        String userHome = System.getProperty("user.home", "/root");
        return Path.of(userHome, ".halo2", "attachments").toAbsolutePath().normalize();
    }

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return RouterFunctions.route()
            .GET("/downloads/{name}", this::download)
            .build();
    }

    @Override
    public GroupVersion groupVersion() {
        return GROUP_VERSION;
    }

    private Mono<ServerResponse> download(ServerRequest request) {
        if (request.queryParam("check").filter("1"::equals).isPresent()) {
            return ServerResponse.noContent().build();
        }

        String attachmentName = request.pathVariable("name");
        return client.fetch(Attachment.class, attachmentName)
            .flatMap(attachment -> serveAttachment(request, attachment))
            .switchIfEmpty(ServerResponse.notFound().build());
    }

    private Mono<ServerResponse> serveAttachment(ServerRequest request, Attachment attachment) {
        Optional<Path> localFile = resolveLocalFile(attachmentsRoot, attachment);
        if (localFile.isPresent()) {
            return serveLocalFile(attachment, localFile.get());
        }
        return proxyAttachment(request, attachment);
    }

    static Optional<Path> resolveLocalFile(Path attachmentsRoot, Attachment attachment) {
        if (attachmentsRoot == null || attachment == null || attachment.getMetadata() == null) {
            return Optional.empty();
        }
        Map<String, String> annotations = attachment.getMetadata().getAnnotations();
        if (annotations == null) {
            return Optional.empty();
        }
        String relativePath = annotations.get(LOCAL_RELATIVE_PATH_ANNO);
        if (relativePath == null || relativePath.isBlank()) {
            return Optional.empty();
        }
        try {
            Path normalizedRoot = attachmentsRoot.toAbsolutePath().normalize();
            Path candidate = normalizedRoot.resolve(relativePath).normalize();
            if (!candidate.startsWith(normalizedRoot) || !Files.isRegularFile(candidate)) {
                return Optional.empty();
            }
            return Optional.of(candidate);
        } catch (InvalidPathException ignored) {
            return Optional.empty();
        }
    }

    private Mono<ServerResponse> serveLocalFile(Attachment attachment, Path localFile) {
        Long fileSize = null;
        try {
            fileSize = Files.size(localFile);
        } catch (IOException ignored) {
            Attachment.AttachmentSpec spec = attachment.getSpec();
            if (spec != null && spec.getSize() != null && spec.getSize() > 0) {
                fileSize = spec.getSize();
            }
        }

        Flux<DataBuffer> body = DataBufferUtils.read(
            localFile,
            DefaultDataBufferFactory.sharedInstance,
            STREAM_BUFFER_SIZE
        );
        return buildDownloadResponse(attachment, fileSize, body);
    }

    private Mono<ServerResponse> proxyAttachment(ServerRequest request, Attachment attachment) {
        Attachment.AttachmentStatus status = attachment.getStatus();
        if (status == null || status.getPermalink() == null || status.getPermalink().isBlank()) {
            return ServerResponse.notFound().build();
        }

        URI sourceUri;
        try {
            sourceUri = URI.create(status.getPermalink());
            if (!sourceUri.isAbsolute()) {
                sourceUri = request.uri().resolve(sourceUri);
            }
        } catch (IllegalArgumentException ignored) {
            return ServerResponse.notFound().build();
        }

        WebClient.RequestHeadersSpec<?> upstream = webClient.get().uri(sourceUri);
        if (isSameOrigin(request.uri(), sourceUri)) {
            upstream = upstream.header(
                AttachmentAccessGuardWebFilter.INTERNAL_BYPASS_HEADER,
                AttachmentAccessGuardWebFilter.INTERNAL_BYPASS_TOKEN
            );
            String cookieHeader = request.headers().firstHeader(COOKIE);
            if (cookieHeader != null && !cookieHeader.isBlank()) {
                upstream = upstream.header(COOKIE, cookieHeader);
            }
            String originReferer = siteOrigin(request.uri());
            if (originReferer != null) {
                upstream = upstream.header(REFERER, originReferer);
            }
        }

        Flux<DataBuffer> body = upstream
            .retrieve()
            .bodyToFlux(DataBuffer.class);

        Attachment.AttachmentSpec spec = attachment.getSpec();
        Long size = (spec != null && spec.getSize() != null && spec.getSize() > 0)
            ? spec.getSize()
            : null;
        return buildDownloadResponse(attachment, size, body);
    }

    private Mono<ServerResponse> buildDownloadResponse(
        Attachment attachment,
        Long contentLength,
        Flux<DataBuffer> body
    ) {
        Attachment.AttachmentSpec spec = attachment.getSpec();
        String filename = spec != null ? spec.getDisplayName() : null;
        if (filename == null || filename.isBlank()) {
            filename = attachment.getMetadata().getName();
        }

        ServerResponse.BodyBuilder response = ServerResponse.ok();
        response.header(
            CONTENT_DISPOSITION,
            ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8)
                .build()
                .toString()
        );
        response.header(CACHE_CONTROL, "private, no-store");
        response.header("X-Content-Type-Options", "nosniff");

        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        if (spec != null && spec.getMediaType() != null && !spec.getMediaType().isBlank()) {
            try {
                mediaType = MediaType.parseMediaType(spec.getMediaType());
            } catch (IllegalArgumentException ignored) {
            }
        }
        response.contentType(mediaType);

        if (contentLength != null && contentLength > 0) {
            response.contentLength(contentLength);
        }

        return response.body(body, DataBuffer.class);
    }

    static boolean isSameOrigin(URI requestUri, URI targetUri) {
        if (requestUri == null || targetUri == null) {
            return false;
        }
        if (!targetUri.isAbsolute()) {
            return true;
        }
        return Objects.equals(requestUri.getScheme(), targetUri.getScheme())
            && Objects.equals(requestUri.getHost(), targetUri.getHost())
            && effectivePort(requestUri) == effectivePort(targetUri);
    }

    static String siteOrigin(URI uri) {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
            return null;
        }
        int port = uri.getPort();
        if (port == -1 || port == defaultPort(uri.getScheme())) {
            return uri.getScheme() + "://" + uri.getHost() + "/";
        }
        return uri.getScheme() + "://" + uri.getHost() + ":" + port + "/";
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() != -1 ? uri.getPort() : defaultPort(uri.getScheme());
    }

    private static int defaultPort(String scheme) {
        if ("https".equalsIgnoreCase(scheme)) {
            return 443;
        }
        if ("http".equalsIgnoreCase(scheme)) {
            return 80;
        }
        return -1;
    }
}
