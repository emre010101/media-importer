package com.mediaimporter.source;

import com.mediaimporter.catalog.ProwlarrClient;
import com.mediaimporter.job.SourceType;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Base64;

@Component
public class SourceResolver {

    private final TorrentFetcher fetcher;
    private final ProwlarrClient prowlarr;

    public SourceResolver(TorrentFetcher fetcher, ProwlarrClient prowlarr) {
        this.fetcher = fetcher;
        this.prowlarr = prowlarr;
    }

    public TorrentPayload resolve(SourceInfo source) {
        if (source.type() == SourceType.MAGNET) {
            MagnetLink magnet = MagnetLink.parse(source.raw());
            return TorrentPayload.magnet(magnet.raw(), magnet.hash());
        }
        if (source.type() == SourceType.PROWLARR) return prowlarr.resolve(source.raw());
        byte[] metainfo = fetcher.fetch(URI.create(source.raw()));
        return TorrentPayload.metainfo(Base64.getEncoder().encodeToString(metainfo));
    }
}
