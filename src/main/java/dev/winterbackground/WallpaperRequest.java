package dev.winterbackground;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

record WallpaperRequest(String format, String theme, String resolution, String prompt, Photo photo) {
    private static final Set<String> FORMATS = Set.of("image", "video");
    private static final Set<String> THEMES = Set.of("winter", "christmas");
    private static final Set<String> IMAGE_SIZES = Set.of("720p", "1080p", "1440p", "4k");
    private static final Set<String> VIDEO_SIZES = Set.of("720p", "1080p", "4k");

    WallpaperRequest {
        if (!FORMATS.contains(format) || !THEMES.contains(theme)) {
            throw invalid("형식 또는 테마를 다시 선택해 주세요.");
        }
        var sizes = format.equals("video") ? VIDEO_SIZES : IMAGE_SIZES;
        if (!sizes.contains(resolution)) {
            throw invalid("선택한 형식에서 사용할 수 없는 해상도예요.");
        }
        prompt = prompt.strip();
        if (prompt.length() > 300) {
            throw invalid("요청 사항은 300자까지 입력할 수 있어요.");
        }
        if (photo == null && prompt.isEmpty()) {
            throw invalid("참고 사진을 선택하거나 만들고 싶은 풍경을 입력해 주세요.");
        }
    }

    String modelPrompt() {
        String scene = photo == null
                ? "Create a photorealistic scene from the user's description."
                : "Transform the reference photograph while preserving the location, its composition and recognizable objects. Preserve the appearance of people if any.";
        String season = theme.equals("christmas")
                ? "Create a Christmas evening atmosphere with warm fairy lights, subtle seasonal decorations and fresh snow where appropriate."
                : "Create a quiet winter atmosphere with natural blue light and a dusting of fresh snow where appropriate.";
        String output = format.equals("video")
                ? "Make a calm 16:9 desktop wallpaper clip with a fixed camera and gentle falling snow. Lights may softly twinkle. Keep the scene stable and make the ending visually close to the beginning for looping. Keep audio silent."
                : "Frame the important content within the central 16:9 area of the landscape composition so it can be cropped to a 16:9 desktop wallpaper.";
        String instruction = prompt.isEmpty() ? "" : " User notes: " + prompt;
        return scene + " " + season + " " + output + " Do not add text or logos." + instruction;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    record Photo(byte[] bytes, String mimeType) {}
}
