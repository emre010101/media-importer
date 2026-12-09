package com.mediaimporter.api;

import com.mediaimporter.jellyfin.JellyfinImage;
import com.mediaimporter.jellyfin.JellyfinIntegrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;

/**
 * Optional, disabled-safe access to the Jellyfin instance. The API key never
 * leaves the backend; poster bytes are proxied through this controller so the
 * browser never talks to Jellyfin with admin credentials.
 */
@RestController
@RequestMapping("/api/v1/jellyfin")
@Validated
public class JellyfinController {

    private final JellyfinIntegrationService jellyfin;

    public JellyfinController(JellyfinIntegrationService jellyfin) {
        this.jellyfin = jellyfin;
    }

    @GetMapping("/status")
    @Operation(summary = "Report whether the optional Jellyfin integration is enabled and reachable")
    public JellyfinIntegrationService.Status status() {
        return jellyfin.status();
    }

    @PostMapping("/scan")
    @Operation(summary = "Request a debounced Jellyfin library scan")
    @ApiResponse(responseCode = "202", description = "Scan request accepted")
    public ResponseEntity<JellyfinIntegrationService.ScanResponse> scan() {
        return ResponseEntity.accepted().body(jellyfin.requestScan());
    }

    @PostMapping("/library/scan")
    @Operation(summary = "Request a debounced Jellyfin library scan (alias)")
    @ApiResponse(responseCode = "202", description = "Scan request accepted")
    public ResponseEntity<JellyfinIntegrationService.ScanResponse> libraryScan() {
        return scan();
    }

    @GetMapping("/library")
    @Operation(summary = "List movies through the backend (poster URLs point back to this API)")
    public List<JellyfinIntegrationService.LibraryItem> library(
            @RequestParam(required = false) @Size(max = 200) String q,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int limit
    ) {
        return jellyfin.library(q, limit);
    }

    @GetMapping("/libraries")
    @Operation(summary = "List Jellyfin libraries/drives")
    public List<JellyfinIntegrationService.LibraryItem> libraries() {
        return jellyfin.libraries();
    }

    @GetMapping("/movies/{itemId}")
    @Operation(summary = "Get details for a single Jellyfin movie item")
    public JellyfinIntegrationService.ItemDetails movieDetails(
            @PathVariable @Pattern(regexp = "[0-9a-fA-F]{32}") String itemId
    ) {
        return jellyfin.itemDetails(itemId);
    }

    @GetMapping("/sessions")
    @Operation(summary = "List active Jellyfin playback sessions")
    public List<JellyfinIntegrationService.SessionInfo> sessions() {
        return jellyfin.sessions();
    }

    @GetMapping("/items/{itemId}/poster")
    @Operation(summary = "Proxy a Jellyfin poster image without exposing the API key")
    public ResponseEntity<byte[]> poster(
            @PathVariable @Pattern(regexp = "[0-9a-fA-F]{32}") String itemId,
            @RequestParam(defaultValue = "300") @Min(16) @Max(800) int width
    ) {
        JellyfinImage image = jellyfin.poster(itemId, width);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .header(HttpHeaders.CACHE_CONTROL,
                        CacheControl.maxAge(Duration.ofHours(1)).cachePrivate().getHeaderValue())
                .header("X-Content-Type-Options", "nosniff")
                .body(image.content());
    }
}
