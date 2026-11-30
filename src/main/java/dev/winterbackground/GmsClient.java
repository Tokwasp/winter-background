package dev.winterbackground;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Component
class GmsClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(GmsClient.class);
    private static final int MAX_RESPONSE_SIZE = 52 * 1024 * 1024;
    private static final int MAX_ERROR_SIZE = 4096;
    private static final int MAX_LOG_VALUE_LENGTH = 240;
    private static final Pattern ERROR_IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_.-]{0,63}");
    private static final Pattern SENSITIVE_LOG_TEXT =
            Pattern.compile("(?i)Bearer\\s+[^\\s,;]+|data:[^\\s,]+,[^\\s]+|[a-zA-Z0-9+/_=-]{64,}");
    private final RestClient client;
    private final RestClient imageClient;
    private final ObjectMapper mapper;
    private final String key;
    private final String imageBase;
    private final String imageModel;
    private final String imageSize;
    private final String videoKey;
    private final boolean directGemini;
    private final String videoUrl;
    private final String videoModel;
    private final String videoAuth;
    private final boolean videoEnabled;

    GmsClient(ObjectMapper mapper,
              @Value("${winter.gms.key}") String key,
              @Value("${winter.gms.image-base-url}") String imageBase,
              @Value("${winter.gms.image-model}") String imageModel,
              @Value("${winter.gms.image-size}") String imageSize,
              @Value("${winter.gms.video-url}") String videoUrl,
              @Value("${winter.gms.video-model}") String videoModel,
              @Value("${winter.gms.video-auth}") String videoAuth,
              @Value("${winter.gms.video-enabled}") boolean videoEnabled,
              @Value("${winter.gemini.key}") String geminiKey,
              @Value("${winter.gemini.video-url}") String geminiVideoUrl,
              @Value("${winter.gemini.video-model}") String geminiVideoModel) {
        this.mapper = mapper.copy();
        this.mapper.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxStringLength(MAX_RESPONSE_SIZE).build());
        this.key = key.strip();
        this.imageBase = imageBase.replaceFirst("/+$", "");
        this.imageModel = imageModel;
        this.imageSize = imageSize;
        this.directGemini = !geminiKey.isBlank();
        this.videoKey = directGemini ? geminiKey.strip() : this.key;
        this.videoUrl = (directGemini ? geminiVideoUrl : videoUrl).strip().replaceFirst("/+$", "");
        this.videoModel = (directGemini ? geminiVideoModel : videoModel).strip();
        this.videoAuth = directGemini ? "google-header" : videoAuth;
        this.videoEnabled = videoEnabled;
        if (!List.of("bearer", "google-header").contains(this.videoAuth)) {
            throw new IllegalArgumentException("GMS_VIDEO_AUTH: bearer or google-header required");
        }
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMinutes(4));
        this.client = RestClient.builder().requestFactory(factory).build();
        // Keep an explicit body length when sending image requests through GMS.
        this.imageClient = client.mutate()
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setContentLength(body.length);
                    return execution.execute(request, body);
                })
                .build();
        LOGGER.info("[GMS] startup imageEditTransport=json imageModel={} imageSize={} keyConfigured={}",
                safeLogValue(imageModel), safeLogValue(imageSize), !this.key.isEmpty());
        if (available("video")) {
            LOGGER.info("[{}] startup videoModel={}", providerName("video"), safeLogValue(this.videoModel));
        }
    }

    boolean available(String format) {
        if (format.equals("video")) {
            return videoEnabled && !videoKey.isEmpty() && !videoModel.isEmpty();
        }
        return !key.isEmpty();
    }

    String providerName(String format) {
        return format.equals("video") && directGemini ? "Gemini API" : "GMS";
    }

    Media generate(WallpaperRequest request) {
        try {
            return request.format().equals("video") ? generateVideo(request) : generateImage(request);
        } catch (RestClientException exception) {
            String provider = providerName(request.format());
            LOGGER.warn("[{}] connection failed format={} exception={}", provider, request.format(),
                    exception.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, provider + " 호출을 완료하지 못했어요. 연결 상태와 사용 내역을 확인해 주세요.");
        }
    }

    private Media generateImage(WallpaperRequest request) {
        var photo = request.photo();
        var endpoint = photo == null ? "/images/generations" : "/images/edits";
        var body = new LinkedHashMap<String, Object>(Map.of(
                "model", imageModel, "prompt", request.modelPrompt(), "n", 1, "size", imageSize));
        if (photo != null) {
            String imageUrl = "data:" + photo.mimeType() + ";base64,"
                    + Base64.getEncoder().encodeToString(photo.bytes());
            body.put("images", List.of(Map.of("image_url", imageUrl)));
        }
        LOGGER.info("[GMS] request endpoint={} transport=json model={} size={} photoType={} photoBytes={}",
                endpoint, safeLogValue(imageModel), safeLogValue(imageSize),
                photo == null ? "-" : photo.mimeType(), photo == null ? 0 : photo.bytes().length);
        var result = exchange(imageClient.post().uri(URI.create(imageBase + endpoint))
                        .contentType(MediaType.APPLICATION_JSON).headers(headers -> headers.setBearerAuth(key)).body(body),
                endpoint, imageModel, imageSize, request);
        return decode(result.path("data").path(0).path("b64_json").asText(), MediaType.IMAGE_PNG);
    }

    private Media generateVideo(WallpaperRequest request) {
        var text = Map.of("type", "text", "text", request.modelPrompt());
        var photo = request.photo();
        var input = photo == null ? List.of(text) : List.of(
                Map.of("type", "image", "mime_type", photo.mimeType(),
                        "data", Base64.getEncoder().encodeToString(photo.bytes())), text);
        var body = Map.of("model", videoModel, "input", input, "store", false,
                "response_format", Map.of("type", "video", "aspect_ratio", "16:9",
                        "resolution", request.resolution(), "duration", "6s"));
        var result = exchange(client.post().uri(URI.create(videoUrl)).contentType(MediaType.APPLICATION_JSON)
                .headers(headers -> {
                    headers.set("Api-Revision", "2026-05-20");
                    if (videoAuth.equals("google-header")) {
                        headers.set("x-goog-api-key", videoKey);
                    } else {
                        headers.setBearerAuth(videoKey);
                    }
                }).body(body), "영상 생성", videoModel, request.resolution(), request);
        for (var step : result.path("steps")) {
            if ("model_output".equals(step.path("type").asText())) {
                for (var part : step.path("content")) {
                    if ("video".equals(part.path("type").asText()) && part.path("data").isTextual()) {
                        return decode(part.path("data").asText(), MediaType.valueOf("video/mp4"));
                    }
                }
            }
        }
        throw invalidOutput(providerName("video") + " 응답에서 MP4를 찾지 못했어요.");
    }

    private JsonNode exchange(RestClient.RequestHeadersSpec<?> request, String operation,
                              String model, String size, WallpaperRequest wallpaper) {
        String provider = providerName(wallpaper.format());
        return request.exchange((sent, response) -> {
            int status = response.getStatusCode().value();
            if (status < 200 || status >= 300) {
                var error = readProviderError(response);
                logProviderError(provider, status, operation, model, size, wallpaper, sent.getHeaders(), response.getHeaders(), error);
                throw switch (status) {
                    case 400 -> invalidOutput(provider + " 요청이 거절됐어요. (" + provider + " 400 / " + operation
                            + errorIdentifier(error, "code") + errorIdentifier(error, "param") + ")");
                    case 401, 403 -> new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                            provider + " 인증 또는 모델 권한을 확인해 주세요. (" + provider + " " + status + ")");
                    case 404, 405, 501 -> invalidOutput(provider + "에서 API 경로 또는 모델을 찾을 수 없어요. (" + provider + " " + status + ")");
                    case 429 -> new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, provider + " 사용량 한도에 도달했어요.");
                    default -> invalidOutput(provider + " 생성 요청을 처리하지 못했어요. (" + provider + " " + status + ")");
                };
            }
            LOGGER.info("[{}] response status={} endpoint={}", provider, status, operation);
            byte[] body = response.getBody().readNBytes(MAX_RESPONSE_SIZE + 1);
            if (body.length > MAX_RESPONSE_SIZE) {
                throw invalidOutput("생성 결과가 너무 커요. 더 낮은 해상도를 선택해 주세요.");
            }
            JsonNode data = mapper.readTree(body);
            if (data == null) {
                throw invalidOutput(provider + "에서 빈 응답을 받았어요.");
            }
            return data;
        });
    }

    private JsonNode readProviderError(ClientHttpResponse response) {
        try {
            var bytes = response.getBody().readNBytes(MAX_ERROR_SIZE + 1);
            if (bytes.length == 0 || bytes.length > MAX_ERROR_SIZE) {
                return NullNode.getInstance();
            }
            var type = response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE);
            if (type != null && type.toLowerCase(Locale.ROOT).startsWith(MediaType.TEXT_PLAIN_VALUE)) {
                return TextNode.valueOf(new String(bytes, StandardCharsets.UTF_8));
            }
            var root = mapper.readTree(bytes);
            if (root == null) {
                return NullNode.getInstance();
            }
            var nested = root.path("error");
            return nested.isObject() || (nested.isTextual() && !root.has("message")) ? nested : root;
        } catch (IOException ignored) {
            return NullNode.getInstance();
        }
    }

    private void logProviderError(String provider, int status, String operation, String model, String size,
                                  WallpaperRequest wallpaper, HttpHeaders requestHeaders,
                                  HttpHeaders responseHeaders, JsonNode error) {
        var photo = wallpaper.photo();
        var requestType = requestHeaders.getContentType();
        String message = error.isTextual() ? error.asText()
                : error.path("message").asText(error.path("detail").asText(""));
        if (isHtml(error) || message.stripLeading().startsWith("<")) {
            message = "Upstream HTML error page";
        }
        message = message.replace(wallpaper.modelPrompt(), "[redacted]");
        if (!wallpaper.prompt().isEmpty()) {
            message = message.replace(wallpaper.prompt(), "[redacted]");
        }
        LOGGER.warn("[{}] status={} endpoint={} model={} size={} requestType={} contentLength={} "
                        + "photoType={} photoBytes={} responseType={} requestId={} providerCode={} "
                        + "providerParam={} upstreamHtml={} providerMessage={}",
                provider, status, operation, safeLogValue(model), safeLogValue(size),
                requestType == null ? "-" : requestType.getType() + "/" + requestType.getSubtype(),
                requestHeaders.getContentLength(), photo == null ? "-" : photo.mimeType(),
                photo == null ? 0 : photo.bytes().length,
                safeLogValue(responseHeaders.getFirst(HttpHeaders.CONTENT_TYPE)),
                safeLogValue(responseHeaders.getFirst("x-request-id")),
                safeLogValue(error.path("code").asText("")),
                safeLogValue(error.path("param").asText("")), isHtml(error) || isHtml(error.path("error")),
                safeLogValue(message));
    }

    private static boolean isHtml(JsonNode value) {
        String text = value.asText("").stripLeading().replace("\\<", "<").toLowerCase(Locale.ROOT);
        return text.startsWith("<html") || text.startsWith("<!doctype html");
    }

    private String safeLogValue(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        String redacted = key.isEmpty() ? value : value.replace(key, "[redacted]");
        if (directGemini) {
            redacted = redacted.replace(videoKey, "[redacted]");
        }
        redacted = SENSITIVE_LOG_TEXT.matcher(redacted).replaceAll("[redacted]")
                .replaceAll("\\p{Cntrl}+", " ").strip();
        return redacted.length() <= MAX_LOG_VALUE_LENGTH
                ? redacted : redacted.substring(0, MAX_LOG_VALUE_LENGTH) + "...";
    }

    private String errorIdentifier(JsonNode error, String field) {
        String value = safeLogValue(error.path(field).asText(""));
        return ERROR_IDENTIFIER.matcher(value).matches() ? " / " + field + "=" + value : "";
    }

    private static Media decode(String encoded, MediaType type) {
        try {
            if (!encoded.isBlank()) {
                byte[] bytes = Base64.getDecoder().decode(encoded);
                if (type.equals(MediaType.IMAGE_PNG) ? hasPngSignature(bytes) : hasMp4Signature(bytes)) {
                    return new Media(bytes, type);
                }
            }
        } catch (IllegalArgumentException ignored) {
            // A malformed provider response is handled below.
        }
        throw invalidOutput("생성 응답에 올바른 미디어 파일이 없어요.");
    }

    static boolean hasPngSignature(byte[] bytes) {
        return bytes.length >= 8 && (bytes[0] & 255) == 137 && bytes[1] == 'P' && bytes[2] == 'N'
                && bytes[3] == 'G' && bytes[4] == 13 && bytes[5] == 10 && bytes[6] == 26 && bytes[7] == 10;
    }

    private static boolean hasMp4Signature(byte[] bytes) {
        return bytes.length >= 12 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p';
    }

    private static ResponseStatusException invalidOutput(String message) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, message);
    }

    record Media(byte[] bytes, MediaType contentType) {}
}
