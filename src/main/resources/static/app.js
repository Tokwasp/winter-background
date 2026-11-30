import { drawWallpaper, renderSnowVideo, snowVideoProfile } from "./snow-video.js";

const $ = (id) => document.getElementById(id);
const editor = $("editor");
const picker = $("photo");
const resolution = $("resolution");
const previewImage = $("preview-image");
const previewVideo = $("preview-video");
const download = $("download-button");
const generate = $("generate-button");
const sampleUrl = previewImage.getAttribute("src");
const localVideoProfile = snowVideoProfile();
const sizes = {
    "720p": { width: 1280, height: 720, name: "HD" },
    "1080p": { width: 1920, height: 1080, name: "Full HD" },
    "1440p": { width: 2560, height: 1440, name: "QHD" },
    "4k": { width: 3840, height: 2160, name: "4K" }
};
const allowedPhotos = new Set(["image/jpeg", "image/png"]);
const photoLimit = 10 * 1024 * 1024;
let photo;
let photoUrl;
let resultUrl;
let outputName;
let busy = false;
let capabilities;

function selectedFormat() {
    return editor.elements.format.value;
}

function status(message = "", error = false) {
    $("status").textContent = message;
    $("status").hidden = !message;
    $("status").classList.toggle("error", error);
}

function updateOptions() {
    const previous = resolution.value || "1080p";
    const items = Object.entries(sizes).filter(([key]) => selectedFormat() !== "video" || key !== "1440p");
    resolution.replaceChildren(...items.map(([key, size]) =>
        new Option(`${size.name} · ${size.width} × ${size.height}`, key)));
    resolution.value = Object.hasOwn(sizes, previous) && items.some(([key]) => key === previous) ? previous : "1080p";
    const serverVideo = capabilities?.video;
    const videoProfile = serverVideo ? "MP4" : localVideoProfile?.extension.toUpperCase();
    $("video-container").textContent = videoProfile ?? "MP4";
    const video = selectedFormat() === "video";
    const enabled = video ? serverVideo || (capabilities?.image && videoProfile) : capabilities?.image;
    generate.disabled = busy || !enabled;
    if (!capabilities) return;
    if (!enabled) {
        $("notice").textContent = !capabilities.image
            ? "서버에 GMS_KEY를 설정하면 AI 생성을 사용할 수 있어요."
            : "영상 저장을 지원하는 Chrome 또는 Edge에서 열어 주세요.";
    } else {
        $("notice").textContent = video && !serverVideo
            ? "GMS로 이미지를 만든 뒤, 이 브라우저에서 6초 동안 눈 내리는 영상으로 저장해요."
            : "생성을 누르면 요청 내용과 선택한 사진이 SSAFY GMS로 전송돼요.";
    }
}

function setPreview({ type, url, label, detail }) {
    previewVideo.pause();
    previewVideo.hidden = type !== "video";
    previewImage.hidden = type === "video";
    if (type === "video") {
        previewImage.removeAttribute("src");
        previewVideo.src = url;
        if (!matchMedia("(prefers-reduced-motion: reduce)").matches) {
            previewVideo.play().catch(() => {});
        }
    } else {
        previewVideo.removeAttribute("src");
        previewVideo.load();
        previewImage.src = url;
        previewImage.alt = type === "sample" ? "눈이 쌓인 북촌 골목과 따뜻하게 빛나는 가게 창문" : label;
    }
    previewImage.classList.toggle("source-photo", type === "photo");
    $("sample-caption").hidden = type !== "sample";
    $("preview-scrim").hidden = type !== "sample";
    $("preview-kind").textContent = label;
    $("preview-description").lastElementChild.textContent = detail;
}

function clearResult() {
    if (resultUrl) URL.revokeObjectURL(resultUrl);
    resultUrl = undefined;
    outputName = undefined;
    download.disabled = true;
}

function updatePhoto(file) {
    if (busy) return;
    if (file && (!allowedPhotos.has(file.type) || !file.size || file.size > photoLimit)) {
        picker.value = "";
        status("10MB 이하의 JPG 또는 PNG 사진을 선택해 주세요.", true);
        return;
    }
    if (photoUrl) URL.revokeObjectURL(photoUrl);
    clearResult();
    photo = file;
    photoUrl = photo ? URL.createObjectURL(photo) : undefined;
    $("file-label").textContent = photo ? photo.name : "사진을 선택하거나 끌어다 놓기";
    $("file-details").textContent = photo ? "참고 사진 · 클릭하여 변경" : "JPG, PNG · 최대 10MB";
    $("remove-photo").hidden = !photo;
    $("dropzone").classList.toggle("has-file", Boolean(photo));
    status();
    setPreview(photo
        ? { type: "photo", url: photoUrl, label: "참고 사진", detail: "선택한 사진" }
        : { type: "sample", url: sampleUrl, label: "샘플 이미지", detail: "데스크톱 배경" });
}

picker.addEventListener("change", () => {
    if (picker.files.length) updatePhoto(picker.files[0]);
});
$("remove-photo").addEventListener("click", () => {
    picker.value = "";
    updatePhoto();
});
for (const type of ["dragenter", "dragover"]) {
    $("dropzone").addEventListener(type, (event) => {
        event.preventDefault();
        if (!busy) $("dropzone").classList.add("dragging");
    });
}
$("dropzone").addEventListener("dragleave", () => $("dropzone").classList.remove("dragging"));
$("dropzone").addEventListener("drop", (event) => {
    event.preventDefault();
    $("dropzone").classList.remove("dragging");
    if (event.dataTransfer.files.length) updatePhoto(event.dataTransfer.files[0]);
});
editor.addEventListener("change", (event) => {
    if (event.target.name === "format") updateOptions();
});
$("help-button").addEventListener("click", () => $("help-dialog").showModal());

async function readJson(response) {
    const value = await response.json().catch(() => ({}));
    if (!response.ok) {
        throw new Error(value.message || "서버에서 요청을 처리하는 중 오류가 발생했어요.");
    }
    return value;
}

function setBusy(value) {
    busy = value;
    for (const control of editor.elements) control.disabled = value;
    $("loading").hidden = !value;
    $("loading").setAttribute("aria-hidden", String(!value));
    generate.lastElementChild.textContent = value ? "생성 중…" : "AI 배경 생성";
    download.disabled = value || !resultUrl;
    updateOptions();
}

async function waitForMedia(id) {
    const jobUrl = `/api/wallpapers/${encodeURIComponent(id)}`;
    // Publishing the initial request returns immediately. Progress is fetched separately.
    for (let attempt = 0; attempt < 120; attempt += 1) {
        await new Promise((resolve) => setTimeout(resolve, 2500));
        const job = await readJson(await fetch(jobUrl, { cache: "no-store" }));
        if (job.status === "failed") throw new Error(job.message);
        if (job.status === "complete") {
            const response = await fetch(`${jobUrl}/media`, { cache: "no-store" });
            if (!response.ok) await readJson(response);
            return response.blob();
        }
    }
    throw new Error("생성 결과를 기다리는 시간이 길어졌어요. 잠시 후 다시 시도해 주세요.");
}

async function fitImage(blob, size) {
    const bitmap = await createImageBitmap(blob);
    const canvas = document.createElement("canvas");
    canvas.width = size.width;
    canvas.height = size.height;
    const context = canvas.getContext("2d");
    try {
        drawWallpaper(context, bitmap);
    } finally {
        bitmap.close();
    }
    return new Promise((resolve, reject) => canvas.toBlob(
        (image) => image ? resolve(image) : reject(new Error("PNG를 저장할 수 없어요.")), "image/png"));
}

editor.addEventListener("submit", async (event) => {
    event.preventDefault();
    if (busy || generate.disabled) return;
    const data = new FormData(editor);
    if (photo) data.append("photo", photo);
    if (!photo && !data.get("prompt").trim()) {
        status("참고 사진을 선택하거나 만들고 싶은 풍경을 입력해 주세요.", true);
        $("prompt").focus();
        return;
    }
    const format = data.get("format");
    const theme = data.get("theme");
    const selectedResolution = data.get("resolution");
    const size = sizes[selectedResolution];
    const renderLocally = format === "video" && !capabilities.video;
    if (renderLocally) {
        data.set("format", "image");
        data.set("videoSource", "true");
    }
    setBusy(true);
    status(renderLocally || format === "image" ? "겨울 이미지를 만들고 있어요." : "영상을 만들고 있어요.");
    try {
        const job = await readJson(await fetch("/api/wallpapers", { method: "POST", body: data }));
        const media = await waitForMedia(job.id);
        let asset = media;
        let extension = "mp4";
        if (renderLocally) {
            status("눈 내리는 영상을 저장하고 있어요. 이 탭을 잠시 열어 두세요.");
            const result = await renderSnowVideo(media, size, theme, localVideoProfile);
            asset = result.blob;
            extension = result.extension;
        } else if (format === "image") {
            asset = await fitImage(media, size);
            extension = "png";
        }
        clearResult();
        resultUrl = URL.createObjectURL(asset);
        outputName = `winter-background-${theme}-${selectedResolution}.${extension}`;
        setPreview({ type: format, url: resultUrl, label: format === "image" ? "생성된 이미지" : "생성된 영상",
            detail: format === "image" ? `${size.width} × ${size.height}` : `${extension.toUpperCase()} 영상` });
        status("생성이 완료됐어요. 미리보기의 저장 버튼을 눌러 내려받을 수 있어요.");
    } catch (error) {
        status(error.message || "생성 중 오류가 발생했어요.", true);
    } finally {
        setBusy(false);
    }
});

previewVideo.addEventListener("loadedmetadata", () => {
    if (!previewVideo.hidden && previewVideo.videoWidth) {
        $("preview-description").lastElementChild.textContent = `${previewVideo.videoWidth} × ${previewVideo.videoHeight}`;
    }
});

download.addEventListener("click", () => {
    if (!resultUrl) return;
    const link = document.createElement("a");
    link.href = resultUrl;
    link.download = outputName;
    link.click();
});

updateOptions();
fetch("/api/config", { cache: "no-store" })
    .then(readJson)
    .then((value) => {
        capabilities = value;
        updateOptions();
    })
    .catch(() => status("서버 설정을 읽지 못했어요. 페이지를 새로고침해 주세요.", true));
