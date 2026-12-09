package com.mediaimporter.source;

import com.mediaimporter.config.AppProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;

@Component
public class TorrentFetcher {

    private final HttpClient httpClient;
    private final AppProperties.Source source;

    public TorrentFetcher(AppProperties properties) {
        this.source = properties.source();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.source().fetchTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public byte[] fetch(URI initial) {
        URI uri = initial;
        for (int redirects = 0; redirects <= source.maxRedirects(); redirects++) {
            NetworkGuard.resolvePublic(uri.getHost(), source.allowPrivateAddresses());
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(source.fetchTimeout())
                    .header("User-Agent", "media-importer/1.0")
                    .header("Accept", "application/x-bittorrent, application/octet-stream, */*")
                    .GET()
                    .build();
            HttpResponse<InputStream> response;
            try {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SourceValidationException("Torrent download was interrupted");
            } catch (IOException e) {
                throw new SourceValidationException("Could not download torrent: connection failed");
            }

            int status = response.statusCode();
            try (InputStream body = response.body()) {
                if (status >= 300 && status < 400) {
                    String location = response.headers().firstValue("Location").orElse(null);
                    if (location == null || location.isBlank()) {
                        throw new SourceValidationException("Torrent redirect did not include a Location header");
                    }
                    URI next = uri.resolve(location.strip());
                    URI normalised = MagnetLink.parseHttpUri(next.toString());
                    String scheme = normalised.getScheme().toLowerCase(Locale.ROOT);
                    if (scheme.equals("http") && !source.allowHttp()) {
                        throw new SourceValidationException("Torrent redirect downgraded to plain HTTP");
                    }
                    uri = normalised;
                    continue;
                }
                if (status != 200) {
                    throw new SourceValidationException(
                            "Could not download torrent: HTTP " + status + " from " + uri.getHost());
                }
                return readLimited(body, source.maxTorrentBytes());
            } catch (IOException e) {
                throw new SourceValidationException("Could not read torrent download");
            }
        }
        throw new SourceValidationException("Torrent URL exceeded the redirect limit");
    }

    private static byte[] readLimited(InputStream body, long maxBytes) throws IOException {
        byte[] data = body.readNBytes((int) Math.min(Integer.MAX_VALUE, maxBytes + 1));
        if (data.length == 0) {
            throw new SourceValidationException("Downloaded torrent file is empty");
        }
        if (data.length > maxBytes) {
            throw new SourceValidationException("Torrent file exceeds the configured size limit");
        }
        // A bencoded metainfo file is a dictionary, i.e. starts with 'd' and ends with 'e'.
        if (data[0] != 'd' || data[data.length - 1] != 'e') {
            throw new SourceValidationException("Downloaded file is not a valid .torrent file");
        }
        return data;
    }

    static Duration apiTimeout(AppProperties.Source source) {
        return source.fetchTimeout();
    }
}
