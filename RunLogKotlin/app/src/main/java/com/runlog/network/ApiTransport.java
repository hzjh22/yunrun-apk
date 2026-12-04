package com.runlog.network;

import java.util.Map;

public interface ApiTransport {

    final class TransportResponse {
        public final int statusCode;
        public final String body;

        public TransportResponse(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body == null ? "" : body;
        }
    }

    TransportResponse execute(
            String url,
            String body,
            Map<String, String> headers,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception;
}
