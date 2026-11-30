# Winter Background

일상 사진이나 프롬프트를 겨울 또는 크리스마스 풍경으로 바꾸는 AI 배경화면 제작 웹 앱입니다. 사진을 첨부하면 AI 모델이 그 사진을 참고해 새 이미지나 눈이 내리는 영상을 생성합니다. 브라우저에서 미리 본 뒤 PNG 또는 MP4로 내려받을 수 있습니다.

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
4. PNG는 Windows **설정 → 개인 설정 → 배경 → 사진**에서 적용합니다. MP4는 [Lively Wallpaper](https://apps.microsoft.com/detail/9ntm2qc6qws7) 또는 Wallpaper Engine에 가져와 적용합니다.

| 파일 형식 | 해상도 | 처리 방식 |
| --- | --- | --- |
| 이미지 PNG | HD, Full HD, QHD, 4K | 모델의 가로 출력에서 16:9 영역을 잘라 선택한 픽셀 크기로 저장 |
| 영상 MP4 | HD, Full HD, 4K | 영상 모델에 16:9, 선택 해상도, 6초 출력을 요청하고 모델 파일을 그대로 제공 |

PNG의 4K는 내보내기 크기입니다. 영상 미리보기는 무음 반복 재생하며 저장 파일에는 모델이 생성한 오디오가 포함될 수 있습니다.

## SSAFY GMS 설정

기본값은 OpenAI Image API와 Gemini Interactions API의 요청 형식을 사용합니다. **GMS 계정에서 실제로 활성화된 모델과 프록시 경로를 확인한 후 사용하세요.** 공개 자료에서 GMS의 이미지·영상 모델 허용 목록은 확인할 수 없었습니다. 아래 값은 연결을 위한 기본값이며 실제 GMS 접근 권한은 계정에서 확인해야 합니다.

| 환경 변수 | 기본값 또는 역할 |
| --- | --- |
| `GMS_KEY` | SSAFY GMS 발급 키. 운영체제에 `gms_key`를 설정해도 읽습니다. |
| `GMS_IMAGE_BASE_URL` | `https://gms.ssafy.io/gmsapi/api.openai.com/v1` |
| `GMS_IMAGE_MODEL` | `gpt-image-1.5` |
| `GMS_VIDEO_URL` | `https://gms.ssafy.io/gmsapi/generativelanguage.googleapis.com/v1beta/interactions` |
| `GMS_VIDEO_MODEL` | `gemini-omni-1.2-flash` |
| `GMS_VIDEO_AUTH` | `bearer` 기본. 프록시의 요구 사항에 따라 `google-header`로 변경 |
| `GMS_VIDEO_ENABLED` | `true` 기본. 이미지 전용 GMS 계정은 `false`로 설정 |
| `GMS_DAILY_LIMIT` | 프로세스당 UTC 기준 하루 12회 요청. 재시작 시 카운터 초기화 |
| `BIND_ADDRESS`, `PORT` | 로컬 기본값 `127.0.0.1:8080` |

이미지는 OpenAI 호환 `/images/edits` 또는 `/images/generations`와 Base64 PNG 응답이 필요합니다. 영상은 인라인 참조 사진과 동기 Base64 MP4 응답을 지원하는 Gemini Interactions 호환 경로가 필요합니다. 이미지·영상 호출은 생성 작업으로 등록되고, 브라우저가 상태를 조회합니다.

사진과 프롬프트는 사용자가 생성 버튼을 눌렀을 때만 GMS로 전송됩니다. 서버는 GMS 키를 환경 변수에서 읽고, 결과는 메모리에 최대 약 20분 또는 용량 한도까지 보관합니다. 공유 배포에서는 GMS 계정의 사용 범위를 확인하고, 서로 다른 서버 인스턴스에 공통 한도가 필요하면 외부에서 한도를 관리하세요.

- [OpenAI Image API](https://developers.openai.com/api/guides/image-generation)
- [Gemini Omni 영상 생성](https://aistudio.google.com/docs/omni)
- [Windows 배경 설정](https://support.microsoft.com/ko-kr/windows/experience/personalization/change-the-desktop-background-in-windows)
