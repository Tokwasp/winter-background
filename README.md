# Winter Background

일상 사진이나 프롬프트를 겨울 또는 크리스마스 풍경으로 바꾸는 AI 배경화면 제작 웹 앱입니다. 사진을 첨부하면 GMS가 그 사진을 참고해 겨울 이미지를 만듭니다. 영상 형식을 고르면 브라우저가 이미지에 눈발을 그려 반복 재생할 수 있는 영상으로 저장합니다.

![예시 배경. 눈 내린 북촌 골목과 따뜻하게 빛나는 가게 창문](src/main/resources/static/assets/bukchon.jpg)

## 실행

JDK 17 이상이 필요합니다. Gradle Wrapper가 첫 실행 때 필요한 Gradle 버전을 내려받습니다. PowerShell에서 다음과 같이 실행하고 브라우저에서 [127.0.0.1:8080](http://127.0.0.1:8080)을 엽니다.

```powershell
git clone https://github.com/Tokwasp/winter-background.git
cd winter-background
$env:GMS_KEY = "발급받은 SSAFY GMS 키"
.\gradlew.bat bootRun
```

macOS 또는 Linux에서는 키를 `export GMS_KEY='…'`로 설정하고 `./gradlew bootRun`으로 실행합니다. 키를 생략하면 화면과 샘플 이미지를 볼 수 있습니다. Windows에서 일반 사용자는 호스팅된 사이트에 브라우저로 접속하면 됩니다.

## 배경화면 만들기

1. JPG 또는 PNG 사진을 선택하거나 원하는 장면을 적습니다.
2. 테마와 파일 형식, 해상도를 고르고 **AI 배경 생성**을 누릅니다.
3. 미리보기에서 **저장**을 누릅니다.
4. PNG는 Windows **설정 → 개인 설정 → 배경 → 사진**에서 적용합니다. 영상은 [Lively Wallpaper](https://apps.microsoft.com/detail/9ntm2qc6qws7)에 가져와 적용합니다. MP4는 Wallpaper Engine에서도 가져올 수 있습니다.

| 파일 형식 | 해상도 | 처리 방식 |
| --- | --- | --- |
| 이미지 PNG | HD, Full HD, QHD, 4K | 모델 출력의 중앙 16:9 영역을 잘라 선택한 픽셀 크기로 저장 |
| 영상 MP4 또는 WebM | HD, Full HD, 4K | 기본 모델이 생성한 1920×1088 이미지를 16:9에 맞추고 눈발을 그려 6초 영상으로 기록 |

PNG와 영상의 4K는 내보내기 크기입니다. 영상의 기본 원본 이미지는 Full HD에 맞춰 생성되므로 4K를 선택하면 브라우저에서 확대됩니다. 브라우저 인코더가 H.264를 지원하면 MP4로 저장하고, WebM만 지원하는 브라우저에서는 WebM으로 저장합니다. WebCodecs를 쓸 수 있는 브라우저에서는 6초 영상의 180프레임에 일정한 재생 시간을 부여합니다. 그 외 브라우저에서는 실시간 녹화를 사용합니다. 영상이 저장되는 동안 탭을 열어 두세요. 해상도별 저장 가능 여부는 브라우저의 인코더에 따라 달라집니다. 영상은 손실 압축을 사용하며, 압축으로 세부 묘사가 뭉개지는 것을 줄이기 위해 해상도에 맞춰 높은 비트레이트를 요청합니다.

## SSAFY GMS 설정

프롬프트로 이미지 한 장을 생성하는 기본 요청은 SSAFY GMS의 `gpt-image-2.5-flare` 예제에 맞춰 `/images/generations`에 보냅니다. 참고 사진을 선택하면 OpenAI 호환 `/images/edits`로 보냅니다. 기본 영상 기능도 이 이미지를 사용하므로 GMS 이미지 생성 키로 이용할 수 있습니다.

| 환경 변수 | 기본값 또는 역할 |
| --- | --- |
| `GMS_KEY` | SSAFY GMS 발급 키. 운영체제에 `gms_key`를 설정해도 읽습니다. |
| `GMS_IMAGE_BASE_URL` | `https://gms.ssafy.io/gmsapi/api.openai.com/v1` |
| `GMS_IMAGE_MODEL` | `gpt-image-2.5-flare` |
| `GMS_IMAGE_SIZE` | `1024x1024`. GMS에서 가로 출력이 확인되면 `1536x1024`처럼 지원하는 크기로 변경할 수 있습니다. |
| `GMS_VIDEO_SOURCE_SIZE` | 브라우저 영상에 사용할 원본 이미지 크기. 비워두면 기본 이미지 모델은 `1920x1088`, 그 외 모델은 `GMS_IMAGE_SIZE`를 사용 |
| `GMS_VIDEO_URL` | `https://gms.ssafy.io/gmsapi/generativelanguage.googleapis.com/v1beta/interactions` |
| `GMS_VIDEO_MODEL` | 기본값 없음. GMS에서 사용 가능한 Gemini Interactions 영상 모델을 확인한 후 설정 |
| `GMS_VIDEO_AUTH` | `google-header` 기본. GMS Gemini 경로의 `x-goog-api-key`로 전달 |
| `GMS_VIDEO_ENABLED` | `true` 기본. 이미지 전용 GMS 계정은 `false`로 설정 |
| `GMS_DAILY_LIMIT` | 프로세스당 UTC 기준 하루 12회 요청. 재시작 시 카운터 초기화 |
| `BIND_ADDRESS`, `PORT` | 로컬 기본값 `127.0.0.1:8080` |

이미지는 OpenAI 호환 `/images/edits` 또는 `/images/generations`와 Base64 PNG 응답이 필요합니다. 서버 영상 모델을 명시적으로 설정하면 해당 Gemini Interactions 호환 경로에서 받은 MP4를 사용합니다. 기본값에서는 이미지 생성 작업이 끝난 후 브라우저에서 영상을 만듭니다.

이미지 생성에서 400이 나오면 오류에 표시된 경로를 확인하세요. 사진을 첨부한 경우에만 실패하면 GMS의 `/images/edits` 지원 여부 및 첨부 요청 형식을 확인합니다. GMS가 오류 코드나 필드명을 보낸 경우 오류 화면에 함께 표시합니다.

사진과 프롬프트는 사용자가 생성 버튼을 눌렀을 때만 GMS로 전송됩니다. 서버는 GMS 키를 환경 변수에서 읽고, 결과는 메모리에 최대 약 20분 또는 용량 한도까지 보관합니다. 공유 배포에서는 GMS 계정의 사용 범위를 확인하고, 서로 다른 서버 인스턴스에 공통 한도가 필요하면 외부에서 한도를 관리하세요.

- [OpenAI Image API](https://developers.openai.com/api/guides/image-generation)
- [Gemini Omni 영상 생성](https://aistudio.google.com/docs/omni)
- [Windows 배경 설정](https://support.microsoft.com/ko-kr/windows/experience/personalization/change-the-desktop-background-in-windows)

## 영상 인코딩 라이브러리

브라우저 영상 파일 생성에는 MPL-2.0으로 배포된 Mediabunny 1.66.5를 사용합니다. [해당 버전의 소스 코드](https://registry.npmjs.org/mediabunny/-/mediabunny-1.66.5.tgz)와 [라이선스 전문](src/main/resources/static/vendor/mediabunny-LICENSE.txt)을 확인할 수 있습니다.
