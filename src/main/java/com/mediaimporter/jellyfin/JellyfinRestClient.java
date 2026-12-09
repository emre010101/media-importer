package com.mediaimporter.jellyfin;

import com.mediaimporter.common.Redactor;
import com.mediaimporter.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

@Component
public class JellyfinRestClient implements JellyfinClient {

    private static final Logger log = LoggerFactory.getLogger(JellyfinRestClient.class);
    private static final Pattern ITEM_ID = Pattern.compile("[0-9a-fA-F]{32}");
    private static final String TOKEN_HEADER = "X-Emby-Token";
    private static final Set<String> SAFE_IMAGE_TYPES = Set.of(
            MediaType.IMAGE_JPEG_VALUE,
            MediaType.IMAGE_PNG_VALUE,
            "image/webp",
            "image/gif");

    private final RestClient restClient;
    private final AppProperties.Jellyfin config;
    private final String baseUrl;

    public JellyfinRestClient(AppProperties properties) {
        this.config = properties.jellyfin();
        this.baseUrl = stripTrailingSlash(config.baseUrl());
        Duration connectTimeout = Duration.ofSeconds(config.connectTimeoutSeconds());
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(config.readTimeoutSeconds()));
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public JellyfinSystemInfo systemInfo() {
        ensureConfigured();
        try {
            JellyfinSystemInfo info = restClient.get()
                    .uri(baseUrl + "/System/Info")
                    .headers(headers -> {
                        headers.set(TOKEN_HEADER, config.apiKey());
                        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                    })
                    .retrieve()
                    .body(JellyfinSystemInfo.class);
            if (info == null) {
                throw new JellyfinException(JellyfinException.Kind.INVALID_RESPONSE,
                        "Jellyfin returned an empty system info response");
            }
            return info;
        } catch (JellyfinException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate("system info", e);
        }
    }

    @Override
    public void refreshLibrary() {
        ensureConfigured();
        try {
            restClient.post()
                    .uri(baseUrl + "/Library/Refresh")
                    .headers(headers -> headers.set(TOKEN_HEADER, config.apiKey()))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Requested a Jellyfin library refresh");
        } catch (JellyfinException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate("library refresh", e);
        }
    }

    @Override
    public List<JellyfinItem> findMovies(String searchTerm, int limit) {
        ensureConfigured();
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl + "/Items")
                .queryParam("Recursive", true)
                .queryParam("IncludeItemTypes", "Movie")
                .queryParam("Fields", "ProductionYear")
                .queryParam("ImageTypeLimit", 1)
                .queryParam("EnableImageTypes", "Primary")
                .queryParam("SortBy", "DateCreated")
                .queryParam("SortOrder", "Descending")
                .queryParam("Limit", limit);
        if (searchTerm != null && !searchTerm.isBlank()) {
            builder.queryParam("SearchTerm", searchTerm.strip());
        }
        URI uri = builder.build().encode().toUri();
        try {
            JellyfinItemPage page = restClient.get()
                    .uri(uri)
                    .headers(headers -> {
                        headers.set(TOKEN_HEADER, config.apiKey());
                        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                    })
                    .retrieve()
                    .body(JellyfinItemPage.class);
            return page == null ? List.of() : page.itemsOrEmpty();
        } catch (JellyfinException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate("library search", e);
        }
    }

    @Override
    public List<JellyfinLibrary> listLibraries() {
        ensureConfigured();
        try {
            JellyfinLibraryPage page = restClient.get()
                    .uri(baseUrl + "/Library/VirtualDrives")
                    .headers(headers -> {
                        headers.set(TOKEN_HEADER, config.apiKey());
                        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                    })
                    .retrieve()
                    .body(JellyfinLibraryPage.class);
            return page == null ? List.of() : page.itemsOrEmpty();
        } catch (JellyfinException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate("library listing", e);
        }
    }

    @Override
    public JellyfinItemDetails getItem(String itemId) {
        ensureConfigured();
        if (itemId == null || !ITEM_ID.matcher(itemId).matches()) {
            throw new JellyfinException(JellyfinException.Kind.NOT_FOUND, "Unknown Jellyfin item");
        }
        try {
            JellyfinItemDetails details = restClient.get()
                    .uri(baseUrl + "/Items/" + itemId)
                    .headers(headers -> {
                        headers.set(TOKEN_HEADER, config.apiKey());
                        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                    })
                    .retrieve()
                    .body(JellyfinItemDetails.class);
            if (details == null) {
                throw new JellyfinException(JellyfinException.Kind.NOT_FOUND,
                        "Jellyfin item not found");
            }
            return details;
        } catch (JellyfinException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate("item details", e);
        }
    }

    @Override
    public List<JellyfinSession> listSessions() {
        ensureConfigured();
        try {
            JellyfinSessionPage page = restClient.get()
                    .uri(baseUrl + "/Sessions")
                    .headers(headers -> {
                        headers.set(TOKEN_HEADER, config.apiKey());
                        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                    })
                    .retrieve()
                    .body(JellyfinSessionPage.class);
            return page == null ? List.of() : page.itemsOrEmpty();
        } catch (JellyfinException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate("session listing", e);
        }
    }

    @Override
    public JellyfinImage primaryImage(String itemId, int maxWidth) {
        ensureConfigured();
        if (itemId == null || !ITEM_ID.matcher(itemId).matches()) {
            throw new JellyfinException(JellyfinException.Kind.NOT_FOUND, "Unknown Jellyfin item");
        }
        int width = Math.max(1, Math.min(maxWidth, 800));
        URI uri = UriComponentsBuilder.fromUriString(baseUrl + "/Items/" + itemId + "/Images/Primary")
                .queryParam("maxWidth", width)
                .queryParam("quality", 80)
                .build()
                .toUri();
        try {
            return restClient.get()
                    .uri(uri)
                    .headers(headers -> headers.set(TOKEN_HEADER, config.apiKey()))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 401 || status == 403) {
                            throw new JellyfinException(JellyfinException.Kind.UNAUTHORIZED,
                                    "Jellyfin rejected the configured API key (HTTP " + status + ")");
                        }
                        if (status == 404) {
                            throw new JellyfinException(JellyfinException.Kind.NOT_FOUND,
                                    "Jellyfin has no poster for this item");
                        }
                        if (status < 200 || status >= 300) {
                            throw new JellyfinException(JellyfinException.Kind.UNAVAILABLE,
                                    "Jellyfin poster request failed (HTTP " + status + ")");
                        }
                        byte[] body = readBounded(response.getBody(), config.maxPosterBytes());
                        if (body.length == 0) {
                            throw new JellyfinException(JellyfinException.Kind.NOT_FOUND,
                                    "Jellyfin has no poster for this item");
                        }
                        MediaType contentType = response.getHeaders().getContentType();
                        String type = MediaType.IMAGE_JPEG_VALUE;
                        if (contentType != null) {
                            String candidate = (contentType.getType() + "/" + contentType.getSubtype())
                                    .toLowerCase(java.util.Locale.ROOT);
                            if (SAFE_IMAGE_TYPES.contains(candidate)) {
                                type = candidate;
                            }
                        }
                        return new JellyfinImage(body, type);
                    });
        } catch (JellyfinException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate("poster fetch", e);
        }
    }

    /**
     * Reads the response with a hard limit so a misbehaving or compromised
     * Jellyfin cannot make the importer buffer an unbounded image in memory.
     */
    private static byte[] readBounded(InputStream body, long maxBytes) throws IOException {
        if (body == null) {
            return new byte[0];
        }
        long limit = Math.max(0, maxBytes);
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(limit, 64 * 1024));
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = body.read(buffer)) != -1) {
            total += read;
            if (total > limit) {
                throw new JellyfinException(JellyfinException.Kind.INVALID_RESPONSE,
                        "Jellyfin poster exceeded the configured size limit");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private void ensureConfigured() {
        if (!config.integrationEnabled()) {
            throw new JellyfinException(JellyfinException.Kind.DISABLED,
                    "Jellyfin integration is disabled");
        }
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            throw new JellyfinException(JellyfinException.Kind.NOT_CONFIGURED,
                    "Jellyfin integration has no API key configured");
        }
    }

    private JellyfinException translate(String operation, RuntimeException exception) {
        if (exception instanceof JellyfinException jellyfin) {
            return jellyfin;
        }
        if (exception instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            if (status == 401 || status == 403) {
                return new JellyfinException(JellyfinException.Kind.UNAUTHORIZED,
                        "Jellyfin rejected the configured API key (HTTP " + status + ")");
            }
            if (status == 404) {
                return new JellyfinException(JellyfinException.Kind.NOT_FOUND,
                        "Jellyfin resource not found during " + operation);
            }
            return new JellyfinException(JellyfinException.Kind.UNAVAILABLE,
                    "Jellyfin request failed during " + operation + " (HTTP " + status + ")");
        }
        if (exception instanceof ResourceAccessException access) {
            if (isTimeout(access)) {
                return new JellyfinException(JellyfinException.Kind.TIMEOUT,
                        "Jellyfin timed out during " + operation, access);
            }
            return new JellyfinException(JellyfinException.Kind.UNAVAILABLE,
                    "Could not reach Jellyfin during " + operation, access);
        }
        if (exception instanceof RestClientException) {
            return new JellyfinException(JellyfinException.Kind.INVALID_RESPONSE,
                    "Jellyfin returned an unreadable response during " + operation, exception);
        }
        log.debug("Unexpected Jellyfin client failure during {}", operation, exception);
        return new JellyfinException(JellyfinException.Kind.INVALID_RESPONSE,
                "Unexpected Jellyfin client failure during " + operation, exception);
    }

    private static boolean isTimeout(ResourceAccessException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException
                    || cause instanceof SocketTimeoutException
                    || cause instanceof TimeoutException) {
                return true;
            }
            if (cause.getMessage() != null
                    && cause.getMessage().toLowerCase(java.util.Locale.ROOT).contains("timed out")) {
                return true;
            }
        }
        return false;
    }

    private static String stripTrailingSlash(String value) {
        String result = value == null ? "" : value.strip();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    /** Visible for diagnostics without leaking the key. */
    public String redactedBaseUrl() {
        return Redactor.source(baseUrl);
    }
}
