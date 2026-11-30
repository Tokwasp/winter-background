const FRAME_RATE = 30;
const DURATION_SECONDS = 6;
const FRAME_COUNT = FRAME_RATE * DURATION_SECONDS;
const FULL_TURN = Math.PI * 2;
const VIDEO_TYPES = [
    { codec: "avc", mimeType: "video/mp4;codecs=avc1", extension: "mp4" },
    { codec: "vp9", mimeType: "video/webm;codecs=vp9", extension: "webm" },
    { codec: "vp8", mimeType: "video/webm;codecs=vp8", extension: "webm" }
];

function recordingProfile() {
    if (typeof globalThis.MediaRecorder?.isTypeSupported !== "function"
            || typeof HTMLCanvasElement.prototype.captureStream !== "function") {
        return undefined;
    }
    return VIDEO_TYPES.find(({ mimeType }) => MediaRecorder.isTypeSupported(mimeType));
}

export function snowVideoProfile() {
    return recordingProfile() ?? (typeof globalThis.VideoEncoder === "function" ? VIDEO_TYPES[0] : undefined);
}

export function drawWallpaper(context, bitmap) {
    const { width, height } = context.canvas;
    const scale = Math.max(width / bitmap.width, height / bitmap.height);
    const drawWidth = bitmap.width * scale;
    const drawHeight = bitmap.height * scale;
    context.imageSmoothingQuality = "high";
    context.drawImage(bitmap, (width - drawWidth) / 2, (height - drawHeight) / 2, drawWidth, drawHeight);
}

function makeCanvas({ width, height }) {
    const canvas = document.createElement("canvas");
    canvas.width = width;
    canvas.height = height;
    return canvas;
}

function makeSnowSprite(diameter, feather) {
    const sprite = makeCanvas({ width: 32, height: 32 });
    const context = sprite.getContext("2d");
    const gradient = context.createRadialGradient(16, 16, 0, 16, 16, 16);
    gradient.addColorStop(0, "#fbfdff");
    gradient.addColorStop(1 - feather, "#f5f9ffb0");
    gradient.addColorStop(1, "#f2f6fc00");
    context.fillStyle = gradient;
    context.fillRect(0, 0, 32, 32);
    return { sprite, diameter };
}

function makeSnowflakes(count, { width, height }) {
    const scale = height / 720;
    const layers = [
        makeSnowSprite(2.0 * scale, 0.45),
        makeSnowSprite(3.6 * scale, 0.62),
        makeSnowSprite(6.0 * scale, 0.80)
    ];
    return Array.from({ length: count }, () => {
        const depth = Math.random() ** 1.45;
        const layer = layers[depth >= 0.83 ? 2 : depth >= 0.44 ? 1 : 0];
        return {
            x: Math.random() * width,
            y: (Math.random() * 1.26 - 0.26) * height,
            phase: Math.random(),
            sway: Math.random() * FULL_TURN,
            drift: (Math.random() * 0.06 - 0.012) * width,
            travel: (0.08 + 0.27 * depth) * height,
            amplitude: (0.002 + 0.011 * depth) * width,
            cycles: depth > 0.88 ? 2 : 1,
            opacity: 0.22 + 0.60 * depth,
            sprite: layer.sprite,
            diameter: layer.diameter * (0.8 + Math.random() * 0.4)
        };
    });
}

function paintSnow(context, snowflakes, progress) {
    for (const flake of snowflakes) {
        // The flake fades out before wrapping, so the last frame joins the first smoothly.
        const phase = (progress * flake.cycles + flake.phase) % 1;
        const fade = Math.min(phase * 6, (1 - phase) * 6, 1);
        const sway = Math.sin(FULL_TURN * phase + flake.sway) * flake.amplitude;
        const x = flake.x + flake.drift * phase + sway;
        const y = flake.y + flake.travel * phase;
        const radius = flake.diameter / 2;
        context.globalAlpha = flake.opacity * fade * fade * (3 - 2 * fade);
        context.drawImage(flake.sprite, x - radius, y - radius, flake.diameter, flake.diameter);
    }
    context.globalAlpha = 1;
}

async function encodeFrames(canvas, paintFrame, profile, bitrate) {
    const { BufferTarget, CanvasSource, Mp4OutputFormat, Output, WebMOutputFormat, canEncodeVideo } =
        await import("./vendor/mediabunny-video.js");
    const candidates = [profile, ...VIDEO_TYPES.filter((candidate) => candidate !== profile)];
    const settings = { width: canvas.width, height: canvas.height, bitrate };
    for (const candidate of candidates) {
        if (!await canEncodeVideo(candidate.codec, settings)) continue;

        const target = new BufferTarget();
        const format = candidate.extension === "mp4" ? new Mp4OutputFormat({ fastStart: "in-memory" }) : new WebMOutputFormat();
        const output = new Output({ format, target });
        const source = new CanvasSource(canvas, { codec: candidate.codec, bitrate, latencyMode: "quality" });
        output.addVideoTrack(source, { frameRate: FRAME_RATE });
        await output.start();
        try {
            for (let frame = 0; frame < FRAME_COUNT; frame += 1) {
                paintFrame(frame / FRAME_COUNT);
                await source.add(frame / FRAME_RATE, 1 / FRAME_RATE);
            }
            await output.finalize();
            return { blob: new Blob([target.buffer], { type: `video/${candidate.extension}` }), extension: candidate.extension };
        } catch (error) {
            await output.cancel();
            throw error;
        }
    }
    return undefined;
}

function recordCanvas(canvas, paintFrame, profile, videoBitsPerSecond) {
    const stream = canvas.captureStream(FRAME_RATE);
    const chunks = [];
    let timer;
    let recorder;
    const done = new Promise((resolve, reject) => {
        recorder = new MediaRecorder(stream, { mimeType: profile.mimeType, videoBitsPerSecond });
        recorder.addEventListener("dataavailable", ({ data }) => {
            if (data.size) chunks.push(data);
        });
        recorder.addEventListener("error", () => {
            reject(new Error("이 브라우저에서 선택한 해상도의 영상을 저장하지 못했어요."));
        }, { once: true });
        recorder.addEventListener("stop", () => {
            const blob = new Blob(chunks, { type: recorder.mimeType });
            if (blob.size) resolve(blob);
            else reject(new Error("영상이 기록되지 않았어요. 브라우저 탭을 열어 둔 채 다시 시도해 주세요."));
        }, { once: true });

        recorder.start();
        paintFrame(0);
        const startedAt = performance.now();
        timer = window.setInterval(() => {
            const elapsed = performance.now() - startedAt;
            if (elapsed >= DURATION_SECONDS * 1000) {
                window.clearInterval(timer);
                recorder.stop();
                return;
            }
            paintFrame(elapsed / (DURATION_SECONDS * 1000));
        }, 1000 / FRAME_RATE);
    });
    return done.finally(() => {
        window.clearInterval(timer);
        if (recorder && recorder.state !== "inactive") recorder.stop();
        stream.getTracks().forEach((track) => track.stop());
    });
}

export async function renderSnowVideo(blob, size, theme, profile) {
    const bitmap = await createImageBitmap(blob);
    const background = makeCanvas(size);
    try {
        drawWallpaper(background.getContext("2d", { alpha: false }), bitmap);
    } finally {
        bitmap.close();
    }
    const canvas = makeCanvas(size);
    const context = canvas.getContext("2d", { alpha: false });
    const snowflakes = makeSnowflakes(theme === "christmas" ? 1160 : 1520, size);
    const paintFrame = (progress) => {
        context.drawImage(background, 0, 0);
        paintSnow(context, snowflakes, progress);
    };

    const bitrate = Math.min(48_000_000, canvas.width * canvas.height * 8);
    if (typeof globalThis.VideoEncoder === "function") {
        const result = await encodeFrames(canvas, paintFrame, profile, bitrate);
        if (result) return result;
    }

    const fallback = recordingProfile();
    if (!fallback) throw new Error("이 브라우저에서 선택한 해상도의 영상을 저장하지 못했어요.");
    paintFrame(0);
    const recorded = await recordCanvas(canvas, paintFrame, fallback, bitrate);
    return { blob: recorded, extension: fallback.extension };
}
