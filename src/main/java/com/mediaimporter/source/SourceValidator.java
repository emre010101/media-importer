package com.mediaimporter.source;

import com.mediaimporter.common.Redactor;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.SourceType;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;

@Component
public class SourceValidator {

    private final AppProperties properties;

    public SourceValidator(AppProperties properties) {
        this.properties = properties;
    }

    public SourceInfo validate(String rawSource) {
        if (rawSource == null || rawSource.isBlank()) {
            throw new SourceValidationException("A magnet link or torrent URL is required");
        }
        String source = rawSource.strip();
        if (source.length() > 16_384) {
            throw new SourceValidationException("Source is too long");
        }
        if (source.indexOf('\0') >= 0 || source.indexOf('\r') >= 0 || source.indexOf('\n') >= 0) {
            throw new SourceValidationException("Source contains invalid control characters");
        }

        if (MagnetLink.looksLikeMagnet(source)) {
            MagnetLink magnet = MagnetLink.parse(source);
            return new SourceInfo(source, SourceType.MAGNET,
                    "magnet:?xt=urn:btih:" + magnet.hash(), magnet.hash());
        }

        if (MagnetLink.looksLikeHttp(source)) {
            URI uri = MagnetLink.parseHttpUri(source);
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            if (scheme.equals("http") && !properties.source().allowHttp()) {
                throw new SourceValidationException(
                        "Plain HTTP torrent URLs are disabled; use HTTPS or enable ALLOW_HTTP_TORRENT_URLS");
            }
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new SourceValidationException("Only http and https torrent URLs are supported");
            }
            return new SourceInfo(source, SourceType.TORRENT_URL,
                    Redactor.source(source), null);
        }

        throw new SourceValidationException(
                "Only magnet links and http(s) .torrent URLs are supported");
    }
}
