package com.stonewu.fusion.service.ai.proxy;

import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Google 的上层 HttpRequest 也会自行跟随重定向，必须在交给 SDK 之前终止。 */
final class GoogleOutboundTransport extends HttpTransport {
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    private final OkHttpClient client;

    GoogleOutboundTransport(OkHttpClient client) {
        this.client = client;
    }

    @Override
    public boolean supportsMethod(String method) {
        return METHODS.contains(method);
    }

    @Override
    protected LowLevelHttpRequest buildRequest(String method, String url) {
        return new LowLevelHttpRequest() {
            private final Request.Builder request = new Request.Builder().url(url);
            private final OkHttpClient.Builder transport = client.newBuilder();

            @Override
            public void addHeader(String name, String value) {
                request.addHeader(name, value);
            }

            @Override
            public void setTimeout(int connectTimeout, int readTimeout) {
                transport.connectTimeout(connectTimeout, TimeUnit.MILLISECONDS)
                        .readTimeout(readTimeout, TimeUnit.MILLISECONDS);
            }

            @Override
            public void setWriteTimeout(int writeTimeout) {
                transport.writeTimeout(writeTimeout, TimeUnit.MILLISECONDS);
            }

            @Override
            public LowLevelHttpResponse execute() throws IOException {
                RequestBody body = null;
                if (getStreamingContent() != null) {
                    if (getContentEncoding() != null) {
                        request.header("Content-Encoding", getContentEncoding());
                    }
                    body = new RequestBody() {
                        @Override
                        public MediaType contentType() {
                            return getContentType() == null ? null : MediaType.parse(getContentType());
                        }

                        @Override
                        public long contentLength() {
                            return getContentLength();
                        }

                        @Override
                        public boolean isOneShot() {
                            return true;
                        }

                        @Override
                        public void writeTo(BufferedSink sink) throws IOException {
                            getStreamingContent().writeTo(sink.outputStream());
                        }
                    };
                } else if (Set.of("POST", "PUT", "PATCH").contains(method)) {
                    body = RequestBody.create(new byte[0], null);
                }
                var response = transport.build().newCall(request.method(method, body).build()).execute();
                if (response.code() >= 300 && response.code() < 400) {
                    response.close();
                    throw new IOException("Google 服务返回了不允许的重定向");
                }
                return new GoogleResponse(response);
            }
        };
    }

    private static final class GoogleResponse extends LowLevelHttpResponse {
        private final Response response;

        private GoogleResponse(Response response) {
            this.response = response;
        }

        @Override
        public InputStream getContent() {
            return response.body().byteStream();
        }

        @Override
        public String getContentEncoding() {
            return response.header("Content-Encoding");
        }

        @Override
        public long getContentLength() {
            return response.body().contentLength();
        }

        @Override
        public String getContentType() {
            return response.header("Content-Type");
        }

        @Override
        public String getStatusLine() {
            return "HTTP " + response.code();
        }

        @Override
        public int getStatusCode() {
            return response.code();
        }

        @Override
        public String getReasonPhrase() {
            return response.message();
        }

        @Override
        public int getHeaderCount() {
            return response.headers().size();
        }

        @Override
        public String getHeaderName(int index) {
            return response.headers().name(index);
        }

        @Override
        public String getHeaderValue(int index) {
            return response.headers().value(index);
        }

        @Override
        public void disconnect() {
            response.close();
        }
    }
}
