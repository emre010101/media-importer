package com.mediaimporter.transmission;

import com.mediaimporter.common.Redactor;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.source.TorrentPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class TransmissionRpcClient implements TransmissionClient {

    private static final Logger log = LoggerFactory.getLogger(TransmissionRpcClient.class);
    private static final String SESSION_HEADER = "X-Transmission-Session-Id";

    private final RestClient restClient;
    private final AppProperties.Transmission config;
    private final AtomicLong requestIds = new AtomicLong();
    private volatile String sessionId;

    public TransmissionRpcClient(AppProperties properties) {
        this.config = properties.transmission();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(config.connectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(config.readTimeout());
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public SessionInfo sessionGet() {
        RpcSessionGetResponse response = call("session_get", Map.of(), RpcSessionGetResponse.class);
        if (response.result() == null) {
            throw new TransmissionException(TransmissionException.Kind.INVALID_RESPONSE,
                    "Transmission returned an empty session");
        }
        return response.result();
    }

    @Override
    public void configureSession(String downloadDir, String incompleteDir) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("download_dir", downloadDir);
        settings.put("incomplete_dir", incompleteDir);
        settings.put("incomplete_dir_enabled", true);
        settings.put("rename_partial_files", true);
        settings.put("start_added_torrents", true);
        settings.put("trash_original_torrent_files", false);
        call("session_set", settings, RpcSimpleResponse.class);
        log.info("Configured Transmission session directories");
    }

    @Override
    public List<TorrentInfo> getTorrents(List<String> hashes) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (hashes != null && !hashes.isEmpty()) {
            params.put("ids", hashes);
        }
        params.put("fields", TorrentFields.REQUESTED);
        RpcTorrentGetResponse response = call("torrent_get", params, RpcTorrentGetResponse.class);
        if (response.result() == null) {
            throw new TransmissionException(TransmissionException.Kind.INVALID_RESPONSE,
                    "Transmission returned no torrent result");
        }
        return response.result().torrents();
    }

    @Override
    public TorrentAddResult add(TorrentPayload payload, String downloadDir) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (payload.magnet() != null) {
            params.put("filename", payload.magnet());
        } else {
            params.put("metainfo", payload.metainfoBase64());
        }
        params.put("download_dir", downloadDir);
        params.put("paused", false);
        params.put("labels", List.of("media-importer"));
        RpcTorrentAddResponse response = call("torrent_add", params, RpcTorrentAddResponse.class);
        if (response.result() == null || response.result().torrent() == null) {
            throw new TransmissionException(TransmissionException.Kind.INVALID_RESPONSE,
                    "Transmission did not return the added torrent");
        }
        return response.result();
    }

    @Override
    public void start(String hash) {
        call("torrent_start", ids(hash), RpcSimpleResponse.class);
    }

    @Override
    public void stop(String hash) {
        call("torrent_stop", ids(hash), RpcSimpleResponse.class);
    }

    @Override
    public boolean ensureStopped(String hash, Duration timeout) {
        stop(hash);
        long timeoutNanos = timeout == null ? 0 : Math.max(0, timeout.toNanos());
        long deadline = System.nanoTime() + timeoutNanos;
        long waitMillis = 250;
        while (true) {
            TorrentInfo found = null;
            for (TorrentInfo torrent : getTorrents(List.of(hash))) {
                if (hash.equalsIgnoreCase(torrent.hashString())) {
                    found = torrent;
                    break;
                }
            }
            if (found == null || found.status() == 0) {
                return true;
            }
            if (System.nanoTime() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(waitMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            waitMillis = Math.min(2_000, waitMillis * 2);
        }
    }

    @Override
    public void remove(String hash, boolean deleteLocalData) {
        Map<String, Object> params = new LinkedHashMap<>(ids(hash));
        params.put("delete_local_data", deleteLocalData);
        call("torrent_remove", params, RpcSimpleResponse.class);
    }

    private static Map<String, Object> ids(String hash) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("ids", List.of(hash));
        return params;
    }

    private <T extends RpcResponse> T call(String method, Map<String, Object> params, Class<T> responseType) {
        long id = requestIds.incrementAndGet();
        RpcRequest request = RpcRequest.of(id, method, params);
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                T response = restClient.post()
                        .uri(config.rpcUrl())
                        .contentType(MediaType.APPLICATION_JSON)
                        .headers(headers -> {
                            if (sessionId != null) {
                                headers.set(SESSION_HEADER, sessionId);
                            }
                            if (config.username() != null && !config.username().isBlank()) {
                                headers.setBasicAuth(config.username(),
                                        config.password() == null ? "" : config.password());
                            }
                        })
                        .body(request)
                        .retrieve()
                        .body(responseType);
                if (response == null) {
                    throw new TransmissionException(TransmissionException.Kind.INVALID_RESPONSE,
                            "Transmission returned an empty response");
                }
                if (response.error() != null) {
                    String message = response.error().message() == null
                            ? "RPC error " + response.error().code()
                            : response.error().message();
                    throw new TransmissionException(TransmissionException.Kind.RPC_ERROR,
                            "Transmission RPC error: " + Redactor.message(message));
                }
                log.debug("Transmission RPC {} succeeded", method);
                return response;
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                if (status == 409 && attempt == 0) {
                    String updated = e.getResponseHeaders() == null
                            ? null
                            : e.getResponseHeaders().getFirst(SESSION_HEADER);
                    if (updated != null && !updated.isBlank()) {
                        sessionId = updated;
                        log.debug("Refreshed Transmission session id after HTTP 409");
                        continue;
                    }
                }
                if (status == 401 || status == 403) {
                    throw new TransmissionException(TransmissionException.Kind.AUTHENTICATION,
                            "Transmission rejected the RPC credentials (HTTP " + status + ")");
                }
                throw new TransmissionException(TransmissionException.Kind.UNAVAILABLE,
                        "Transmission RPC unavailable (HTTP " + status + ")");
            } catch (ResourceAccessException e) {
                if (isTimeout(e)) {
                    throw new TransmissionException(TransmissionException.Kind.TIMEOUT,
                            "Transmission RPC timed out", e);
                }
                throw new TransmissionException(TransmissionException.Kind.UNAVAILABLE,
                        "Could not connect to Transmission RPC", e);
            } catch (TransmissionException e) {
                throw e;
            } catch (RestClientException e) {
                throw new TransmissionException(TransmissionException.Kind.INVALID_RESPONSE,
                        "Transmission returned a response that could not be parsed", e);
            }
        }
        throw new TransmissionException(TransmissionException.Kind.INVALID_RESPONSE,
                "Transmission session negotiation failed");
    }

    private static boolean isTimeout(ResourceAccessException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException
                    || cause instanceof SocketTimeoutException
                    || cause instanceof TimeoutException) {
                return true;
            }
            if (cause.getMessage() != null && cause.getMessage().toLowerCase().contains("timed out")) {
                return true;
            }
        }
        return false;
    }
}
