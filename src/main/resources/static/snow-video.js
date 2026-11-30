const FRAME_RATE = 24;
const DURATION_MS = 6000;
const FULL_TURN = Math.PI * 2;
const VIDEO_TYPES = [
    { mimeType: "video/mp4;codecs=avc1", extension: "mp4" },
    { mimeType: "video/webm;codecs=vp9", extension: "webm" },
    { mimeType: "video/webm;codecs=vp8", extension: "webm" }
];

export function snowVideoProfile() {
    if (typeof globalThis.MediaRecorder?.isTypeSupported !== "function"
            || typeof HTMLCanvasElement.prototype.captureStream !== "function") {
        return undefined;
    }
    return VIDEO_TYPES.find(({ mimeType }) => MediaRecorder.isTypeSupported(mimeType));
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

function makeSnowflakes(count) {
    return Array.from({ length: count }, () => {
        const depth = Math.random();
        return {
            x: Math.random(),
            y: Math.random() * 1.22 - 0.22,
            phase: Math.random(),
            drift: Math.random() * 0.055 - 0.0275,
            cycles: depth < 0.25 ? 2 : 1,
            depth
        };
    });
}

function paintSnow(context, snowflakes, progress) {
    const { width, height } = context.canvas;
    context.fillStyle = "#f2f6fc";
    for (const flake of snowflakes) {
        // Each flake completes a whole cycle before the clip starts again.
        const phase = (progress * flake.cycles + flake.phase) % 1;
        const fade = Math.sin(Math.PI * phase);
        const x = (flake.x + flake.drift * phase + 0.009 * Math.sin(FULL_TURN * phase)) * width;
        const y = (flake.y + phase * (0.075 + 0.16 * flake.depth)) * height;
        const radius = (0.65 + 1.7 * flake.depth) * height / 720;
        context.globalAlpha = (0.20 + 0.54 * flake.depth) * fade;
        context.beginPath();
        context.arc(x, y, radius, 0, FULL_TURN);
        context.fill();
    }
    context.globalAlpha = 1;
}

function recordCanvas(canvas, paintFrame, profile) {
    const stream = canvas.captureStream(FRAME_RATE);
    const chunks = [];
    let timer;
    let recorder;
    const done = new Promise((resolve, reject) => {
        const videoBitsPerSecond = Math.min(48_000_000, canvas.width * canvas.height * 8);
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
            if (elapsed >= DURATION_MS) {
                window.clearInterval(timer);
                recorder.stop();
                return;
            }
            paintFrame(elapsed / DURATION_MS);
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
    const snowflakes = makeSnowflakes(theme === "christmas" ? 1160 : 1520);
    const paintFrame = (progress) => {
        context.drawImage(background, 0, 0);
        paintSnow(context, snowflakes, progress);
    };

    paintFrame(0);
    return recordCanvas(canvas, paintFrame, profile);
}
