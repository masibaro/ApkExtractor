# ApkExtractor

설치된 앱의 APK를 추출하는 Android 앱입니다. 시스템 앱 포함 전체 앱 목록에서 검색·선택해 base APK와 split APK를 함께 추출할 수 있습니다.

## 기능

- 앱 검색(이름/패키지명), 시스템 앱 표시 토글, 정렬(이름/용량/설치일/업데이트일)
- 앱을 누르면 `Download/ApkExtractor/`에 저장하거나 공유 (split APK는 `.apks` zip으로 묶음)
- 길게 눌러 여러 앱을 선택해 한 번에 저장/공유
- 진행률 표시, 같은 이름 파일은 덮어쓰기
- 한국어/영어 지원

## 빌드

최소 Android 10(API 29). GitHub Actions의 Build APK 워크플로가 push마다 APK를 빌드해 아티팩트로 올립니다. 로컬에서는 JDK 17에서 `./gradlew assembleDebug`를 실행하세요.

## 참고

`QUERY_ALL_PACKAGES` 권한을 사용합니다. Play 스토어에 배포하려면 Play Console에서 사용 사유 선언이 필요합니다.
