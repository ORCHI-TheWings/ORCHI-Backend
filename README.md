# ORCI Backend

합주온(ORCI) 백엔드 저장소입니다. `be/`(Spring Boot)와 `ai/`(Python 추론 서버)를 함께 관리합니다.

| 폴더 | 내용 | 스타일 가이드 | 포매터 / 린터 |
| --- | --- | --- | --- |
| `be/` | Spring Boot API 서버 | [Google Java](https://google.github.io/styleguide/javaguide.html) | Spotless + google-java-format / Checkstyle (google_checks.xml) |
| `ai/` | AI 추론 서버 (Python 3.11) | [Google Python](https://google.github.io/styleguide/pyguide.html) | ruff format / ruff check + mypy |

## 처음 세팅

1. `be/`: JDK 21을 설치하면 아래 Gradle 명령을 바로 실행할 수 있습니다.
   Spring Boot를 추가할 때는 Spring Initializr의 플러그인, 의존성, 소스를 [기존 Gradle 설정](be/build.gradle)에 병합합니다.
2. `ai/`: `python -m venv .venv` 후 `pip install -r requirements-dev.txt` (+ 프로젝트 의존성).
3. (선택) `pip install pre-commit && pre-commit install` (ai/ 커밋 전 자동 검사)

## 자주 쓰는 명령

```bash
# BE
cd be
./gradlew spotlessApply                                  # 포맷 자동 정리
./gradlew spotlessCheck checkstyleMain checkstyleTest    # CI와 동일한 검사
./gradlew build                                          # 컴파일 + 테스트 + 빌드

# AI
cd ai
ruff format . && ruff check . --fix
mypy .
pytest
```

## CI (PR 병합 필수 체크)

`pr-title` · `be-lint` · `be-test` · `ai-lint` · `ai-test`

팀 규칙(브랜치, 커밋, 리뷰)은 Docs 저장소의 `docs/team-workflow.md`를 따릅니다.
