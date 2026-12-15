# ORCI 백엔드 v1 구현 계획

작성일 2026-12-14. 상태: 계획이 승인됐다(독립 검토 4회, 마지막 두 번 통과). 구현은 아직 시작하지 않았다.

이 문서는 사람이 읽기 위한 요약본이고, 저장소에 커밋해서 진행 상태를 함께 관리한다. 실행에 쓰는 원본은 `plan/orci-backend-v1.md`(plan-loop 작업 파일, `.gitignore` 대상이라 커밋하지 않음)이고, 시나리오 70개의 정확한 입력과 기대 결과는 그 파일에 있다. 두 문서가 다르면 원본이 맞다.

## 진행 상태

기능마다 네 단계를 체크한다. 체크는 아래 규칙으로 git에 반영한다.

- "구현"은 그 기능의 PR에 함께 커밋한다.
- "시나리오·CI", "리뷰 승인", "병합"은 그 기능이 병합된 뒤에 확정되므로 다음 기능 브랜치의 첫 커밋으로 반영한다. 검증과 승인을 받은 커밋 뒤에 새 커밋을 얹으면 그 결과가 무효가 되기 때문이다.
- 기능 12의 나머지 세 단계와 전체 검증은 마지막에 문서 전용 PR 하나로 반영한다.

| # | 기능 | 구현 | 시나리오·CI | 리뷰 승인 | 병합 | PR |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `feat/domain-schema` | [x] | [x] | [x] | [x] | #13 |
| 2 | `feat/auth-users` | [x] | [x] | [x] | [x] | #14 |
| 3 | `feat/org-groups-memberships` | [x] | [x] | [x] | [x] | #15 |
| 4 | `feat/announcements` | [x] | [x] | [x] | [x] | #16 |
| 5 | `feat/scores-parts` | [ ] | [ ] | [ ] | [ ] | — |
| 6 | `feat/jobs-storage-core` | [ ] | [ ] | [ ] | [ ] | — |
| 7 | `feat/score-versions-files` | [ ] | [ ] | [ ] | [ ] | — |
| 8 | `feat/notation-measures-elements` | [ ] | [ ] | [ ] | [ ] | — |
| 9 | `feat/annotations-accompaniment` | [ ] | [ ] | [ ] | [ ] | — |
| 10 | `feat/processing-jobs-api` | [ ] | [ ] | [ ] | [ ] | — |
| 11 | `feat/practice-sessions` | [ ] | [ ] | [ ] | [ ] | — |
| 12 | `feat/retention-cleanup` | [ ] | [ ] | [ ] | [ ] | — |

마무리:

- [ ] 병합된 `main`에서 시나리오 70개 재실행
- [ ] 전체 변경 최종 리뷰

## 1. 목표

앱이 API 명세 v1.0의 81개 연산을 `/api/v1`에서 명세대로 쓸 수 있게 한다. AI 서버 연동은 계약이 정해지면 붙일 수 있는 지점까지만 만든다.

기준 문서는 `docs/architecture/orci-service-design/`의 `api-spec.md`, `openapi.yaml`, `erd.mmd`(개정 18), `entities.md`(v0.17)다.

## 2. 범위

### 이번에 만드는 것

- Entity 19개와 DB 스키마
- API 81개 전부
- 작업(ProcessingJob) 행 생성 규칙과 상태 전이: 파일 등록 때 인식 작업, 배포 때 반주 작업, 요청 때 PDF 작업
- 악보 원본 업로드와 다운로드(presigned URL, 검증, 최종 위치로 복사)
- 방치된 연습 세션 정리와 14일 보관 후 삭제

### 이번에 만들지 않는 것

- AI 연동: 큐 발행과 소비, outbox, 메시지 형식, 재시도, 인식·반주·PDF 결과를 DB에 반영하는 처리. AI 파트 담당자와 계약을 먼저 정한 뒤 별도 계획으로 한다.
- MusicXML 파서. 앞으로는 AI 워커가 마디·요소 JSON을 내는 방향이다.
- PDF, HEIC, 여러 장 업로드. 설정값으로만 연다. 초기값은 JPEG·PNG 1장이다.
- AWS S3 사용. 첫 MVP는 MinIO를 쓰고 S3는 나중에 정한다.
- 기존 PostgreSQL 데이터 이전. 신규(빈) DB만 지원한다.
- 이메일 인증, 비밀번호 재설정(명세 §9, 다음 MVP)
- 실제 배포와 인프라 구성

### AI 연동 전까지의 제약

실행 중인 서버에서는 인식 작업이 `QUEUED`에 머문다. 그래서 파일을 등록한 버전의 준비 상태가 `RECOGNIZING`에서 바뀌지 않고, 요소 편집과 연습 세션 시작이 `409 VERSION_NOT_READY`로 막힌다. 자동 테스트는 픽스처로 인식 완료 상태를 만들어 이 기능들을 검증한다. 픽스처는 나중에 결과 소비자가 쓸 것과 같은 서비스 메서드를 호출한다.

## 3. 확정한 결정

| 항목 | 결정 | 근거 |
| --- | --- | --- |
| 구현 순서 | Entity와 스키마를 먼저, 그 뒤에 API와 서버 기능 | 요청 |
| AI 기능 | 별도 AI 서버가 맡고, 백엔드는 연동 지점에서 멈춤 | decision-log DL-0004 |
| 기존 인증 코드 | `/api/auth/*`, `/api/me`, Long id를 명세로 완전히 교체하고 옛 경로 삭제 | 사용자 확인 |
| 스키마와 테스트 DB | Flyway, Testcontainers PostgreSQL. H2 제거 | decision-log DL-0001 |
| 쓰기 직렬화 | Score 행 비관적 잠금(`SELECT … FOR UPDATE`) | decision-log DL-0002 |
| Object Storage | MinIO를 백엔드와 같은 compose로 배포. 테스트도 MinIO 컨테이너 | decision-log DL-0003 |
| 기존 DB | 신규 DB만 지원. 로컬 개발 DB는 지우고 새로 만듦 | 사용자 확인 |
| 보관 삭제와 세션 정리 | 이번 계획의 마지막 기능으로 포함 | 사용자 확인 |
| 병합 조건 | 로컬 리뷰어 에이전트 승인과 CI 통과. 이 12개 PR에는 사람 승인 규칙을 적용하지 않음 | 사용자 확인 |

Docker가 개발자 PC와 CI에 필요하다. 테스트가 PostgreSQL과 MinIO 컨테이너를 띄운다.

## 4. 구조

패키지는 `com.thewings.orci` 아래에 ERD의 패키지 구분을 따른다.

| 패키지 | 담는 것 |
| --- | --- |
| `common` | ID(UUIDv7), 시계, JSON, 페이지, 오류, 저장소 포트, 보관 삭제 SPI |
| `security` | access JWT, 탈퇴 계정 차단 |
| `account` | User, RefreshToken, 인증·사용자 API |
| `org` | PartGroup, Membership, Announcement, 권한 판정 |
| `score` | Instrument, Score, ScorePart, ScoreVersion, ScoreFile, 작업 API |
| `notation` | Measure, MusicElement, Annotation, AccompanimentPart |
| `practice` | PracticeSession, PracticeRun, ComprehensiveFeedback, PracticeReport |
| `jobs` | ProcessingJob, 작업 서비스, 결과 핸들러 계약, 디스패처 포트 |
| `infra` | MinIO(S3 호환) 저장소 어댑터 |
| `ops` | 스케줄러 |

의존은 한 방향이다: `common` ← `security` ← `account` ← `org` ← `score` ← `notation` ← `practice`. `jobs`는 `common`만 안다. 반대 방향 호출은 SPI로 한다. 이 방향은 ArchUnit 테스트로 검사한다.

지켜야 할 규칙을 간추리면 이렇다.

- 컨트롤러 메서드 이름은 `openapi.yaml`의 `operationId`와 같게, 스키마 이름도 명세와 같게 한다.
- 거부는 RFC 9457 형식(`application/problem+json`)에 `code` 필드를 붙여 응답한다.
- 권한이 없으면 `403`, 대상이 열람 범위 밖이면 `404`다.
- 조건부 유일성 4개(트리당 활성 소속 1건, 그룹당 LEADER 1건, 악보당 초안 1개, null이 아닌 이메일 유일)는 DB 인덱스로 건다.
- 같은 악보의 쓰기(버전 생성·배포·폐기, 필기, 파일 등록, PDF 작업 생성, 요소 편집, 마디 제외)는 Score 행을 잠근 뒤 상태를 다시 읽고 처리한다.
- 세션과 회차 생성은 멱등하다. 같은 요청을 다시 보내면 기존 결과를 돌려준다.

## 5. 기능 순서

기능 12개를 번호 순서로 하나씩 구현하고 병합한다. 앞 기능이 병합돼야 다음 기능을 시작한다.

| # | 브랜치 | 내용 | API 수 |
| --- | --- | --- | --- |
| 1 | `feat/domain-schema` | Entity 19개, 스키마, 테스트 기반, 옛 인증 코드 삭제 | 0 |
| 2 | `feat/auth-users` | 로그인·토큰 갱신·로그아웃, 회원가입·조회·수정·탈퇴·비밀번호 변경, 공통 오류 처리 | 9 |
| 3 | `feat/org-groups-memberships` | 악단·하위 그룹, 소속 추가·이동·제외·탈퇴, LEADER 지정, 그룹 삭제 | 14 |
| 4 | `feat/announcements` | 공지 작성·조회·삭제, 내 공지 모아 보기 | 5 |
| 5 | `feat/scores-parts` | 악기 목록, 악보, 파트, 홈 악보 목록 | 11 |
| 6 | `feat/jobs-storage-core` | 작업 모듈, MinIO 저장소 어댑터, 앱 Dockerfile과 compose | 0 |
| 7 | `feat/score-versions-files` | 버전 생성·파생·배포·폐기, 업로드 URL, 파일 등록, 준비 상태 | 11 |
| 8 | `feat/notation-measures-elements` | 마디·요소 조회, 기호 추가·정정·삭제, 마디 제외, 파생 복사 | 9 |
| 9 | `feat/annotations-accompaniment` | 필기, 배포 때 개인 필기 이월, 반주 조회 | 7 |
| 10 | `feat/processing-jobs-api` | 작업 조회, PDF 작업 요청과 재사용 | 3 |
| 11 | `feat/practice-sessions` | 세션·회차·피드백·리포트, 연습시간 통계 | 12 |
| 12 | `feat/retention-cleanup` | 방치 세션 정리, 14일 보관 삭제, 81개 연산 계약 검사 | 0 |

합계 81개다.

## 6. 기능 하나를 병합하기까지

1. `origin/main`에서 새 브랜치를 만든다.
2. 구현 에이전트가 그 기능의 코드와 테스트를 함께 쓰고 `./gradlew spotlessCheck checkstyleMain checkstyleTest build`를 통과시킨다.
3. 변경 파일이 그 기능에 허용된 경로 안인지 확인하고 커밋, 푸시한 뒤 PR을 연다. 제목은 Conventional Commits, 본문은 저장소 PR 템플릿을 한국어로 채운다.
4. 테스터 에이전트가 그 기능의 시나리오를 실행한다. CI 3개(`pr-title`, `be-lint`, `be-test`)가 같은 커밋에서 통과해야 한다.
5. 새로 띄운 리뷰어 에이전트가 변경분을 독립 리뷰한다. 승인이면 PR에 `Reviewer agent verdict: APPROVE @ <커밋>` 댓글을 남긴다.
6. 시나리오 전부 통과, CI 통과, 리뷰 승인이 같은 커밋에 모두 있고 해결되지 않은 리뷰 대화가 없으면 squash 병합한다.
7. 실패나 리뷰 지적이 있으면 병합하지 않는다. 같은 브랜치에서 고쳐 같은 PR에 푸시하고 4번부터 다시 한다. 새 커밋이 생기면 이전 테스트 결과와 승인은 무효다.

12개가 모두 병합되면 `main`에서 시나리오 70개를 다시 실행하고 전체 변경을 한 번 더 리뷰한다.

## 7. 검증 방법

시나리오는 70개다. 각 시나리오는 이름이 정해진 통합 테스트 메서드 하나로 검증한다. 테스트는 실제 PostgreSQL과 MinIO 컨테이너에서 돌고, 파일 업로드와 다운로드는 발급받은 URL에 실제 HTTP 요청을 보내 바이트가 같은지 확인한다.

기능별로 확인하는 것을 간추리면 다음과 같다.

| # | 주로 확인하는 것 |
| --- | --- |
| 1 | 빈 DB에서 앱 기동, 조건부 유일성 4개, 옛 경로와 코드 부재, 패키지 의존 방향 |
| 2 | 회원가입 중복, 로그인 실패 사유 비노출, refresh 토큰 교체와 동시 갱신, 비밀번호 변경 뒤 토큰 폐기, 탈퇴 뒤 즉시 차단, 로그아웃 |
| 3 | LEADER 후임 지정 선행, 1인 그룹 삭제, 관리 범위 밖 이동 거부, 트리 밖 사용자에게 404 |
| 4 | LEADER만 작성, 내 그룹과 상위 그룹 공지만 모아 보기, 작성자와 관리자만 삭제 |
| 5 | 관리자만 악보 생성, 홈 목록의 열람 범위, 수정 가능한 필드 제한 |
| 6 | 작업 결과 한 번만 적용, PDF 작업 재사용 판정, presigned URL 왕복과 조건 불일치 거부 |
| 7 | 초안 1개, 기준 버전 검사, 업로드 제한, 파일 등록 검증과 인식 작업 1회 생성, 배포 경합, 폐기 권한 |
| 8 | 인식 전 편집 거부, 기호만 추가·삭제, 파생 복사, 불확실 요소 수 |
| 9 | 공유·개인 필기의 버전 상태 규칙, 내 개인 필기만 조회, 배포 때 이월과 분리 표시 |
| 10 | PDF 작업 버전당 1개, 완료 작업의 다운로드 URL, 열람 범위 |
| 11 | 준비된 활성 버전에서만 시작, 세션·회차 멱등, 시각 검사, 인정 시간과 리포트, 본인만 열람 |
| 12 | 12시간 지난 세션 중단 처리, 14일 지난 자료 삭제와 두 층 보관 규칙, 81개 연산 일치 |

끝으로 `docker compose up -d --build`로 PostgreSQL, MinIO, 앱을 함께 띄우고 회원가입부터 파일 업로드·다운로드까지 curl로 한 번 실제로 돈다.

## 8. 명세에 없어 이 계획이 정한 값

명세가 정하지 않은 부분은 아래처럼 정했다. 문서 저장소의 결정이 다르면 고친다.

| # | 내용 |
| --- | --- |
| SG1 | API에 드러나지 않는 기술 컬럼을 둔다: 상태가 바뀐 시각(14일 계산용), 요청 지문(멱등 판정용) |
| SG2 | 오류 코드 4개 추가: `EMAIL_ALREADY_REGISTERED`(409), `INVALID_REFRESH_TOKEN`(401), `UPLOAD_LIMIT_EXCEEDED`(400), `ALREADY_MEMBER`(409) |
| SG3 | 파생은 명세대로 마디·요소·파일 행만 복사한다. 공유 필기는 복사하지 않는다 |
| SG4 | 파일이 없는 초안의 준비 상태는 `READ_ONLY` |
| SG5 | 연습 세션은 `READY` 버전에서만 시작한다 |
| SG6 | 파생은 기준 버전의 준비 상태를 검사하지 않는다 |
| SG7 | "악보의 첫 버전"은 폐기되지 않은 버전이 하나도 없는 상태를 뜻한다 |
| SG8 | 워커가 처리하기 전의 `workerVersion`은 `"unassigned"` |
| SG9 | 리포트 payload v1 형식(평가한 마디, 항목별 판정 수, 문제 구간)을 백엔드가 정한다 |
| SG10 | 계약 테스트는 저장소에 넣어 둔 `openapi.yaml` 사본을 읽는다. CI는 서브모듈을 받지 않는다 |
| SG11 | 로그아웃에 남의 토큰이나 모르는 토큰을 보내면 아무 일 없이 `204` |

## 9. 알아 둘 위험

- 명세대로 하면 지휘자의 공유 필기가 다음 버전에서 사라진다(SG3). 인식 중인 버전에서 파생하면 마디가 없는 초안이 생긴다(SG6). 문서 저장소에 질문으로 올릴 내용이다.
- 작성자가 악단을 떠난 초안은 명세의 권한 규칙으로는 아무도 폐기하지 못할 수 있다. 그 악보는 새 초안을 만들 수 없게 된다. 명세대로 `403`으로 구현하고 질문으로 올린다.
- MinIO 공식 이미지(`minio/minio`)는 2026-12-14에 받아지지 않았다. Testcontainers 문서가 쓰는 호환 이미지 `pgsty/silo:RELEASE.2026-09-16T00-00-00Z`로 고정한다. 코드는 S3 API만 쓰므로 다른 S3 호환 서버나 AWS S3로는 설정과 compose만 바꿔 옮긴다.
- presigned URL은 앱이 닿을 수 있는 주소로 서명해야 한다. 배포할 때 저장소의 외부 주소 설정을 빠뜨리면 업로드가 실패한다.
- 리뷰어 에이전트의 승인은 GitHub 승인 기록이 아니라 PR 댓글로 남는다.
- 기능은 번호 순서로만 병합된다. 한 기능의 리뷰가 길어지면 뒤 기능이 기다린다.
- `docs/backend/auth-contract.md`는 기능 2가 병합되면 내용이 틀려진다. 그때 지우거나 새 계약으로 바꾼다.

## 10. AI 팀과 정할 것

이번 계획을 막지는 않는다. 다음 계획의 입력이다.

- 인식 결과 형식: 마디·요소 JSON, 버전 간 대응키(`stableKey`), 파트 구분, 요소별 불확실 표시
- 재시도 주체: SQS 재전달인지 백엔드인지, 시도 횟수를 누가 세는지
- 워커 버전과 처리 시작 시점을 워커가 알려 주는지
- PDF, HEIC, 여러 장 입력 지원 시점
- 반주 생성과 PDF 내보내기의 입력과 결과 형식
