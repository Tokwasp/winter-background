package dev.winterbackground;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Component
class GmsClient {
    private static final int MAX_RESPONSE_SIZE = 52 * 1024 * 1024;
    private static final int MAX_ERROR_SIZE = 4096;
    private static final Pattern ERROR_IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_.-]{0,63}");
    private final RestClient client;
    private final ObjectMapper mapper;
    private final String key;
    private final String imageBase;
    private final String imageModel;
    private final String imageSize;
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
              @Value("${winter.gms.video-enabled}") boolean videoEnabled) {
        this.mapper = mapper.copy();
        this.mapper.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxStringLength(MAX_RESPONSE_SIZE).build());
        this.key = key.strip();
        this.imageBase = imageBase.replaceFirst("/+$", "");
        this.imageModel = imageModel;
        this.imageSize = imageSize;
        this.videoUrl = videoUrl.replaceFirst("/+$", "");
        this.videoModel = videoModel;
        this.videoAuth = videoAuth;
        this.videoEnabled = videoEnabled;
        if (!List.of("bearer", "google-header").contains(videoAuth)) {
            throw new IllegalArgumentException("GMS_VIDEO_AUTH: bearer or google-header required");
        }
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMinutes(4));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    boolean available(String format) {
        return !key.isEmpty() && (!format.equals("video") || videoEnabled);
    }

    Media generate(WallpaperRequest request) {
        try {
            return request.format().equals("video") ? generateVideo(request) : generateImage(request);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GMS 호출을 완료하지 못했어요. 연결 상태와 GMS 사용 내역을 확인해 주세요.");
        }
    }

    private Media generateImage(WallpaperRequest request) {
        var photo = request.photo();
        var endpoint = photo == null ? "/images/generations" : "/images/edits";
        var spec = client.post().uri(URI.create(imageBase + endpoint));
        Object body;
        if (photo == null) {
            spec.contentType(MediaType.APPLICATION_JSON);
            body = Map.of("model", imageModel, "prompt", request.modelPrompt(),
                    "n", 1, "size", imageSize);
        } else {
            spec.contentType(MediaType.MULTIPART_FORM_DATA);
            var parts = new LinkedMultiValueMap<String, Object>();
            var file = new ByteArrayResource(photo.bytes()) {
                @Override
                public String getFilename() {
                    return photo.mimeType().equals("image/png") ? "reference.png" : "reference.jpg";
                }
            };
            parts.add("image[]", file);
            parts.add("model", imageModel);
            parts.add("prompt", request.modelPrompt());
            parts.add("n", "1");
            parts.add("size", imageSize);
            body = parts;
        }
        var result = exchange(spec.headers(headers -> headers.setBearerAuth(key)).body(body), endpoint);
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
                        headers.set("x-goog-api-key", key);
                    } else {
                        headers.setBearerAuth(key);
                    }
                }).body(body), "영상 생성");
        for (var step : result.path("steps")) {
            if ("model_output".equals(step.path("type").asText())) {
                for (var part : step.path("content")) {
                    if ("video".equals(part.path("type").asText()) && part.path("data").isTextual()) {
                        return decode(part.path("data").asText(), MediaType.valueOf("video/mp4"));
                    }
                }
            }
        }
        throw invalidOutput("GMS 영상 응답에서 MP4를 찾지 못했어요. 모델의 동기 영상 출력 지원 여부를 확인해 주세요.");
    }

    private JsonNode exchange(RestClient.RequestHeadersSpec<?> request, String operation) {
        return request.exchange((sent, response) -> {
            int status = response.getStatusCode().value();
            if (status < 200 || status >= 300) {
                throw switch (status) {
                    case 400 -> invalidOutput("GMS가 요청을 거절했어요. (GMS 400 / " + operation
                            + providerErrorDetails(response) + ")");
                    case 401, 403 -> new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                            "GMS 인증 또는 모델 권한을 확인해 주세요. (GMS " + status + ")");
                    case 404, 405, 501 -> invalidOutput("GMS에서 이 API 경로를 사용할 수 없어요. 호출 주소와 모델을 확인해 주세요. (GMS " + status + ")");
                    case 429 -> new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "GMS 사용량 한도에 도달했어요.");
                    default -> invalidOutput("GMS가 생성 요청을 처리하지 못했어요. 모델과 요청 형식을 확인해 주세요. (GMS " + status + ")");
                };
            }
            byte[] body = response.getBody().readNBytes(MAX_RESPONSE_SIZE + 1);
            if (body.length > MAX_RESPONSE_SIZE) {
                throw invalidOutput("생성 결과가 너무 커요. 더 낮은 해상도를 선택해 주세요.");
            }
            JsonNode data = mapper.readTree(body);
            if (data == null) {
                throw invalidOutput("GMS에서 빈 응답을 받았어요.");
            }
            return data;
        });
    }

    private String providerErrorDetails(ClientHttpResponse response) {
        try {
            var bytes = response.getBody().readNBytes(MAX_ERROR_SIZE + 1);
            if (bytes.length > MAX_ERROR_SIZE) {
                return "";
            }
            var root = mapper.readTree(bytes);
            if (root == null) {
                return "";
            }
            var error = root.path("error");
            return errorIdentifier(error, "code") + errorIdentifier(error, "param");
        } catch (IOException ignored) {
            return "";
        }
    }

    private static String errorIdentifier(JsonNode error, String field) {
        String value = error.path(field).asText("");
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
        throw invalidOutput("GMS 응답에 올바른 미디어 파일이 없어요.");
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
