# ORCI Backend

합주온(ORCI) 백엔드 저장소입니다. 저장소 전체가 하나의 Spring Boot 프로젝트입니다. API 명세 v1.0(`docs/architecture/orci-service-design/api-spec.md`)을 `/api/v1` 아래에 구현하고 있습니다. 지금은 도메인 스키마(Entity 19개와 Flyway 마이그레이션)와 인증·사용자 연산 9개가 들어 있습니다.

## 기술 스택

| 영역 | 선택 |
| --- | --- |
| 런타임 | Spring Boot 4.1, Java 21, Gradle 8.14 (Groovy DSL), 패키지 `com.thewings.orci` |
| 데이터 | PostgreSQL 17, Spring Data JPA(Hibernate). 스키마는 Flyway 마이그레이션(`src/main/resources/db/migration`)이 만들고 Hibernate는 검사만 합니다(`ddl-auto: validate`) |
| 객체 저장소 | MinIO 호환 S3 서버(`pgsty/silo:RELEASE.2026-09-16T00-00-00Z`), AWS SDK for Java v2(`software.amazon.awssdk:s3`, path-style). 앱 시작 시 버킷이 없으면 자동 생성합니다 |
| 테스트 | JUnit 5, Testcontainers(PostgreSQL 17, MinIO), ArchUnit |
| 인증 | Spring Security(stateless). access 토큰은 HS256 JWT(jjwt), refresh 토큰은 DB에 해시로 저장하는 불투명 토큰이며 쓸 때마다 교체됩니다. 비밀번호는 BCrypt |
| API 문서 | springdoc OpenAPI: `/v3/api-docs`, `/swagger-ui.html` |
| 오류 응답 | 모든 4xx/5xx는 RFC 9457 `application/problem+json`. 도메인 거부 사유는 확장 필드 `code` |
| 코드 스타일 | [Google Java Style](https://google.github.io/styleguide/javaguide.html). 포맷은 Spotless + google-java-format, 검사는 Checkstyle(`config/checkstyle/google_checks.xml`) |

## 처음 세팅

1. JDK 21을 설치합니다. Gradle은 래퍼(`./gradlew`)로 포함되어 있어 따로 설치하지 않아도 됩니다.
2. Docker를 설치하고 실행합니다(Docker Desktop, OrbStack 등). 로컬 PostgreSQL과 테스트가 Docker를 씁니다.
3. (선택) `./gradlew spotlessInstallGitPrePushHook`을 실행합니다. push 전에 Spotless 포맷 검사를 돌리는 Git pre-push 훅이 설치됩니다.

## 로컬 실행

모든 명령은 저장소 루트에서 실행합니다.

### 1) 로컬 JVM(`bootRun`)으로 실행

```bash
cp .env.example .env                    # 처음 한 번. 로컬 개발용 JWT_SECRET·STORAGE_ACCESS_KEY·STORAGE_SECRET_KEY가 들어 있습니다
docker compose up -d postgres minio     # PostgreSQL 17 (localhost:5432) + MinIO (localhost:9000, 콘솔 9001)
set -a; source .env; set +a             # 앱에 .env 값을 넘깁니다. JWT_SECRET과 저장소 자격 증명이 없으면 시작하지 않습니다
./gradlew bootRun                       # http://localhost:8080 — 시작할 때 Flyway 적용 및 저장소 버킷 확인
```

### 2) Docker Compose로 앱까지 함께 실행

```bash
cp .env.example .env                    # 처음 한 번
docker compose up -d --build            # PostgreSQL 17 + MinIO + app (localhost:8080)
```

`compose.yaml`의 `app` 서비스는 내부 주소 `http://minio:9000`(`STORAGE_ENDPOINT`)으로 MinIO에 접속하고, presigned URL은 클라이언트가 닿을 수 있는 `STORAGE_PUBLIC_ENDPOINT`(기본 `http://localhost:9000`, 배포 환경에서는 `https://storage.<도메인>`)로 서명합니다.

확인:

```bash
curl -s localhost:8080/actuator/health    # "status":"UP"
```

`docker compose down`은 컨테이너만 내립니다. 데이터까지 지우려면 `docker compose down -v`를 씁니다. 마이그레이션 이력과 맞지 않는 예전 로컬 DB(H2 시절 `ddl-auto`로 만든 테이블 등)는 지우고 새로 만듭니다.

## 자주 쓰는 명령

```bash
./gradlew test                                           # 테스트 (Docker 필요: Testcontainers가 postgres:17과 MinIO를 띄웁니다)
./gradlew spotlessApply                                  # 포맷 자동 정리
./gradlew spotlessCheck checkstyleMain checkstyleTest    # CI be-lint와 같은 검사
./gradlew build                                          # 컴파일 + 린트 + 테스트 + jar 생성
```

Docker 소켓이 `/var/run/docker.sock`에 없으면(OrbStack 등) Testcontainers가 Docker를 찾도록 `DOCKER_HOST`를 지정합니다. 예: `export DOCKER_HOST=unix://$HOME/.orbstack/run/docker.sock`.

테스트에는 환경 변수가 필요 없습니다. 테스트 전용 설정 `src/test/resources/config/application.yml`이 테스트용 JWT 키와 저장소 키를 줍니다(Spring Boot는 `classpath:/config/application.yml`을 메인 `application.yml`에 더해 읽고 이쪽을 우선하며, 통합 테스트는 MinIO 컨테이너 자격 증명으로 덮어씁니다). 통합 테스트는 `src/test/java/com/thewings/orci/support/IntegrationTestBase`를 상속합니다. 앱 전체를 PostgreSQL·MinIO 컨테이너 위에 띄우고(Flyway 적용, Hibernate 검증, 버킷 자동 생성), MockMvc와 고정 `Clock`(`2026-11-05T09:00:00Z`)을 줍니다. 계정과 토큰이 필요하면 `support/AuthFixtures`로 공개 API를 거쳐 만듭니다(모든 테스트가 DB 하나를 같이 쓰므로 이메일은 `uniqueEmail`로 만듭니다). `architecture/ArchitectureTest`는 패키지 의존 방향을, `contract/OpenApiContractTest`는 앱의 `/api/v1` 연산(메서드·경로·`operationId`)이 명세 사본 `src/test/resources/contract/openapi.yaml`과 맞는지 검사합니다.

## 엔드포인트

경로는 모두 `/api/v1`로 시작합니다. 요청·응답 형식과 권한은 명세(`docs/architecture/orci-service-design/openapi.yaml`)가 기준이고, 컨트롤러 메서드 이름이 명세의 `operationId`입니다.

| Method | Path | operationId | 권한 | 응답 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/auth/login` | `login` | 공개 | `200` 토큰 쌍. 틀리면 `401 INVALID_CREDENTIALS`(이메일·비밀번호 중 무엇이 틀렸는지 구분하지 않음) |
| POST | `/api/v1/auth/refresh` | `refreshToken` | 공개 | `200` 새 토큰 쌍, 보낸 refresh 토큰은 폐기. 폐기·만료·모르는 토큰은 `401 INVALID_REFRESH_TOKEN` |
| POST | `/api/v1/auth/logout` | `logout` | 로그인 | `204`. 본인 refresh 토큰만 폐기하고, 남의 토큰이나 모르는 값은 아무 일 없이 `204` |
| GET | `/api/v1/users?email=&page=&size=` | `listUsers` | 활성 LEADER 소속 | `200` 이메일 완전 일치 검색(`UserSummaryPage`). LEADER가 아니면 `403`. 소속 기능이 들어오기 전까지는 항상 `403` |
| POST | `/api/v1/users` | `createUser` | 공개 | `201` + `Location: /api/v1/users/{userId}`. 이메일 중복은 `409 EMAIL_ALREADY_REGISTERED` |
| GET | `/api/v1/users/{userId}` | `getUser` | 로그인 | `200`. 본인이면 `User`, 남이면 `userId`·`displayName`만 |
| PATCH | `/api/v1/users/{userId}` | `updateUser` | 본인 | `200`. `displayName`·`timezone` 중 보낸 것만 바뀝니다 |
| POST | `/api/v1/users/{userId}/withdraw` | `withdrawUser` | 본인 | `200`. 이메일·비밀번호를 비우고 표시 이름을 "탈퇴한 사용자"로 바꾸며 refresh 토큰을 모두 폐기합니다 |
| POST | `/api/v1/users/{userId}/change-password` | `changePassword` | 본인 | `200` 새 토큰 쌍, 이전 refresh 토큰은 모두 폐기. 현재 비밀번호가 틀리면 `401 INVALID_CREDENTIALS` |
| GET | `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html` | — | 공개 | API 문서 |
| GET | `/actuator/health` | — | 공개 | `status`가 `UP` |

- 토큰 쌍은 `{accessToken, accessTokenExpiresAt, refreshToken}`입니다. 보호된 요청은 `Authorization: Bearer <accessToken>`을 보냅니다. 토큰이 없거나 틀리거나 만료되면 `401`, 탈퇴한 계정의 토큰이면 `401` + `code: ACCOUNT_WITHDRAWN`입니다.
- 권한이 "본인"인 연산에서 `{userId}`가 요청자가 아니면 `403`, 그런 사용자가 없으면 `404`입니다.
- 오류 본문은 `application/problem+json`입니다. 도메인 거부는 `type: https://orci.app/problems/<code를 kebab-case로>`와 확장 필드 `code`를 갖고, 검증 실패(`400`)는 `errors: [{field, message}]`를 갖습니다. 전체 `code` 목록은 `common/error/ApiErrorCode`에 있습니다.
- 요청 본문의 시각은 offset이 있는 ISO 8601(`2026-11-05T18:00:00+09:00`)이어야 하고, 없으면 `400`입니다. 응답 시각은 UTC(`...Z`)입니다.
- 페이지 목록의 쿼리는 `page`(0부터, 기본 0, 최대 21474836)와 `size`(1~100, 기본 20)입니다. 범위를 벗어나거나 숫자가 아니면 `400`이고 `errors`에 그 파라미터가 들어갑니다. `size` 상한은 명세에 없어 이 프로젝트가 정했습니다.
- 예전 경로 `/api/auth/signup`, `/api/auth/login`, `/api/me`는 없습니다.
- CORS는 오리진 `http://localhost:5173`, 메서드 GET/POST/PUT/PATCH/DELETE/OPTIONS, 헤더 `Authorization`·`Content-Type`을 허용하고 응답 헤더 `Location`을 노출합니다.

## 환경 변수

| 변수 | 설정 키 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `DB_URL` | `spring.datasource.url` | `jdbc:postgresql://localhost:5432/orci` | 앱이 접속할 PostgreSQL |
| `DB_USER` / `DB_PASSWORD` | `spring.datasource.username` / `password` | `orci` / `orci` | 앱과 `compose.yaml`의 PostgreSQL이 함께 씁니다 |
| `DB_NAME` / `DB_PORT` | (`compose.yaml`만) | `orci` / `5432` | 컨테이너의 데이터베이스 이름과 호스트 포트 |
| `JWT_SECRET` | `orci.jwt.secret` | 없음 (**필수**) | access 토큰의 HMAC 키, UTF-8 32바이트 이상. 없거나 비었거나 짧으면 앱이 시작하지 않습니다. 로컬 개발 값은 `.env.example`에 있고, 공유·배포 환경은 따로 만듭니다(예: `openssl rand -base64 48`) |
| `JWT_ACCESS_TTL` | `orci.jwt.access-ttl` | `15m` | access 토큰 만료 시간 (`Duration` 형식: `15m`, `1h` 등) |
| `JWT_REFRESH_TTL` | `orci.jwt.refresh-ttl` | `30d` | refresh 토큰 만료 시간 |
| `STORAGE_ENDPOINT` | `orci.storage.endpoint` | `http://localhost:9000` | 백엔드가 S3 API로 직접 붙는 주소 (`compose.yaml`의 `app`은 `http://minio:9000`) |
| `STORAGE_PUBLIC_ENDPOINT` | `orci.storage.public-endpoint` | `http://localhost:9000` | presigned URL 서명에 쓰는 클라이언트 접근 주소 (배포에서는 외부 저장소 주소) |
| `STORAGE_REGION` | `orci.storage.region` | `us-east-1` | S3 서명 리전 |
| `STORAGE_BUCKET` | `orci.storage.bucket` | `orci` | 객체 저장소 버킷 이름 (시작 시 없으면 자동 생성) |
| `STORAGE_ACCESS_KEY` / `STORAGE_SECRET_KEY` | `orci.storage.access-key` / `secret-key` | 없음 (**필수**) | MinIO와 백엔드가 쓰는 저장소 자격 증명. 없거나 비면 앱과 `compose.yaml`이 시작하지 않습니다. 로컬 개발 값은 `.env.example`에 있고, 공유·배포 환경은 따로 만듭니다 |
| `STORAGE_URL_TTL` | `orci.storage.url-ttl` | `10m` | presigned URL 기본 유효 시간 |
| `JOBS_MAX_ATTEMPTS` | `orci.jobs.max-attempts` | `3` | 재시도 가능한 작업 실패의 최대 시도 횟수 |
| `JOBS_RETRY_DELAYS` | `orci.jobs.retry-delays` | `30s,120s` | 2·3번째 시도 재발행 지연 시간 |
| `JOBS_RECOGNITION_TIMEOUT` | `orci.jobs.recognition-timeout` | `10m` | `RUNNING` 작업 감시 시간 한도 |
| `JOBS_DISPATCH_WAIT_LIMIT` | `orci.jobs.dispatch-wait-limit` | `30m` | `QUEUED` 발행 뒤 재발행 대기 한도 |
| `JOBS_DISPATCH_TYPES` | `orci.jobs.dispatch-types` | `RECOGNITION` | outbox 행을 남기고 감시할 작업 유형 목록 |
| (`ORCI_UPLOAD_MAX_FILES`) | `orci.upload.max-files` | `1` | 버전당 업로드 허용 파일 수 상한 |
| (`ORCI_UPLOAD_ALLOWED_CONTENT_TYPES`) | `orci.upload.allowed-content-types` | `image/jpeg,image/png` | 허용 MIME 형식 목록. PDF(`application/pdf`)는 기본 꺼짐(D4) |
| (`ORCI_UPLOAD_MAX_BYTES`) | `orci.upload.max-bytes` | `15MB` | 이미지 파일 1장당 크기 상한 |
| (`ORCI_UPLOAD_MAX_PDF_BYTES`) | `orci.upload.max-pdf-bytes` | `50MB` | PDF(`application/pdf`) 파일 크기 상한. PDF를 켠 경우 쪽수 한도(≤ 30쪽)는 업로드 시점이 아니라 인식 단계에서 검사합니다 |
| `ORCI_AI_ENABLED` | `orci.ai.enabled` | `false` | AI 큐 릴레이·이벤트 소비자·감시 스케줄러 활성화 여부. `false`이면 큐 없이 기동하며 outbox 행만 쌓입니다 |
| `ORCI_AI_ROUTE` | `orci.ai.route` | `DIRECT` | 인식 경로(`DIRECT`: 인식 큐, `RESTORE`: 복원 큐). MVP는 `DIRECT`만 사용합니다 |
| `ORCI_AI_SQS_ENDPOINT` | `orci.ai.sqs.endpoint` | `http://localhost:9324` (`compose.yaml`은 비어 있음) | SQS API 큐 브로커 주소. 로컬 JVM(`bootRun`)은 `http://localhost:9324`, 로컬 Compose(`compose.ai-local.yaml`)는 `http://elasticmq:9324`, 배포는 `https://queue.<도메인>`을 씁니다. `compose.yaml`에서는 컨테이너 내부 `localhost`가 앱 자신을 가리키지 않도록 기본 비워 두며 `ORCI_AI_ENABLED=true`일 때 반드시 지정해야 합니다 |
| `ORCI_AI_SQS_REGION` | `orci.ai.sqs.region` | `us-east-1` | SQS 서명 리전 |
| `ORCI_AI_SQS_ACCESS_KEY` / `ORCI_AI_SQS_SECRET_KEY` | `orci.ai.sqs.access-key` / `secret-key` | `x` / `x` | SQS 자격 증명 (ElasticMQ는 자격 증명을 검사하지 않습니다) |
| `ORCI_AI_SQS_API_CALL_TIMEOUT` | `orci.ai.sqs.api-call-timeout` | `30s` | AWS SDK v2 `SqsClient` 전체 API 호출 제한 시간(재시도 포함, `api-call-attempt-timeout` 이상) |
| `ORCI_AI_SQS_API_CALL_ATTEMPT_TIMEOUT` | `orci.ai.sqs.api-call-attempt-timeout` | `25s` | AWS SDK v2 `SqsClient` 개별 요청 제한 시간 (긴 폴링 `orci.ai.event-wait`보다 커야 합니다) |
| `ORCI_AI_QUEUE_RESTORATION` | `orci.ai.queues.restoration` | `orci-restoration-requests` | 복원 요청 큐 이름 |
| `ORCI_AI_QUEUE_RECOGNITION` | `orci.ai.queues.recognition` | `orci-recognition-requests` | 인식 요청 큐 이름 |
| `ORCI_AI_QUEUE_EVENTS` | `orci.ai.queues.events` | `orci-job-events` | 워커 이벤트 큐 이름 |
| `ORCI_AI_RELAY_INTERVAL` | `orci.ai.relay-interval` | `1s` | outbox 릴레이 주기 |
| `ORCI_AI_RELAY_BACKOFF_INITIAL` | `orci.ai.relay-backoff-initial` | `2s` | 입력 준비 일시 오류 뒤 행별 지수 백오프 초기 대기 시간 (작업을 실패시키지 않고 행을 미발행으로 유지) |
| `ORCI_AI_RELAY_BACKOFF_MAX` | `orci.ai.relay-backoff-max` | `1m` | 입력 준비 일시 오류 뒤 행별 지수 백오프 최대 대기 시간 |
| `ORCI_AI_WATCHDOG_INTERVAL` | `orci.ai.watchdog-interval` | `1m` | 작업 감시 스케줄러(`sweep`) 주기 |
| `ORCI_AI_EVENT_WAIT` | `orci.ai.event-wait` | `20s` | 이벤트 큐 긴 폴링 대기 시간 (SQS 최대 `20s`) |
| `ORCI_AI_NOTATION_MAX_BYTES` | `orci.ai.notation-max-bytes` | `10MB` | `notation.json` 읽기 상한 |

예시 값은 [`.env.example`](.env.example)에 있습니다. 토큰 만료 시간과 AI 연동 값은 필요할 때 `.env`에 더합니다.

## AI 연동

인식 작업(`RECOGNITION`)은 outbox 릴레이(`jobs.transport.OutboxRelay`), 이벤트 소비자(`jobs.transport.JobEventConsumer`), 감시 스케줄러(`JobService.sweep`)를 통해 SQS API 큐(`infra.sqs.SqsJobQueue`, AWS SDK v2 `SqsClient`)로 AI 서버와 연동합니다. 기본값은 `orci.ai.enabled=false`이며, 꺼져 있으면 큐 브로커 없이도 앱이 정상 기동하고 제출된 작업은 `job_outbox`에 쌓이기만 합니다.

`OutboxRelay`는 **단일 백엔드 인스턴스** 실행을 전제로 합니다(MVP 배포는 단일 `app` 컨테이너). DB 잠금을 SQS 전송 구간까지 잡지 않도록 `FOR UPDATE SKIP LOCKED` 조회 트랜잭션을 닫은 뒤 전송하고 행마다 짧은 트랜잭션으로 `published_at`을 기록하며, 입력 준비 실패 백오프도 인스턴스 메모리에 둡니다. 여러 인스턴스를 동시에 띄우면 같은 outbox 행이 중복 발행될 수 있으나 Standard SQS 중복 전달과 마찬가지로 `JobService.onEvent`의 `(status, attempt)` 판정이 멱등하게 처리합니다.

### 로컬 실행 (`compose.ai-local.yaml`)

`compose.yaml`에는 배포 구성(PostgreSQL, MinIO, app)만 두고 큐 브로커는 넣지 않으며, `app` 컨테이너의 `ORCI_AI_SQS_ENDPOINT` 기본값은 비워 둡니다(컨테이너 안에서 `localhost`는 앱 자신을 가리키고, AI 연동은 기본 꺼짐). 로컬에서 ElasticMQ(`softwaremill/elasticmq-native:1.7.1`, 포트 `9324`)를 함께 띄우려면 `compose.ai-local.yaml` 오버레이를 씁니다(네트워크 내부 주소 `http://elasticmq:9324`를 자동 설정).

```bash
# 1) 의존 컨테이너만 띄우고 로컬 JVM으로 실행
docker compose -f compose.yaml -f compose.ai-local.yaml up -d postgres minio elasticmq
set -a; source .env; set +a
ORCI_AI_ENABLED=true ./gradlew bootRun

# 2) 앱 컨테이너까지 함께 실행 (ORCI_AI_ENABLED=true, ORCI_AI_SQS_ENDPOINT=http://elasticmq:9324 자동 적용)
docker compose -f compose.yaml -f compose.ai-local.yaml up -d --build
```

큐 3개(`orci-restoration-requests`, `orci-recognition-requests`, `orci-job-events`)의 가시성 제한(요청 큐 120초, 이벤트 큐 30초)과 긴 폴링 대기(20초)는 [`deploy/elasticmq/elasticmq.conf`](deploy/elasticmq/elasticmq.conf)에 정의되어 있습니다. ElasticMQ 1.7.1은 설정 파일로 메시지 보관 기간(명세 §6.1의 14일)을 지정하는 옵션을 제공하지 않으므로, 로컬·MVP ElasticMQ에서는 기본 메모리 동작을 따르고 운영 Amazon SQS 전환 시 `MessageRetentionPeriod=1209600`(14일)을 적용합니다.

### 배포 주소와 접근 제한

백엔드 서버와 AI 서버는 서로 다른 서버에 배치하며, 서버 사이 연결은 두 주소로만 엽니다.

- **큐 (`https://queue.<도메인>`)**: AI 서버의 리버스 프록시(Caddy)가 `443`을 받아 내부 ElasticMQ(`9324`)로 전달하고 백엔드 서버의 고정 공인 IP만 허용합니다. 백엔드 배포 환경에서는 `ORCI_AI_ENABLED=true`, `ORCI_AI_SQS_ENDPOINT=https://queue.<도메인>`으로 설정합니다. 프록시 응답 시간 제한은 `ORCI_AI_EVENT_WAIT`(20초)보다 길게 둡니다.
- **객체 저장소 (`https://storage.<도메인>`)**: 백엔드 서버 MinIO의 외부 주소(`STORAGE_PUBLIC_ENDPOINT`)로 워커가 직접 접속해 원본을 읽고 결과를 씁니다. 워커에는 루트 자격 증명 대신 원본 키 접두사(`scores/*`) 읽기와 `recognition/*` 읽기·쓰기만 허용하는 전용 MinIO 계정을 발급합니다.

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["s3:GetObject"],
      "Resource": ["arn:aws:s3:::orci/scores/*"]
    },
    {
      "Effect": "Allow",
      "Action": ["s3:GetObject", "s3:PutObject"],
      "Resource": ["arn:aws:s3:::orci/recognition/*"]
    },
    {
      "Effect": "Allow",
      "Action": ["s3:ListBucket"],
      "Resource": ["arn:aws:s3:::orci"],
      "Condition": {
        "StringLike": {
          "s3:prefix": ["scores/*", "recognition/*"]
        }
      }
    }
  ]
}
```

## 프로젝트 구성

```
.editorconfig, .gitattributes, .gitignore, LICENSE
AGENTS.md                                코딩 에이전트용 가이드 (브랜치·PR 규칙)
build.gradle, settings.gradle            Gradle 빌드 설정 (Groovy DSL)
gradlew, gradlew.bat, gradle/wrapper/    Gradle 래퍼 8.14.3
config/checkstyle/                       google_checks.xml, checkstyle-suppressions.xml
.github/                                 CI 워크플로(be-ci.yml, pr-title.yml), dependabot.yml, PR 템플릿
compose.yaml                             로컬·배포 PostgreSQL 17, MinIO, app 서비스
Dockerfile, .dockerignore                백엔드 컨테이너 이미지 빌드
.env.example                             환경 변수 예시
docs/                                    ORCI-Docs 서브모듈 (공통 문서, API 명세·ERD)
src/main/java/com/thewings/orci/
├── OrciApplication.java
├── common/    id(Ids·UuidV7·UuidEntity), time(Clock 빈), json(JsonPayloads),
│              error(ApiErrorCode·DomainException·GlobalExceptionHandler), page(PageMeta·PageParams),
│              web(ApiPaths·OpenApiConfig·요청 시각 JSON 규칙·검증 애너테이션),
│              storage(ObjectStore 포트), retention(PurgeStep SPI)
├── security/  SecurityConfig, access 토큰(AccessTokenService·AccessTokenFilter), AuthenticatedUser
├── account/   User, RefreshToken, 인증·사용자 연산(AuthController·UserController), spi(LeaderDirectory·WithdrawalHook)
├── org/       PartGroup, Membership, Announcement (조직)
├── score/     Instrument, Score, ScorePart, ScoreVersion, ScoreFile (악보·파트·버전)
├── notation/  Measure, MusicElement, Annotation, AccompanimentPart (마디·요소·필기·반주)
├── practice/  PracticeSession, PracticeRun, ComprehensiveFeedback, PracticeReport (연습·결과)
├── jobs/      ProcessingJob, JobService, OutboxJobDispatcher, JobResultHandler, spi(JobInputSource), transport(JobQueue·OutboxRelay·JobEventConsumer)
└── infra/     s3(S3ObjectStore), sqs(SqsJobQueue·AiProperties·릴레이/소비/감시 러너)
src/main/resources/application.yml       설정
src/main/resources/db/migration/         Flyway 마이그레이션 (V1__baseline.sql, V6_1__job_outbox.sql)
src/test/java/com/thewings/orci/
├── support/       IntegrationTestBase, AuthFixtures
├── schema/        스키마·시작 검사 (AT-01~AT-05)
├── architecture/  ArchitectureTest (AT-06)
├── common/        UuidV7·PageParams 단위 테스트
├── account/       인증·사용자 연산 (AT-07~AT-12, AT-70), JWT 키 필수 검사, 페이지 파라미터 범위
└── contract/      OpenApiContractTest (명세 스냅샷과 연산 비교)
src/test/resources/contract/openapi.yaml  명세 openapi.yaml의 사본 (ORCI-Docs c722e4b). CI는 서브모듈을 받지 않습니다
src/test/resources/config/application.yml 테스트 전용 설정 (테스트용 JWT 키)
```

패키지 의존 방향(오른쪽이 왼쪽을 import): `common` ← `security` ← `account` ← `org` ← `score` ← `notation` ← `practice`. `jobs`는 `common`만 import하고 `score`·`notation`·`ops`·`infra`만 `jobs`를 import합니다. `infra`·`ops`는 아무도 import하지 않습니다. `ArchitectureTest`가 이 규칙을 검사합니다.

## 새 도메인 추가하기

파일은 `src/main/java/com/thewings/orci/` 아래 알맞은 패키지에 만듭니다.

1. Entity는 `common.id.UuidEntity`를 상속하고 생성자에서 `super(Ids.next())`로 UUIDv7 키를 받습니다. 키 컬럼 이름은 `@AttributeOverride(name = "id", column = @Column(name = "..._id"))`로 정합니다.
2. 다른 패키지의 Entity는 `@ManyToOne`이 아니라 `UUID` 컬럼으로 참조합니다. 외래 키는 마이그레이션에만 둡니다.
3. enum은 `@Enumerated(EnumType.STRING)`과 `varchar` 컬럼 + `CHECK` 제약으로 저장합니다. JSON payload는 `@JdbcTypeCode(SqlTypes.JSON) String` 속성과 `jsonb` 컬럼으로 두고, DTO와는 `JsonPayloads`로 `Map<String, Object>`로 바꿉니다. 시각은 `Instant` ↔ `timestamptz`이고 현재 시각은 `Clock` 빈에서 읽습니다.
4. 스키마 변경은 새 마이그레이션 파일 `V{기능번호}_{n}__설명.sql`로만 합니다. 병합된 마이그레이션(`V1__baseline.sql` 포함)은 고치지 않습니다.
5. 컨트롤러는 `@RequestMapping(ApiPaths.V1)` 아래에 명세의 경로를 두고, 메서드 이름을 명세의 `operationId`로 합니다. 요청 record는 명세의 스키마 이름 그대로, 응답 record는 `XxxResponse`에 `@Schema(name = "Xxx")`를 붙이고, 페이지 응답은 `XxxPage(List<…> content, PageMeta page)`로 만듭니다. 페이지 쿼리는 `@Valid @ParameterObject PageParams paging` 하나로 받고 서비스에서 `paging.toPageable(sort)`로 씁니다(기본값·범위 검사 포함). 요청자는 `@AuthenticationPrincipal AuthenticatedUser`로 받습니다.
6. 서비스는 `new DomainException(ApiErrorCode.…)`(도메인 거부), `new DomainException(HttpProblem.FORBIDDEN)`·`HttpProblem.NOT_FOUND`(권한·열람 범위)로만 거부합니다. 경합할 수 있는 유일 인덱스 위반은 `DatabaseConstraints.violated`로 사전 검사와 같은 코드로 바꿉니다.
7. 다른 패키지가 구현할 지점은 그 패키지의 `spi`에 인터페이스로 두고 `ObjectProvider`로 받습니다(구현이 없어도 동작). 명세의 공개 연산은 `security/SecurityConfig.java`에만 추가합니다.

public 타입과 메서드(생성자 포함)에는 Javadoc이 필수입니다. `@Override` 메서드와 단순 getter는 예외입니다. Javadoc이 빠지면 `checkstyleMain`이 실패합니다.

## CI (PR 병합 필수 체크)

`pr-title` · `be-lint` · `be-test`

- `pr-title`: PR 제목이 Conventional Commits 형식인지 검사합니다.
- `be-lint`: `./gradlew spotlessCheck checkstyleMain checkstyleTest`
- `be-test`: `./gradlew build -x spotlessCheck -x checkstyleMain -x checkstyleTest` (러너의 Docker로 Testcontainers를 띄웁니다)

팀 규칙(브랜치, 커밋, 리뷰)은 Docs 저장소의 `docs/rules/team-workflow.md`를 따릅니다.
