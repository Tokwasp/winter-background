package dev.winterbackground;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Service
class WallpaperJobs {
    private static final Logger LOG = LoggerFactory.getLogger(WallpaperJobs.class);
    private static final Duration RESULT_TTL = Duration.ofMinutes(20);
    private static final long RESULT_MEMORY_LIMIT = 96L * 1024 * 1024;
    private static final int MAX_RUNNING = 2;
    private final GmsClient gms;
    private final int dailyLimit;
    private final Map<UUID, Result> jobs = new HashMap<>();
    private final Map<String, Instant> lastRequest = new HashMap<>();
    private final java.util.concurrent.ExecutorService workers = Executors.newFixedThreadPool(MAX_RUNNING);
    private final java.util.concurrent.ScheduledExecutorService cleanup = Executors.newSingleThreadScheduledExecutor();
    private LocalDate usageDay = LocalDate.now(ZoneOffset.UTC);
    private int usedToday;
    private int running;

    WallpaperJobs(GmsClient gms, @Value("${winter.gms.daily-limit}") int dailyLimit) {
        this.gms = gms;
        this.dailyLimit = dailyLimit;
        cleanup.scheduleAtFixedRate(this::expireJobs, 1, 1, TimeUnit.MINUTES);
    }

    synchronized UUID start(WallpaperRequest request, String clientAddress) {
        if (!gms.available(request.format())) {
            String setting = request.format().equals("video") ? "GEMINI_API_KEY" : "GMS_KEY";
            throw problem(HttpStatus.SERVICE_UNAVAILABLE, "서버에서 " + setting + " 설정을 확인해 주세요.");
        }
        var now = Instant.now();
        var currentDay = LocalDate.now(ZoneOffset.UTC);
        if (!currentDay.equals(usageDay)) {
            usageDay = currentDay;
            usedToday = 0;
        }
        if (usedToday >= dailyLimit) {
            throw problem(HttpStatus.TOO_MANY_REQUESTS, "오늘의 생성 횟수를 모두 사용했어요.");
        }
        var previous = lastRequest.get(clientAddress);
        if (previous != null && now.isBefore(previous.plusSeconds(8))) {
            throw problem(HttpStatus.TOO_MANY_REQUESTS, "잠시 기다렸다가 다시 시도해 주세요.");
        }
        if (running >= MAX_RUNNING) {
            throw problem(HttpStatus.TOO_MANY_REQUESTS, "다른 배경을 만드는 중이에요. 잠시 후 다시 시도해 주세요.");
        }
        var id = UUID.randomUUID();
        jobs.put(id, new Result("running", null, null, null));
        usedToday++;
        running++;
        lastRequest.put(clientAddress, now);
        workers.execute(() -> run(id, request));
        return id;
    }

    synchronized Result find(UUID id) {
        expireJobs();
        var result = jobs.get(id);
        if (result == null) {
            throw problem(HttpStatus.NOT_FOUND, "생성 결과를 찾을 수 없거나 보관 시간이 지났어요.");
        }
        return result;
    }

    private void run(UUID id, WallpaperRequest request) {
        Result result = new Result("failed", "생성 중 오류가 발생했어요.", null, Instant.now());
        try {
            var media = gms.generate(request);
            result = new Result("complete", null, media, Instant.now());
        } catch (ResponseStatusException exception) {
            result = new Result("failed", exception.getReason(), null, Instant.now());
        } catch (RuntimeException exception) {
            LOG.warn("Wallpaper generation failed with {}", exception.getClass().getSimpleName());
        } finally {
            finish(id, result);
        }
    }

    private synchronized void finish(UUID id, Result result) {
        running--;
        if (result.media() != null) {
            var retained = jobs.entrySet().stream()
                    .filter(entry -> entry.getValue().media() != null)
                    .sorted(Comparator.comparing(entry -> entry.getValue().finished()))
                    .toList();
            long totalBytes = result.media().bytes().length;
            for (var entry : retained) {
                totalBytes += entry.getValue().media().bytes().length;
            }
            for (var entry : retained) {
                if (totalBytes <= RESULT_MEMORY_LIMIT) {
                    break;
                }
                totalBytes -= entry.getValue().media().bytes().length;
                jobs.remove(entry.getKey());
            }
        }
        jobs.put(id, result);
    }

    private synchronized void expireJobs() {
        var now = Instant.now();
        var deadline = now.minus(RESULT_TTL);
        jobs.values().removeIf(result -> result.finished() != null && result.finished().isBefore(deadline));
        lastRequest.values().removeIf(time -> time.isBefore(now.minusSeconds(8)));
    }

    @PreDestroy
    void stop() {
        cleanup.shutdownNow();
        workers.shutdownNow();
    }

    private static ResponseStatusException problem(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    record Result(String status, String message, GmsClient.Media media, Instant finished) {}
}
