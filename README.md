# ORCI Backend

합주온(ORCI) 백엔드 저장소입니다. 저장소 전체가 하나의 Spring Boot 프로젝트입니다. 회원가입, 로그인, 내 정보 조회 API가 들어 있습니다.

## 기술 스택

| 영역 | 선택 |
| --- | --- |
| 런타임 | Spring Boot 4.1, Java 21, Gradle 8.14 (Groovy DSL), 패키지 `com.thewings.orci` |
| 인증 | Spring Security(stateless), jjwt 기반 JWT HS256, `PasswordEncoder`를 통한 BCrypt |
| 데이터 | Spring Data JPA. 기본은 H2 인메모리, `postgres` 프로파일에서는 PostgreSQL |
| API 문서 | springdoc OpenAPI: `/v3/api-docs`, `/swagger-ui.html` |
| 오류 응답 | 모든 4xx/5xx는 RFC 9457 `application/problem+json`. 검증 오류 400에는 `errors[{field,message}]`가 추가됩니다 |
| 코드 스타일 | [Google Java Style](https://google.github.io/styleguide/javaguide.html). 포맷은 Spotless + google-java-format, 검사는 Checkstyle(`config/checkstyle/google_checks.xml`) |

## 처음 세팅

1. JDK 21을 설치합니다. Gradle은 래퍼(`./gradlew`)로 포함되어 있어 따로 설치하지 않아도 됩니다.
2. (선택) `./gradlew spotlessInstallGitPrePushHook`을 실행합니다. push 전에 Spotless 포맷 검사를 돌리는 Git pre-push 훅이 설치됩니다.

## 자주 쓰는 명령

모든 명령은 저장소 루트에서 실행합니다.

```bash
./gradlew bootRun                                        # http://localhost:8080 (H2 인메모리, 재시작하면 데이터 초기화)
./gradlew test                                           # src/test/java/com/thewings/orci/AuthFlowTest.java
./gradlew spotlessApply                                  # 포맷 자동 정리
./gradlew spotlessCheck checkstyleMain checkstyleTest    # CI be-lint와 같은 검사
./gradlew build                                          # 컴파일 + 린트 + 테스트 + jar 생성
```

`AuthFlowTest`는 `@SpringBootTest`와 MockMvc로 인증 계약 흐름을 검사합니다. 회원가입, 중복 가입, 로그인 후 내 정보 조회, 토큰 없는 요청, 잘못된 비밀번호, 검증 오류, OpenAPI 문서를 확인합니다.

빠른 확인(`./gradlew bootRun` 실행 중):

```bash
curl -s -X POST localhost:8080/api/auth/signup -H 'Content-Type: application/json' -d '{"email":"a@b.com","password":"secret123"}'
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' -d '{"email":"a@b.com","password":"secret123"}' | sed 's/.*"accessToken":"\([^"]*\)".*/\1/')
curl -s localhost:8080/api/me -H "Authorization: Bearer $TOKEN"
```

PostgreSQL로 실행:

```bash
cp .env.example .env          # 필요하면 값 수정
set -a; source .env; set +a
SPRING_PROFILES_ACTIVE=postgres ./gradlew bootRun
```

기본값은 `localhost:5432`의 데이터베이스 `orci`, 사용자 `orci`, 비밀번호 `orci`입니다. 환경이 다르면 `.env`의 값을 바꿉니다.

## 엔드포인트

| Method | Path | 인증 | 성공 | 오류 (모두 `application/problem+json`) |
| --- | --- | --- | --- | --- |
| POST | `/api/auth/signup` | 공개 | 201 `{id,email}` | 400 (`errors[{field,message}]` 포함), 409 (title `Email already registered`) |
| POST | `/api/auth/login` | 공개 | 200 `{accessToken,tokenType:"Bearer",expiresIn}` | 400, 401 (title `Unauthorized`, `WWW-Authenticate` 헤더 없음) |
| GET | `/api/me` | Bearer | 200 `{id,email}` | 401 |
| GET | `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html`, `/actuator/health` | 공개 | 200 또는 리다이렉트 | |

- 그 밖의 모든 경로는 `Authorization: Bearer <jwt>` 헤더가 필요합니다.
- 회원가입의 `email`은 이메일 형식이어야 하고, `password`는 8~72자여야 합니다. 로그인은 두 필드 모두 비어 있으면 안 됩니다.
- JWT는 HS256으로 서명합니다. 클레임은 `sub`(사용자 id 문자열), `email`, `iat`, `exp`입니다.
- CORS는 오리진 `http://localhost:5173`, 메서드 GET/POST/PUT/PATCH/DELETE/OPTIONS, 헤더 `Authorization`·`Content-Type`을 허용합니다.

요청·응답 본문과 오류 형식은 [`docs/backend/auth-contract.md`](docs/backend/auth-contract.md)에 있습니다.

## 환경 변수

| 변수 | 설정 키 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `JWT_SECRET` | `app.jwt.secret` | `dev-only-change-me-orci-jwt-secret-0123456789` | 개발 전용 값입니다. 32바이트 이상이어야 하고, 공유·배포 환경에서는 반드시 바꿉니다 |
| `JWT_EXPIRES_IN_SECONDS` | `app.jwt.expires-in-seconds` | `86400` | 토큰 만료 시간(초) |
| `DB_URL` | `spring.datasource.url` | `jdbc:postgresql://localhost:5432/orci` | `postgres` 프로파일에서만 사용 |
| `DB_USER` / `DB_PASSWORD` | `spring.datasource.username` / `password` | `orci` / `orci` | `postgres` 프로파일에서만 사용 |

`postgres` 프로파일은 `SPRING_PROFILES_ACTIVE=postgres`로 켭니다. 예시 값은 [`.env.example`](.env.example)에 있습니다.

## 프로젝트 구성

```
.editorconfig, .gitattributes, .gitignore, LICENSE
AGENTS.md                                코딩 에이전트용 가이드 (브랜치·PR 규칙)
build.gradle, settings.gradle            Gradle 빌드 설정 (Groovy DSL)
gradlew, gradlew.bat, gradle/wrapper/    Gradle 래퍼 8.14.3
config/checkstyle/                       google_checks.xml, checkstyle-suppressions.xml
.github/                                 CI 워크플로(be-ci.yml, pr-title.yml), dependabot.yml, PR 템플릿
.env.example                             환경 변수 예시
docs/                                    ORCI-Docs 서브모듈 (공통 문서)
docs/backend/auth-contract.md            인증 API 계약 (BE 전용, ORCI-Docs .gitignore 대상)
src/main/java/com/thewings/orci/
├── OrciApplication.java
├── auth/      AuthController, AuthService, SignupRequest, LoginRequest, TokenResponse, UserResponse
├── user/      User(엔티티: id, email, passwordHash), UserRepository, MeController
├── security/  SecurityConfig, JwtProvider, JwtAuthFilter, AuthenticatedUser
└── common/    GlobalExceptionHandler, EmailAlreadyRegisteredException, OpenApiConfig, ProblemDetailSchema
src/main/resources/application.yml       기본(H2)·postgres 프로파일
src/test/java/com/thewings/orci/AuthFlowTest.java
```

## 새 도메인 추가하기

예시는 `post` 도메인입니다. 파일은 `src/main/java/com/thewings/orci/` 아래에 만듭니다.

1. `post/Post.java`: `@Entity`. `user/User.java`의 형태를 따릅니다.
2. `post/PostRepository.java`: `extends JpaRepository<Post, Long>`.
3. `post/PostController.java`: `@RestController @RequestMapping("/api/posts")`. 요청·응답은 이름이 `…Request` / `…Response`로 끝나는 record로 만듭니다. 이 이름이 프론트엔드가 생성하는 타입 이름이 됩니다.
   로그인 사용자는 `@AuthenticationPrincipal AuthenticatedUser me` 파라미터로 받습니다(`user/MeController.java` 참고).
4. 공개 경로가 필요하면 `security/SecurityConfig.java`의 `PUBLIC_PATHS`에 추가합니다.
5. 새 오류는 `common/`에 예외 클래스를 추가하고, `GlobalExceptionHandler`에 `@ExceptionHandler`를 하나 추가합니다.
6. 테이블은 Hibernate가 `ddl-auto`로 만듭니다. 기본(H2)은 `create-drop`, `postgres` 프로파일은 `update`입니다. 별도 마이그레이션 도구는 아직 없습니다.

public 타입과 메서드(생성자 포함)에는 Javadoc이 필수입니다. `@Override` 메서드는 예외입니다. Javadoc이 빠지면 `checkstyleMain`이 실패합니다.

## CI (PR 병합 필수 체크)

`pr-title` · `be-lint` · `be-test`

- `pr-title`: PR 제목이 Conventional Commits 형식인지 검사합니다.
- `be-lint`: `./gradlew spotlessCheck checkstyleMain checkstyleTest`
- `be-test`: `./gradlew build -x spotlessCheck -x checkstyleMain -x checkstyleTest`

팀 규칙(브랜치, 커밋, 리뷰)은 Docs 저장소의 `docs/team-workflow.md`를 따릅니다.
