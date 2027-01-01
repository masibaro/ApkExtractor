# ApkExtractor

설치된 앱의 APK를 추출하는 Android 앱입니다. 시스템 앱 포함 전체 앱 목록에서 검색·선택해 base APK와 split APK를 함께 추출할 수 있습니다.

## 기능

- 앱 검색(이름/패키지명), 시스템 앱 표시 토글, 정렬(이름/용량/설치일/업데이트일)
- 앱을 누르면 `Download/ApkExtractor/`에 저장하거나 공유 (split APK는 `.apks` zip으로 묶음)
- 길게 눌러 여러 앱을 선택해 한 번에 저장/공유
- 진행률과 항목별 실패 표시. 다시 추출해도 기존 다운로드는 유지되고, 완성된 새 파일은 필요하면 Android가 구분되는 이름으로 저장합니다.
- 공유 파일은 공유마다 별도 경로를 씁니다. 앱은 24시간이 지났거나, 캐시가 512 MiB를 넘으면 한 시간 이상 지난 공유만 정리합니다. Android 자체 캐시 삭제는 별개입니다.
- 한국어/영어 지원

## 빌드

최소 Android 10(API 29), 컴파일·타깃 SDK 36입니다. 로컬에서는 JDK 17, Android Platform 36, Build-Tools 36.0.0을 설치하고 `./gradlew testDebugUnitTest lintDebug assembleDebug`를 실행하세요(Windows는 `gradlew.bat`). PR과 `main`에서 이 검증을 실행하고, `main`의 릴리스 작업만 기존 키로 서명한 APK를 아티팩트에 올립니다. 배포 전 `versionCode`를 직전 배포보다 높이고 Android 15/16에서 화면 여백, 저장과 공유를 확인하세요.

## 참고

설치 앱을 검색하고 추출하는 핵심 기능에 `QUERY_ALL_PACKAGES`를 사용합니다. Play에 제출하려면 [광범위한 앱 가시성 허용 요건](https://support.google.com/googleplay/android-developer/answer/10158779)과 [타깃 SDK 요건](https://support.google.com/googleplay/android-developer/answer/11926878)을 별도로 확인하고 권한을 선언해야 합니다.
