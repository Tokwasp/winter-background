package dev.winterbackground;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
class WallpaperController {
    private static final Logger LOGGER = LoggerFactory.getLogger(WallpaperController.class);
    private final GmsClient gms;
    private final WallpaperJobs jobs;

    WallpaperController(GmsClient gms, WallpaperJobs jobs) {
        this.gms = gms;
        this.jobs = jobs;
    }

    @GetMapping("/config")
    ResponseEntity<Map<String, Boolean>> config() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("image", gms.available("image"), "video", gms.available("video")));
    }

    @PostMapping(value = "/wallpapers", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<Map<String, UUID>> start(
            @RequestParam String format,
            @RequestParam(defaultValue = "winter") String theme,
            @RequestParam String resolution,
            @RequestParam(defaultValue = "") String prompt,
            @RequestParam(required = false) MultipartFile photo,
            @RequestParam(defaultValue = "false") boolean videoSource,
            HttpServletRequest httpRequest) throws IOException {
        LOGGER.info("[GMS] upload received photoBytes={}", photo == null ? 0 : photo.getSize());
        rejectCrossOrigin(httpRequest);
        if (!"winter".equals(theme)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "겨울 테마만 사용할 수 있어요.");
        }
        var request = new WallpaperRequest(format, resolution, prompt, readPhoto(photo), videoSource);
        var id = jobs.start(request, httpRequest.getRemoteAddr());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(Map.of("id", id));
    }

    @GetMapping("/wallpapers/{id}")
    ResponseEntity<JobStatus> status(@PathVariable UUID id) {
        var result = jobs.find(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new JobStatus(result.status(), result.message()));
    }

    @GetMapping("/wallpapers/{id}/media")
    ResponseEntity<byte[]> media(@PathVariable UUID id) {
        var result = jobs.find(id);
        if (result.media() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "다운로드할 결과가 아직 없어요.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(result.media().contentType()).body(result.media().bytes());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> requestError(ResponseStatusException error) {
        LOGGER.warn("[GMS] app rejected request status={}", error.getStatusCode().value());
        return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(Map.of("message", error.getReason()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, String>> uploadTooLarge() {
        LOGGER.warn("[GMS] app rejected request status=413 uploadTooLarge=true");
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Map.of("message", "10MB 이하의 사진을 선택해 주세요."));
    }

    private static WallpaperRequest.Photo readPhoto(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            return null;
        }
        byte[] bytes = file.getBytes();
        if (GmsClient.hasPngSignature(bytes)) {
            return new WallpaperRequest.Photo(bytes, "image/png");
        }
        if (bytes.length >= 3 && (bytes[0] & 255) == 255 && (bytes[1] & 255) == 216 && (bytes[2] & 255) == 255) {
            return new WallpaperRequest.Photo(bytes, "image/jpeg");
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "JPG 또는 PNG 사진을 선택해 주세요.");
    }

    private static void rejectCrossOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        if ("cross-site".equals(fetchSite) || (origin != null && !sameAuthority(origin, request.getHeader("Host")))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "이 사이트에서만 생성 요청을 보낼 수 있어요.");
        }
    }

    private static boolean sameAuthority(String origin, String host) {
        try {
            var uri = URI.create(origin);
            return uri.getRawAuthority() != null && uri.getRawAuthority().equalsIgnoreCase(host);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    record JobStatus(String status, String message) {}
}
