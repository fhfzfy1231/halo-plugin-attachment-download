package team.foxbridge.attachmentdownload;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import run.halo.app.security.AdditionalWebFilter;

/**
 * Guards raw attachment access under {@code /upload/**}.
 *
 * <p>Halo serves uploaded attachments straight from static resource mappings, which means the
 * permalink exposed in the attachment library can be fetched by anyone without a session. The
 * {@code attachment-download} plugin's endpoint only protects the download button, so the same
 * file stays reachable through its raw URL.
 *
 * <p>This filter closes that gap: requests for downloadable file types are rejected unless the
 * request carries a Halo session cookie. Embeddable media (images, fonts, stylesheets and scripts)
 * stay public so that published posts, feeds and social cards keep rendering for anonymous
 * visitors.
 */
@Component
public class AttachmentAccessGuardWebFilter implements AdditionalWebFilter {

    /**
     * Logical order: run as early as possible, before static resource handling resolves the file.
     */
    private static final int ORDER = -100;

    private static final String UPLOAD_PREFIX = "/upload/";

    static final String INTERNAL_BYPASS_HEADER = "X-Attachment-Download-Internal";
    static final String INTERNAL_BYPASS_TOKEN = UUID.randomUUID().toString();

    /**
     * Session cookies Halo may issue. Spring Session defaults to {@code SESSION}; the plain
     * {@code JSESSIONID} is accepted as a fallback for deployments without Spring Session.
     */
    private static final List<String> SESSION_COOKIE_NAMES = List.of("SESSION", "JSESSIONID");

    /**
     * File types that must never be served anonymously.
     */
    private static final Set<String> PROTECTED_EXTENSIONS = Set.of(
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst",
        "sr2-mod", "mod", "jar", "exe", "msi", "apk", "ipa", "dmg", "iso", "bin",
        "psd", "ai", "sketch", "fig", "xd", "blend", "obj", "fbx", "stl", "max", "c4d",
        "flac", "wav", "aiff", "ape", "wma", "m4a",
        "mp3", "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm",
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "mobi",
        "txt", "md", "csv", "json", "xml", "yml", "yaml", "log", "sql", "db", "bak"
    );

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var path = exchange.getRequest().getPath().pathWithinApplication().value();
        if (!requiresAuthentication(path)) {
            return chain.filter(exchange);
        }
        if (hasValidInternalToken(exchange) || hasSessionCookie(exchange)) {
            return chain.filter(exchange);
        }
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().set("Cache-Control", "no-store");
        response.getHeaders().set("X-Content-Type-Options", "nosniff");
        return response.setComplete();
    }

    /**
     * Decides whether the given request path targets a protected attachment.
     */
    static boolean requiresAuthentication(String path) {
        if (path == null || !path.startsWith(UPLOAD_PREFIX)) {
            return false;
        }
        var extension = extensionOf(path);
        return extension != null && PROTECTED_EXTENSIONS.contains(extension);
    }

    /**
     * Extracts the lower-cased extension from a request path, ignoring query strings.
     *
     * @return the extension without the dot, or {@code null} when the path has none
     */
    static String extensionOf(String path) {
        var normalized = path;
        var queryIndex = normalized.indexOf('?');
        if (queryIndex >= 0) {
            normalized = normalized.substring(0, queryIndex);
        }
        var fragmentIndex = normalized.indexOf('#');
        if (fragmentIndex >= 0) {
            normalized = normalized.substring(0, fragmentIndex);
        }
        var lastSlash = normalized.lastIndexOf('/');
        var fileName = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
        var lastDot = fileName.lastIndexOf('.');
        if (lastDot <= 0 || lastDot == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(lastDot + 1).toLowerCase(Locale.ROOT);
    }

    static boolean hasValidInternalToken(ServerWebExchange exchange) {
        var token = exchange.getRequest().getHeaders().getFirst(INTERNAL_BYPASS_HEADER);
        return INTERNAL_BYPASS_TOKEN.equals(token);
    }

    private boolean hasSessionCookie(ServerWebExchange exchange) {
        var cookies = exchange.getRequest().getCookies();
        for (var name : SESSION_COOKIE_NAMES) {
            HttpCookie cookie = cookies.getFirst(name);
            if (cookie != null) {
                var value = cookie.getValue();
                if (value != null && !value.isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
