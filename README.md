# 목우촌 멍수무강 앱

[moguchonforpet.co.kr](https://moguchonforpet.co.kr/) (아임웹) 쇼핑몰을 감싼 Android · iOS 앱.
nachocode 로 만들어 스토어에 올라가 있던 앱을 **같은 패키지명 / 번들 ID 로 이어받아** 직접 빌드·관리한다.
기존 설치 사용자는 스토어 "업데이트"로 새 앱을 받고, 로그인(쿠키)은 다시 해야 할 수 있다.

홈 화면 아이콘과 시작 화면(스플래시)을 **기간별로** 바꿀 수 있고, 일정은
`https://blog.moguchonforpet.co.kr/admin/app-logo/` 에서 관리한다.

```
android/   Kotlin · WebView 앱 (Gradle)
ios/       Swift · WKWebView 앱 (XcodeGen → GitHub Actions 에서 빌드)
server/    Cloudflare Worker: 앱 설정 API(/config, /img) + 관리 화면(/admin)
branding/  아이콘 원본(1024px PNG)과 목록(icons.json)
tools/     make_icons.py — 아이콘 원본으로 Android·iOS 아이콘 리소스 생성
```

## 고정값 (바꾸면 기존 사용자가 업데이트를 못 받는다)

| | Android | iOS |
|---|---|---|
| 식별자 | `com.imweb.appS2025102702bf3e352b8b5_3c5cc1838aba5` | `kr.co.moguchonforpet.ios` (팀 `73WXX2ZVR3`) |
| 최소 OS | API 24 (Android 7.0) | iOS 15.0 |
| 버전 | versionCode 120001 / 2.0.1 (120000 / 2.0.0 = 첫 자체 빌드, 기존 마지막 112109 / 1.0.6) | 13.0.1 (13.0.0 = 첫 자체 빌드, 기존 마지막 12.0.5) |
| 런처 진입점 | 기본 아이콘 alias 이름 `com.nachocode.project.main.splash.FirstActivity` (nachocode 앱의 실행 화면 이름. 바꾸면 업데이트 뒤 홈 화면 아이콘이 사라질 수 있다) | - |

## 카카오 로그인

아임웹의 "카카오로 시작하기" 는 카카오계정(아이디·비밀번호) 화면으로 가는 주소다. 앱은 카카오톡이 깔린 기기에서 이 이동을 가로채,
사이트에 이미 있는 카카오 JS SDK 를 **카카오 앱 1276851 의 JavaScript 키**로 다시 초기화하고 같은 로그인(같은 redirect_uri · state)을 연다.
카카오톡 앱에서 동의하면 페이지가 `/oauth?code=` 로 넘어가고 아임웹이 REST 키로 토큰을 받는다. 카카오톡이 없거나 SDK 가 없으면 원래 화면으로 간다.

- 키: Android `secrets/kakao.properties` 의 `jsKey=` · iOS 저장소 Secret `KAKAO_JS_KEY` (둘 다 저장소에 올리지 않음). 비어 있으면 카카오계정 로그인만 된다.
- 사이트의 `Kakao.init` 키는 카카오 로그인이 꺼진 다른 카카오 앱의 키라 그대로 쓰면 KOE004 가 난다.
- 아임웹 카카오싱크의 "Android 네이티브 로그인" 옵션은 nachocode 전용이라 켤 수 없다(기존 앱도 쓰지 않았다).

## 아이콘 · 스플래시 일정이 동작하는 방식

1. 관리자가 블로그 관리 화면에서 일정(기간 · 아이콘 · 스플래시 이미지 · 배경색)을 저장한다.
   블로그(Cloudflare Pages)의 `/admin/app-logo/*` 는 블로그 관리자 로그인 뒤 이 저장소의 Worker 로 전달된다
   (블로그 저장소 `functions/admin/app-logo/[[path]].js`, 비밀 헤더 `x-proxy-secret`).
2. 앱은 실행할 때마다 `https://mungsu-app-api.leehyosik.workers.dev/config` 를 받아 저장하고 스플래시 이미지를 미리 내려받는다.
3. 지금 시각에 해당하는 일정(겹치면 시작이 가장 늦은 것)을 기기에서 고른다. 오프라인이어도 저장해 둔 일정으로 바뀐다.
   - 스플래시: 다음 실행부터 반영.
   - 아이콘: Android 는 앱을 나갈 때 런처 아이콘이 바뀐다. iOS 는 앱을 열 때 바뀌며, 시스템이 "아이콘이 변경되었습니다" 알림을 띄운다(막을 수 없음).

**홈 화면 아이콘은 앱에 들어 있는 것으로만 바뀐다** (스토어 정책상 아이콘 이미지를 서버에서 내려받아 쓸 수 없음).
그래서 관리 화면에서 올린 아이콘은 다음 앱 업데이트에 넣어야 홈 화면에 보인다:

1. 관리 화면 "홈 화면 아이콘" 에서 이름과 이미지(정사각형 1024px 이상)를 올린다. 브라우저가 흰 배경 1024×1024 로 맞춰 올린다.
   올린 아이콘은 "앱 업데이트 필요" 로 표시되고 일정에 바로 고를 수 있다. 그 아이콘이 없는 앱(업데이트 전)은 기본 아이콘을 쓴다.
2. `python -I tools/make_icons.py --pull` — 올린 아이콘을 `branding/` 에 추가하고 Android·iOS 아이콘 리소스,
   `AndroidManifest.xml` 의 `Icon_<key>` alias, `ios/project.yml` 의 대체 아이콘 목록까지 만든다 (`secrets/app-proxy.env` 필요).
3. 앱 빌드 · 출시, `server` 배포 → 관리 화면에서 "앱에 들어 있음" 으로 바뀌고, 서버에 올려 둔 원본은 다음 저장 때 정리된다.

관리 화면을 거치지 않으려면 `branding/icons/<key>.png` 와 `branding/icons.json` 의 `{ "key", "label" }` 을 직접 넣고 2번부터 한다
(key 는 영소문자로 시작하는 영소문자·숫자 2~20자. Android alias·iOS 아이콘 이름에 그대로 쓰이므로 출시 뒤에는 바꾸지 않는다).

## Worker (server/)

```sh
cd server
npm test            # 일정 계산 로직 테스트
npx wrangler dev    # 로컬: http://127.0.0.1:8787 (server/.dev.vars 에 PROXY_SECRET=...)
npx wrangler deploy
npx wrangler secret put PROXY_SECRET   # 블로그 Pages 의 APP_PROXY_SECRET 과 같은 값
```

데이터는 KV(`APP` 바인딩)에 저장한다: `state`(일정·올린 아이콘 목록 JSON), `img:<sha256>.<ext>`(스플래시·올린 아이콘 이미지, 쓰지 않게 되면 자동 삭제).

## Android 빌드 · 출시

JDK 21 로 빌드한다 (JDK 25 는 Gradle 이 버전 "25.0.3" 을 못 읽어 실패). PowerShell: `$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"`

```sh
cd android
./gradlew assembleDebug                      # 시험용 APK
./gradlew bundleRelease                      # 스토어용 AAB (업로드 키로 서명)
```

- 업로드 키: `secrets/upload-keystore.jks` + `secrets/keystore.properties` (저장소에 올리지 않음, 따로 백업 필수).
- 카카오톡으로 로그인: `secrets/kakao.properties` 에 `jsKey=<카카오 앱 1276851 JavaScript 키>` (위 "카카오 로그인").
- Play 앱 서명은 Google 이 관리한다. nachocode 가 쓰던 업로드 키 대신 새 업로드 키를 쓰려면
  Play Console → 앱 무결성 → 앱 서명 → **업로드 키 재설정 요청** 에 `upload_certificate.pem` 을 올린다 (승인까지 보통 1~2일).
- 푸시: Firebase 콘솔의 `google-services.json` 을 `android/app/` 에 두면 켜진다(저장소에 올리지 않음).
- 로컬 설정 서버로 시험: `./gradlew assembleDebug -PconfigUrl=http://127.0.0.1:8789/config` + `adb reverse tcp:8789 tcp:8789`.

## iOS 빌드 · 출시 (GitHub Actions)

`.github/workflows/ios.yml`

- `ios/` 를 바꿔 푸시하면 서명 없이 컴파일만 확인한다.
- Actions → **iOS** → Run workflow → "TestFlight 업로드" 체크 → 서명해서 App Store Connect 로 올린다.
  그 뒤 App Store Connect 에서 같은 버전 번호의 App Store 버전에 빌드를 골라 심사에 제출한다.

저장소 Settings → Secrets and variables → Actions 에 등록:

| 이름 | 값 |
|---|---|
| `ASC_KEY_ID` | App Store Connect → 사용자 및 액세스 → 통합 → 팀 키 (역할: **Admin**) 의 키 ID |
| `ASC_ISSUER_ID` | 같은 화면의 Issuer ID |
| `ASC_KEY_P8_BASE64` | 내려받은 `AuthKey_XXXX.p8` 을 base64 로 바꾼 값 |
| `IOS_DIST_P12_BASE64` | Apple Distribution 인증서 + 개인 키(p12)를 base64 로 바꾼 값 (로컬 원본: `secrets/ios_dist.p12`) |
| `IOS_DIST_P12_PASSWORD` | 그 p12 의 암호 (`secrets/ios_dist.properties`) |
| `IOS_APPSTORE_PROFILE_BASE64` | 그 인증서로 만든 App Store 프로파일 "moguchon GitHub Actions AppStore" 를 base64 로 바꾼 값 |
| `GOOGLE_SERVICE_INFO_PLIST_BASE64` | Firebase 콘솔의 `GoogleService-Info.plist` 를 base64 로 바꾼 값 |
| `KAKAO_JS_KEY` | 카카오 개발자 콘솔 → 앱 1276851 → 플랫폼 키 → JavaScript 키 (카카오톡으로 로그인) |

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("AuthKey_XXXX.p8")) | gh secret set ASC_KEY_P8_BASE64
```

업로드는 고정 인증서로 **수동 서명**한다. 자동 서명은 팀에 등록된 기기가 있어야 하고, CI 가 실행마다 개발 인증서를 새로 만든다.
인증서와 프로파일은 2027-12-18 에 만료된다. 만료되기 전에 새로 만들어 위 Secrets 3개를 바꾼다.

## 푸시 보내기

앱은 Firebase 토픽 `all`(전체), `android`, `ios` 를 구독한다.
Firebase 콘솔 → Messaging → 새 캠페인 → 대상: 주제 `all`. 알림을 누르면 열 주소는 맞춤 데이터 `link` 에
`https://moguchonforpet.co.kr/...` 형태로 넣는다(이 도메인만 열림).

nachocode 대시보드·아임웹 자동 푸시는 nachocode 에 등록된 기기 토큰으로 보내므로, 새 앱으로 바뀐 기기에는 가지 않는다.

## nachocode 에서 옮기기 체크리스트

- [x] 실제 기간별 아이콘 디자인으로 샘플 교체 (크리스마스 `christmas` · 설날 `seollal`, 2026-12-20)
- [ ] Play 업로드 키 재설정 승인 → 새 AAB 를 내부 테스트 → 프로덕션
- [ ] App Store Connect API 키 · Secrets 등록 → TestFlight → 심사 → 출시
- [ ] 두 스토어 모두 새 버전이 퍼진 뒤 기존 사용자 업데이트 · 로그인 · 결제 · 푸시 확인
- [ ] 아임웹 사이트에 넣은 nachocode SDK 스크립트(`cdn.nachocode.io/.../client-sdk.min.js`) 제거
- [ ] App Store Connect 에서 nachocode 에 줬던 API 키 폐기
- [ ] nachocode 구독 해지
