# ORCI Backend

합주온(ORCI) 백엔드 저장소입니다. 저장소 전체가 하나의 Spring Boot 프로젝트입니다. API 명세 v1.0(`docs/architecture/orci-service-design/api-spec.md`)을 `/api/v1` 아래에 구현하고 있습니다. 지금은 도메인 스키마(Entity 19개와 Flyway 마이그레이션)까지 들어 있고, API 연산은 아직 없습니다.

## 기술 스택

| 영역 | 선택 |
| --- | --- |
| 런타임 | Spring Boot 4.1, Java 21, Gradle 8.14 (Groovy DSL), 패키지 `com.thewings.orci` |
| 데이터 | PostgreSQL 17, Spring Data JPA(Hibernate). 스키마는 Flyway 마이그레이션(`src/main/resources/db/migration`)이 만들고 Hibernate는 검사만 합니다(`ddl-auto: validate`) |
| 테스트 | JUnit 5, Testcontainers(PostgreSQL 17), ArchUnit |
| 인증 | Spring Security(stateless). 토큰 발급은 아직 없어서 공개 경로 밖의 요청은 모두 `401`입니다 |
| API 문서 | springdoc OpenAPI: `/v3/api-docs`, `/swagger-ui.html` |
| 오류 응답 | 모든 4xx/5xx는 RFC 9457 `application/problem+json` |
| 코드 스타일 | [Google Java Style](https://google.github.io/styleguide/javaguide.html). 포맷은 Spotless + google-java-format, 검사는 Checkstyle(`config/checkstyle/google_checks.xml`) |

## 처음 세팅

1. JDK 21을 설치합니다. Gradle은 래퍼(`./gradlew`)로 포함되어 있어 따로 설치하지 않아도 됩니다.
2. Docker를 설치하고 실행합니다(Docker Desktop, OrbStack 등). 로컬 PostgreSQL과 테스트가 Docker를 씁니다.
3. (선택) `./gradlew spotlessInstallGitPrePushHook`을 실행합니다. push 전에 Spotless 포맷 검사를 돌리는 Git pre-push 훅이 설치됩니다.

## 로컬 실행

모든 명령은 저장소 루트에서 실행합니다.

```bash
cp .env.example .env            # 선택. 값을 바꿀 때만 필요합니다
docker compose up -d            # PostgreSQL 17 (localhost:5432, DB/사용자/비밀번호 orci)
set -a; source .env; set +a     # .env를 만들었다면 앱에도 같은 값을 넘깁니다
./gradlew bootRun               # http://localhost:8080 — 시작할 때 Flyway가 마이그레이션을 적용합니다
```

확인:

```bash
curl -s localhost:8080/actuator/health    # "status":"UP"
```

`docker compose down`은 컨테이너만 내립니다. 데이터까지 지우려면 `docker compose down -v`를 씁니다. 마이그레이션 이력과 맞지 않는 예전 로컬 DB(H2 시절 `ddl-auto`로 만든 테이블 등)는 지우고 새로 만듭니다.

## 자주 쓰는 명령

```bash
./gradlew test                                           # 테스트 (Docker 필요: Testcontainers가 postgres:17을 띄웁니다)
./gradlew spotlessApply                                  # 포맷 자동 정리
./gradlew spotlessCheck checkstyleMain checkstyleTest    # CI be-lint와 같은 검사
./gradlew build                                          # 컴파일 + 린트 + 테스트 + jar 생성
```

Docker 소켓이 `/var/run/docker.sock`에 없으면(OrbStack 등) Testcontainers가 Docker를 찾도록 `DOCKER_HOST`를 지정합니다. 예: `export DOCKER_HOST=unix://$HOME/.orbstack/run/docker.sock`.

통합 테스트는 `src/test/java/com/thewings/orci/support/IntegrationTestBase`를 상속합니다. 앱 전체를 PostgreSQL 컨테이너 위에 띄우고(Flyway 적용, Hibernate 검증), MockMvc와 고정 `Clock`(`2026-11-05T09:00:00Z`)을 줍니다. `architecture/ArchitectureTest`는 패키지 의존 방향을 검사합니다.

## 엔드포인트

| Method | Path | 인증 | 비고 |
| --- | --- | --- | --- |
| GET | `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html` | 공개 | API 문서 |
| GET | `/actuator/health` | 공개 | `status`가 `UP` |
| POST | `/api/v1/users`, `/api/v1/auth/login`, `/api/v1/auth/refresh` | 공개 | 명세의 공개 연산. 아직 구현되지 않아 `404`입니다 |

- 그 밖의 모든 경로는 인증이 필요합니다. 지금은 토큰을 발급하지 않으므로 `401`입니다.
- 예전 경로 `/api/auth/signup`, `/api/auth/login`, `/api/me`는 없습니다.
- CORS는 오리진 `http://localhost:5173`, 메서드 GET/POST/PUT/PATCH/DELETE/OPTIONS, 헤더 `Authorization`·`Content-Type`을 허용합니다.

## 환경 변수

| 변수 | 설정 키 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `DB_URL` | `spring.datasource.url` | `jdbc:postgresql://localhost:5432/orci` | 앱이 접속할 PostgreSQL |
| `DB_USER` / `DB_PASSWORD` | `spring.datasource.username` / `password` | `orci` / `orci` | 앱과 `compose.yaml`의 PostgreSQL이 함께 씁니다 |
| `DB_NAME` / `DB_PORT` | (`compose.yaml`만) | `orci` / `5432` | 컨테이너의 데이터베이스 이름과 호스트 포트 |

예시 값은 [`.env.example`](.env.example)에 있습니다.

## 프로젝트 구성

```
.editorconfig, .gitattributes, .gitignore, LICENSE
AGENTS.md                                코딩 에이전트용 가이드 (브랜치·PR 규칙)
build.gradle, settings.gradle            Gradle 빌드 설정 (Groovy DSL)
gradlew, gradlew.bat, gradle/wrapper/    Gradle 래퍼 8.14.3
config/checkstyle/                       google_checks.xml, checkstyle-suppressions.xml
.github/                                 CI 워크플로(be-ci.yml, pr-title.yml), dependabot.yml, PR 템플릿
compose.yaml                             로컬 PostgreSQL 17
.env.example                             환경 변수 예시
docs/                                    ORCI-Docs 서브모듈 (공통 문서, API 명세·ERD)
src/main/java/com/thewings/orci/
├── OrciApplication.java
├── common/    id(Ids·UuidV7·UuidEntity), time(Clock 빈), json(JsonPayloads), GlobalExceptionHandler, OpenApiConfig
├── security/  SecurityConfig
├── account/   User, RefreshToken (계정)
├── org/       PartGroup, Membership, Announcement (조직)
├── score/     Instrument, Score, ScorePart, ScoreVersion, ScoreFile (악보·파트·버전)
├── notation/  Measure, MusicElement, Annotation, AccompanimentPart (마디·요소·필기·반주)
├── practice/  PracticeSession, PracticeRun, ComprehensiveFeedback, PracticeReport (연습·결과)
└── jobs/      ProcessingJob (비동기 작업)
src/main/resources/application.yml       설정
src/main/resources/db/migration/         Flyway 마이그레이션 (V1__baseline.sql: 테이블·제약·인덱스·악기 시드)
src/test/java/com/thewings/orci/
├── support/       IntegrationTestBase
├── schema/        스키마·시작 검사 (AT-01~AT-05)
└── architecture/  ArchitectureTest (AT-06)
```

패키지 의존 방향(오른쪽이 왼쪽을 import): `common` ← `security` ← `account` ← `org` ← `score` ← `notation` ← `practice`. `jobs`는 `common`만 import하고 `score`·`notation`·`ops`만 `jobs`를 import합니다. `infra`·`ops`는 아무도 import하지 않습니다. `ArchitectureTest`가 이 규칙을 검사합니다.

## 새 도메인 추가하기

파일은 `src/main/java/com/thewings/orci/` 아래 알맞은 패키지에 만듭니다.

1. Entity는 `common.id.UuidEntity`를 상속하고 생성자에서 `super(Ids.next())`로 UUIDv7 키를 받습니다. 키 컬럼 이름은 `@AttributeOverride(name = "id", column = @Column(name = "..._id"))`로 정합니다.
2. 다른 패키지의 Entity는 `@ManyToOne`이 아니라 `UUID` 컬럼으로 참조합니다. 외래 키는 마이그레이션에만 둡니다.
3. enum은 `@Enumerated(EnumType.STRING)`과 `varchar` 컬럼 + `CHECK` 제약으로 저장합니다. JSON payload는 `@JdbcTypeCode(SqlTypes.JSON) String` 속성과 `jsonb` 컬럼으로 두고, DTO와는 `JsonPayloads`로 `Map<String, Object>`로 바꿉니다. 시각은 `Instant` ↔ `timestamptz`이고 현재 시각은 `Clock` 빈에서 읽습니다.
4. 스키마 변경은 새 마이그레이션 파일 `V{기능번호}_{n}__설명.sql`로만 합니다. 병합된 마이그레이션(`V1__baseline.sql` 포함)은 고치지 않습니다.
5. 요청·응답은 record로 만듭니다. 공개 경로가 필요하면 `security/SecurityConfig.java`에 추가합니다.

public 타입과 메서드(생성자 포함)에는 Javadoc이 필수입니다. `@Override` 메서드와 단순 getter는 예외입니다. Javadoc이 빠지면 `checkstyleMain`이 실패합니다.

## CI (PR 병합 필수 체크)

`pr-title` · `be-lint` · `be-test`

- `pr-title`: PR 제목이 Conventional Commits 형식인지 검사합니다.
- `be-lint`: `./gradlew spotlessCheck checkstyleMain checkstyleTest`
- `be-test`: `./gradlew build -x spotlessCheck -x checkstyleMain -x checkstyleTest` (러너의 Docker로 Testcontainers를 띄웁니다)

팀 규칙(브랜치, 커밋, 리뷰)은 Docs 저장소의 `docs/rules/team-workflow.md`를 따릅니다.
