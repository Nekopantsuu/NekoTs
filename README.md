# NekoTs

브라우저로 만화 사이트를 보면서 그림 속 대사를 그 자리에서 번역해 주는 안드로이드 앱.
스토어 없이 APK로 설치하고, 새 버전은 앱이 GitHub 릴리스에서 찾아 스스로 업데이트한다.

- 첫 화면: 내가 등록한 만화 사이트 목록
- 브라우저: 오른쪽 아래 고양이 버튼으로 번역 켜기/끄기 (켠 채로 길게 누르면 원문)
- 설정: 번역에 쓸 AI 모델과 API 키 (Gemini · GPT · Claude · Grok · DeepSeek · OpenRouter · OpenAI 호환 서버)

## 빌드

Android Studio로 열거나:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:testDebugUnitTest      # 단위 테스트
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease        # 서명된 배포판 (keystore.properties 필요)
```

디버그판은 패키지 이름 끝에 `.debug`가 붙어 배포판과 나란히 깔린다.

## 새 버전 내기

```bash
git tag v1.0.1 && git push origin v1.0.1
```

태그를 밀면 `.github/workflows/release.yml`이 서명된 APK를 만들어 릴리스에 올리고,
깔려 있는 앱은 다음에 켤 때 "새 버전이 나왔어요"를 띄운다. 버전 번호는 태그에서 나온다(각 자리 0~99).

처음 한 번 해 둘 일:

1. 저장소를 **공개**로 만든다 — 앱이 로그인 없이 릴리스를 읽는다. 저장소 이름은 `gradle.properties`의 `neko.updateRepo`.
2. 저장소 Settings → Secrets and variables → Actions 에 서명 정보를 넣는다.

   | 이름 | 값 |
   |---|---|
   | `KEYSTORE_BASE64` | `base64 -i release.keystore` 의 출력 |
   | `KEYSTORE_PASSWORD` | `keystore.properties`의 `storePassword` |
   | `KEY_ALIAS` | `keystore.properties`의 `keyAlias` |
   | `KEY_PASSWORD` | `keystore.properties`의 `keyPassword` |

`release.keystore`와 `keystore.properties`는 저장소에 올리지 않는다. **잃어버리면 같은 키로 서명할 수 없어
깔린 앱이 더는 업데이트되지 않는다** — 따로 백업해 둘 것.

## 구조

```
app/src/main/
  assets/neko.js        페이지에 넣는 스크립트: 만화 그림을 찾고 번역을 그 위에 그린다
  java/.../browser/     WebView와 번역 작업 관리, 그림 내려받기
  java/.../translate/   긴 그림 자르기 → 모델 호출 → 응답 해석 → 결과 저장
  java/.../llm/         회사별 연결 정보와 호출
  java/.../update/      GitHub 릴리스 확인·내려받기·설치
  java/.../ui/          화면(홈 · 사이트 등록 · 브라우저 · 설정)과 고양이 그림
```

번역은 그림을 읽을 수 있는(vision) 모델만 된다. 모델 이름은 자주 바뀌므로 설정의 "목록 불러오기"로
그 키가 지금 쓸 수 있는 모델을 받아 고르는 것이 안전하다.

## 함께 들어 있는 것

- `app/src/main/assets/text_det.onnx` — 글줄 검출 모델 PP-OCRv5 mobile det([PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR), Apache-2.0). 주 인식기(ML Kit)가 놓친 대사 자리를 찾는 데만 쓴다.
- ONNX Runtime(MIT)으로 그 모델을 돌린다. 버전은 1.22.0에 묶어 둔다 — 1.30부터 들어간 사용 통계 전송 코드가 없는 버전이다(`gradle/libs.versions.toml` 주석 참고).
