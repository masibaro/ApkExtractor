# ApkExtractor

설치된 앱의 APK를 추출하는 Android 앱입니다. 시스템 앱 포함 전체 앱 목록에서 검색·선택해 base APK와 split APK를 함께 추출할 수 있습니다.

## 빌드

GitHub Actions의 Build APK 워크플로가 push마다 디버그 APK를 빌드해 아티팩트로 올립니다. 로컬에서는 JDK 17과 Gradle 8.7 이상에서 `gradle assembleDebug`를 실행하세요.
