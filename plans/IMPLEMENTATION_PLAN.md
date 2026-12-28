# ORCI 백엔드 v1 구현 계획

작성일 2026-12-14. 2026-12-17에 AI 연동 명세 계약 2를 반영해 기능 2개(9, 10번)를 더했다. 상태: 기능 1–5를 병합했고, 기능 6부터 AI 연동을 반영한 계획으로 진행한다.

이 문서는 사람이 읽기 위한 요약본이고, 저장소에 커밋해서 진행 상태를 함께 관리한다. 실행에 쓰는 원본은 `plan/orci-backend-v1.md`(plan-loop 작업 파일, `.gitignore` 대상이라 커밋하지 않음)이고, 시나리오 83개의 정확한 입력과 기대 결과는 그 파일에 있다. 두 문서가 다르면 원본이 맞다. 원본은 기능을 노드 번호(N1–N14)로 부르며, 이 문서의 9·10번이 N13·N14, 11–14번이 N9–N12다.

## 진행 상태

기능마다 네 단계를 체크한다. 체크는 아래 규칙으로 git에 반영한다.

- "구현"은 그 기능의 PR에 함께 커밋한다.
- "시나리오·CI", "리뷰 승인", "병합"은 그 기능이 병합된 뒤에 확정되므로 다음 기능 브랜치의 첫 커밋으로 반영한다. 검증과 승인을 받은 커밋 뒤에 새 커밋을 얹으면 그 결과가 무효가 되기 때문이다.
- 마지막 기능(14번)의 나머지 세 단계와 전체 검증은 마지막에 문서 전용 PR 하나로 반영한다.

| # | 기능 | 구현 | 시나리오·CI | 리뷰 승인 | 병합 | PR |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `feat/domain-schema` | [x] | [x] | [x] | [x] | #13 |
| 2 | `feat/auth-users` | [x] | [x] | [x] | [x] | #14 |
| 3 | `feat/org-groups-memberships` | [x] | [x] | [x] | [x] | #15 |
| 4 | `feat/announcements` | [x] | [x] | [x] | [x] | #16 |
| 5 | `feat/scores-parts` | [x] | [x] | [x] | [x] | #17 |
| 6 | `feat/jobs-storage-core` | [x] | [x] | [x] | [x] | #18 |
| 7 | `feat/score-versions-files` | [x] | [x] | [x] | [x] | #19 |
| 8 | `feat/notation-measures-elements` | [x] | [x] | [x] | [x] | #20 |
| 9 | `feat/recognition-result` | [x] | [x] | [x] | [x] | #21 |
| 10 | `feat/ai-queue-transport` | [x] | [x] | [x] | [x] | #22 |
| 11 | `feat/annotations-accompaniment` | [x] | [x] | [x] | [x] | #23 |
| 12 | `feat/processing-jobs-api` | [x] | [x] | [x] | [x] | #24 |
| 13 | `feat/practice-sessions` | [x] | [x] | [x] | [x] | #25 |
| 14 | `feat/retention-cleanup` | [x] | [x] | [x] | [x] | #26 |

마무리:

- [x] 병합된 `main`에서 시나리오 83개 재실행 (Smoke·AI Smoke 포함)
- [x] 전체 변경 최종 리뷰 (지적 반영 #27, 재리뷰 승인)

후속 개선(리뷰에서 넘긴 low·우려 해소, 계획 `plan/orci-backend-hardening.md`). 체크 규칙은 위와 같다.

| # | 작업 | 브랜치 | 구현 | 시나리오·CI | 리뷰 승인 | 병합 | PR |
| --- | --- | --- | --- | --- | --- | --- | --- |
| H1 | 명세 동기화 v1.1 (ORCI-Docs PR #7·#8 반영, 계약 사본 일치) | `chore/docs-v1.1-sync` | [x] | [x] | [x] | [x] | #29 |
| H2 | L1 폐기된 버전의 진행 중 작업 취소, 닫힌 버전 결과 거부 | `fix/cancel-jobs-on-discard` | [x] | [x] | [x] | [x] | #30 |
| H3 | L2 AI 이벤트 소비 루프 지수 백오프·로그 축소 | `fix/ai-consumer-backoff` | [x] | [x] | [x] | [x] | #31 |
| H4 | L3 refresh 토큰을 보관 기준 시각 뒤에 삭제 | `fix/refresh-token-retention` | [x] | [x] | [x] | [x] | #32 |
| H5 | C1 인식 중인 초안의 배포 거부(`409 VERSION_NOT_READY`) | `fix/publish-while-recognizing` | [x] | [x] | [x] | [x] | #33 |
| H6 | C2 인식 결과 파트를 `scorePartId`로 대응 | `feat/recognition-part-mapping` | [x] | [x] | [x] | [x] | #34 |
| H7 | 명세 동기화 v1.2 (C1·C2 명세 반영) | `chore/docs-v1.2-sync` | [x] | [x] | [x] | [x] | #35 |

프론트엔드 요청과 편집 저장(계획 `plan/orci-backend-fe-requests.md`, API 명세 v1.3). 편집을 저장하면 바로 배포하게 바꾸고, 앱이 결과 요약, 연습 범위, 그룹 종류를 추가 조회 없이 보여 줄 수 있게 한다. F1–F3은 병합 순서가 상관없고, 병합은 사람이 승인한 뒤 한다. 체크 규칙은 위와 같다.

| # | 작업 | 브랜치 | 구현 | 시나리오·CI | 리뷰 승인 | 병합 | PR |
| --- | --- | --- | --- | --- | --- | --- | --- |
| F1 | 편집 저장(`save-edits`)으로 저장과 배포를 한 번에, 초안 편집 연산 7개 제거 | `feat/save-edits` | [x] | [x] | [x] | [x] | #48 |
| F2 | 그룹 종류 `PartGroup.kind`와 개인 그룹의 1인 유지 | `feat/part-group-kind` | [x] | [x] | [x] | [x] | #49 |
| F3 | 세션 응답의 결과 요약과 연습 범위 표시 번호 | `feat/practice-session-summary` | [x] | [x] | [x] | [x] | #50 |
| F4 | 명세 동기화 v1.3 (F1–F3 명세 반영, 계약 사본 일치) | `chore/docs-v1.3-sync` | [x] | [x] | [x] | [x] | #51 |

이슈 정리(API 명세 v1.4·v1.5·v1.6·v1.7). 사람이 이슈에서 안을 고르고, 병합도 사람이 승인한 뒤 한다. 체크 규칙은 위와 같다.

| # | 작업 | 브랜치 | 구현 | 시나리오·CI | 리뷰 승인 | 병합 | PR |
| --- | --- | --- | --- | --- | --- | --- | --- |
| I1 | 연습 통계의 `from`이 가입일보다 앞이어도 허용 (이슈 #44의 2안) | `fix/practice-stats-from` | [x] | [x] | [x] | [x] | #52 |
| I2 | 악보의 `songTitle`을 없애고 제목을 `title` 하나로 정리 (이슈 #40의 A안) | `refactor/drop-song-title` | [x] | [x] | [x] | [x] | #53 |
| I3 | 명세 동기화 v1.4 (I1·I2 명세 반영, 계약 사본 일치) | `chore/docs-v1.4-sync` | [x] | [x] | [x] | [x] | #54 |
| I4 | 같은 악보 안에서 파트 이름 중복 거절과 명세 동기화 v1.5 (이슈 #41) | `feat/part-name-unique` | [x] | [ ] | [ ] | [ ] | #56 |
| I5 | 마디의 원본 위치 저장과 조회, 명세 동기화 v1.6 (이슈 #55) | `feat/measure-source-position` | [x] | [ ] | [ ] | [ ] | #57 |
| I6 | 악보 이미지에서 곡 제목 읽기와 명세 동기화 v1.7 (문서 이슈 #24) | `feat/score-title-recognition` | [x] | [ ] | [ ] | [ ] |  #59 |

## 1. 목표

앱이 API 명세 v1.0의 81개 연산과 팀이 더한 전체 기간 연습시간 조회(D20), 합계 82개 연산을 `/api/v1`에서 명세대로 쓸 수 있게 한다. 인식 작업은 AI 연동 명세 계약 2대로 AI 서버의 큐에 보내고, 결과를 받아 마디·요소로 적재한다.

기준 문서는 `docs/architecture/orci-service-design/`의 `api-spec.md`, `openapi.yaml`, `erd.mmd`(개정 18), `entities.md`(v0.17)와 `docs/architecture/orci-be2ai/`의 `ai-backend-spec.md`(계약 2), `ai-backend-mvp.md`다. AI 연동 명세는 ORCI-Docs 브랜치 `docs/ai-backend-integration-spec`의 커밋 `83b690f`를 기준으로 한다(`main`에 병합 전 초안).

## 2. 범위

### 이번에 만드는 것

- Entity 19개와 DB 스키마
- API 82개 전부(명세 81개 + 전체 기간 연습시간 조회)
- 작업(ProcessingJob) 행 생성 규칙과 상태 전이: 파일 등록 때 인식 작업, 배포 때 반주 작업, 요청 때 PDF 작업
- AI 연동(인식만): 작업 제출과 같은 트랜잭션의 outbox, 큐 발행(릴레이), 이벤트 소비, 시도 번호에 따른 재시도 3회, 시간 초과와 잃어버린 발행을 찾는 감시, `notation.json` 검증과 마디·요소 적재
- 악보 원본 업로드와 다운로드(presigned URL, 검증, 최종 위치로 복사)
- 방치된 연습 세션 정리와 14일 보관 후 삭제

### 이번에 만들지 않는 것

- 반주·PDF 작업의 발행과 결과 처리. 형식이 정해지지 않아(AI 명세 §10 Q8) 두 작업은 `QUEUED`에 머문다.
- AI 서버 쪽 구현: 워커, 큐 브로커와 리버스 프록시 배포. AI 서버 저장소에서 따로 계획한다. 이 계획은 테스트용 가짜 워커와 로컬 개발용 `compose.ai-local.yaml`만 만든다.
- 워커 전용 MinIO 사용자 생성, 도메인·DNS·TLS 같은 배포 설정. README에 정책과 설정 키만 적는다.
- MusicXML 파서. 앞으로는 AI 워커가 마디·요소 JSON을 내는 방향이다.
- PDF, HEIC, 여러 장 업로드. 설정값으로만 연다. 초기값은 JPEG·PNG 1장이다.
- AWS S3 사용. 첫 MVP는 MinIO를 쓰고 S3는 나중에 정한다.
- 기존 PostgreSQL 데이터 이전. 신규(빈) DB만 지원한다.
- 이메일 인증, 비밀번호 재설정(명세 §9, 다음 MVP)
- 실제 배포와 인프라 구성

### 워커가 배포되기 전의 제약

AI 연동은 설정 `orci.ai.enabled`로 켠다(기본은 꺼짐). 꺼져 있거나 AI 서버의 인식 워커가 아직 없으면 인식 작업이 `QUEUED`에 머문다. 그래서 파일을 등록한 버전의 준비 상태가 `RECOGNIZING`에서 바뀌지 않고, 요소 편집과 연습 세션 시작이 `409 VERSION_NOT_READY`로 막힌다. 자동 테스트는 픽스처(기능 8)와 가짜 워커(기능 10)로 인식 완료 상태를 만든다. 둘 다 실제 결과 소비와 같은 서비스 메서드를 호출한다.

## 3. 확정한 결정

| 항목 | 결정 | 근거 |
| --- | --- | --- |
| 구현 순서 | Entity와 스키마를 먼저, 그 뒤에 API와 서버 기능 | 요청 |
| AI 기능 | 별도 AI 서버가 맡는다. 처음에는 연동 지점에서 멈췄다가 2026-12-17에 AI 연동 명세 계약 2를 반영했다 | decision-log DL-0004, 사용자 요청 |
| AI 연동 기능 위치 | 인식 결과 적재와 AI 큐 연동을 마디·요소 기능(8) 바로 뒤에 둔다 | 사용자 확인 |
| 파트 수 불일치 | 인식한 파트 수와 악보의 파트 수가 다르면 아무것도 넣지 않고 `result_invalid`로 끝낸다 | 사용자 확인 (AI 명세 §10 Q3) |
| SQS 클라이언트 | AWS SDK for Java v2의 `SqsClient`를 직접 쓰고 발행·소비 루프를 앱 안에 만든다 | decision-log DL-0005 |
| 기존 인증 코드 | `/api/auth/*`, `/api/me`, Long id를 명세로 완전히 교체하고 옛 경로 삭제 | 사용자 확인 |
| 스키마와 테스트 DB | Flyway, Testcontainers PostgreSQL. H2 제거 | decision-log DL-0001 |
| 쓰기 직렬화 | Score 행 비관적 잠금(`SELECT … FOR UPDATE`) | decision-log DL-0002 |
| Object Storage | MinIO를 백엔드와 같은 compose로 배포. 테스트도 MinIO 컨테이너 | decision-log DL-0003 |
| 기존 DB | 신규 DB만 지원. 로컬 개발 DB는 지우고 새로 만듦 | 사용자 확인 |
| 보관 삭제와 세션 정리 | 이번 계획의 마지막 기능으로 포함 | 사용자 확인 |
| 병합 조건 | 로컬 리뷰어 에이전트 승인과 CI 통과. 이 14개 PR에는 사람 승인 규칙을 적용하지 않음 | 사용자 확인 |

Docker가 개발자 PC와 CI에 필요하다. 테스트가 PostgreSQL과 MinIO 컨테이너를, 기능 10부터는 ElasticMQ 컨테이너도 띄운다.

## 4. 구조

패키지는 `com.thewings.orci` 아래에 ERD의 패키지 구분을 따른다.

| 패키지 | 담는 것 |
| --- | --- |
| `common` | ID(UUIDv7), 시계, JSON, 페이지, 오류, 저장소 포트, 보관 삭제 SPI |
| `security` | access JWT, 탈퇴 계정 차단 |
| `account` | User, RefreshToken, 인증·사용자 API |
| `org` | PartGroup, Membership, Announcement, 권한 판정 |
| `score` | Instrument, Score, ScorePart, ScoreVersion, ScoreFile, 작업 API |
| `notation` | Measure, MusicElement, Annotation, AccompanimentPart, 인식 결과 적재 |
| `practice` | PracticeSession, PracticeRun, ComprehensiveFeedback, PracticeReport |
| `jobs` | ProcessingJob, 작업 서비스(이벤트 판정, 재시도, 감시), outbox, 결과 핸들러 계약, 큐 발행·소비 |
| `infra` | MinIO(S3 호환) 저장소 어댑터, SQS 큐 어댑터 |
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

기능 14개를 번호 순서로 하나씩 구현하고 병합한다. 앞 기능이 병합돼야 다음 기능을 시작한다.

| # | 브랜치 | 내용 | API 수 |
| --- | --- | --- | --- |
| 1 | `feat/domain-schema` | Entity 19개, 스키마, 테스트 기반, 옛 인증 코드 삭제 | 0 |
| 2 | `feat/auth-users` | 로그인·토큰 갱신·로그아웃, 회원가입·조회·수정·탈퇴·비밀번호 변경, 공통 오류 처리 | 9 |
| 3 | `feat/org-groups-memberships` | 악단·하위 그룹, 소속 추가·이동·제외·탈퇴, LEADER 지정, 그룹 삭제 | 14 |
| 4 | `feat/announcements` | 공지 작성·조회·삭제, 내 공지 모아 보기 | 5 |
| 5 | `feat/scores-parts` | 악기 목록, 악보, 파트, 홈 악보 목록 | 11 |
| 6 | `feat/jobs-storage-core` | 작업 모듈(시도 번호, 이벤트 판정, 재시도, 감시, outbox), MinIO 저장소 어댑터, 앱 Dockerfile과 compose | 0 |
| 7 | `feat/score-versions-files` | 버전 생성·파생·배포·폐기, 업로드 URL, 파일 등록, 준비 상태 | 11 |
| 8 | `feat/notation-measures-elements` | 마디·요소 조회, 기호 추가·정정·삭제, 마디 제외, 파생 복사 | 9 |
| 9 | `feat/recognition-result` | `notation.json` 검증, 마디·요소 적재, 실패한 시도의 결과 정리 | 0 |
| 10 | `feat/ai-queue-transport` | 큐 발행(릴레이), 이벤트 소비, 감시 스케줄, ElasticMQ 테스트와 로컬 compose, 가짜 워커 | 0 |
| 11 | `feat/annotations-accompaniment` | 필기, 배포 때 개인 필기 이월, 반주 조회 | 7 |
| 12 | `feat/processing-jobs-api` | 작업 조회, PDF 작업 요청과 재사용 | 3 |
| 13 | `feat/practice-sessions` | 세션·회차·피드백·리포트, 연습시간 통계·전체 기간 조회 | 13 |
| 14 | `feat/retention-cleanup` | 방치 세션 정리, 14일 보관 삭제(인식 결과는 작업 접두사째), 82개 연산 계약 검사 | 0 |

합계 82개다(명세 81개 + D20의 전체 기간 연습시간 조회).

## 6. 기능 하나를 병합하기까지

1. `origin/main`에서 새 브랜치를 만든다.
2. 구현 에이전트가 그 기능의 코드와 테스트를 함께 쓰고 `./gradlew spotlessCheck checkstyleMain checkstyleTest build`를 통과시킨다.
3. 변경 파일이 그 기능에 허용된 경로 안인지 확인하고 커밋, 푸시한 뒤 PR을 연다. 제목은 Conventional Commits, 본문은 저장소 PR 템플릿을 한국어로 채운다.
4. 테스터 에이전트가 그 기능의 시나리오를 실행한다. CI 3개(`pr-title`, `be-lint`, `be-test`)가 같은 커밋에서 통과해야 한다.
5. 새로 띄운 리뷰어 에이전트가 변경분을 독립 리뷰한다. 승인이면 PR에 `Reviewer agent verdict: APPROVE @ <커밋>` 댓글을 남긴다.
6. 시나리오 전부 통과, CI 통과, 리뷰 승인이 같은 커밋에 모두 있고 해결되지 않은 리뷰 대화가 없으면 squash 병합한다.
7. 실패나 리뷰 지적이 있으면 병합하지 않는다. 같은 브랜치에서 고쳐 같은 PR에 푸시하고 4번부터 다시 한다. 새 커밋이 생기면 이전 테스트 결과와 승인은 무효다.

14개가 모두 병합되면 `main`에서 시나리오 83개를 다시 실행하고 전체 변경을 한 번 더 리뷰한다.

## 7. 검증 방법

시나리오는 83개다. 각 시나리오는 이름이 정해진 통합 테스트 메서드 하나로 검증한다. 테스트는 실제 PostgreSQL과 MinIO 컨테이너에서 돌고, 파일 업로드와 다운로드는 발급받은 URL에 실제 HTTP 요청을 보내 바이트가 같은지 확인한다. AI 큐 테스트는 ElasticMQ 컨테이너와 명세의 인식 워커 순서를 따르는 가짜 워커를 쓴다.

기능별로 확인하는 것을 간추리면 다음과 같다.

| # | 주로 확인하는 것 |
| --- | --- |
| 1 | 빈 DB에서 앱 기동, 조건부 유일성 4개, 옛 경로와 코드 부재, 패키지 의존 방향 |
| 2 | 회원가입 중복, 로그인 실패 사유 비노출, refresh 토큰 교체와 동시 갱신, 비밀번호 변경 뒤 토큰 폐기, 탈퇴 뒤 즉시 차단, 로그아웃 |
| 3 | LEADER 후임 지정 선행, 1인 그룹 삭제, 관리 범위 밖 이동 거부, 트리 밖 사용자에게 404 |
| 4 | LEADER만 작성, 내 그룹과 상위 그룹 공지만 모아 보기, 작성자와 관리자만 삭제 |
| 5 | 관리자만 악보 생성, 홈 목록의 열람 범위, 수정 가능한 필드 제한 |
| 6 | 작업 결과 한 번만 적용, PDF 작업 재사용 판정, presigned URL 왕복과 조건 불일치 거부, 인식 작업만 outbox 행, 시도 번호에 따른 이벤트 판정, 재시도 3회, 감시의 시간 초과·재발행 |
| 7 | 초안 1개, 기준 버전 검사, 업로드 제한, 파일 등록 검증과 인식 작업 1회 생성, 배포 경합, 폐기 권한 |
| 8 | 인식 전 편집 거부, 기호만 추가·삭제, 파생 복사, 불확실 요소 수 |
| 9 | 정상 결과의 마디·요소 적재와 준비 상태, 검증 실패 9가지의 `result_invalid`, 끝난 작업의 실패 시도 결과 삭제 |
| 10 | 경로별 큐와 `JobRequest` 형식, 재시도 지연, 큐 장애 때 outbox 유지, 처리 성공 뒤에만 이벤트 삭제, 파일 등록부터 가짜 워커 결과까지 한 줄기, 연동을 끈 상태 |
| 11 | 공유·개인 필기의 버전 상태 규칙, 내 개인 필기만 조회, 배포 때 이월과 분리 표시 |
| 12 | PDF 작업 버전당 1개, 완료 작업의 다운로드 URL, 열람 범위 |
| 13 | 준비된 활성 버전에서만 시작, 세션·회차 멱등, 시각 검사, 인정 시간과 리포트, 본인만 열람 |
| 14 | 12시간 지난 세션 중단 처리, 14일 지난 자료 삭제와 두 층 보관 규칙, 인식 결과 접두사 삭제, 82개 연산 일치 |

끝으로 `docker compose up -d --build`로 PostgreSQL, MinIO, 앱을 함께 띄우고 회원가입부터 파일 업로드·다운로드까지 curl로 한 번 실제로 돈다. `compose.ai-local.yaml`을 더해 ElasticMQ와 함께 띄우면, 파일 등록 뒤 인식 큐에 요청 메시지 1개가 들어갔는지도 curl로 확인한다.

## 8. 명세에 없어 이 계획이 정한 값

명세가 정하지 않은 부분은 아래처럼 정했다. 문서 저장소의 결정이 다르면 고친다.

| # | 내용 |
| --- | --- |
| SG1 | API에 드러나지 않는 기술 컬럼을 둔다: 상태가 바뀐 시각(14일 계산용), 요청 지문(멱등 판정용) |
| SG2 | 오류 코드 4개 추가: `EMAIL_ALREADY_REGISTERED`(409), `INVALID_REFRESH_TOKEN`(401), `UPLOAD_LIMIT_EXCEEDED`(400), `ALREADY_MEMBER`(409) |
| SG3 | 해결됨(F1, API 명세 v1.3 E-24): 편집 저장이 지우지 않은 공유 필기를 새 버전으로 옮긴다. 파생 단계 자체는 마디·요소·파일 행만 복사한다 |
| SG4 | 파일이 없는 초안의 준비 상태는 `READ_ONLY` |
| SG5 | 연습 세션은 `READY` 버전에서만 시작한다 |
| SG6 | 파생은 기준 버전의 준비 상태를 검사하지 않는다 |
| SG7 | "악보의 첫 버전"은 폐기되지 않은 버전이 하나도 없는 상태를 뜻한다 |
| SG8 | 워커가 처리하기 전의 `workerVersion`은 `"unassigned"` |
| SG9 | 리포트 payload v1 형식(평가한 마디, 항목별 판정 수, 문제 구간)을 백엔드가 정한다 |
| SG10 | 계약 테스트는 저장소에 넣어 둔 `openapi.yaml` 사본을 읽는다. CI는 서브모듈을 받지 않는다 |
| SG11 | 로그아웃에 남의 토큰이나 모르는 토큰을 보내면 아무 일 없이 `204` |
| SG13 | 인식한 파트 수와 악보의 파트 수가 다르면 `result_invalid`. 결과 파트는 요청에 보낸 `scorePartId`로 대응한다(AI 연동 명세 §6.6, ORCI-Docs PR #9) |
| SG14 | 읽을 수 없는 이벤트와 DB에 없는 작업의 이벤트는 로그를 남기고 지운다 |
| SG15 | 재시도 지연은 outbox 행에 남기고 SQS `DelaySeconds`로 보낸다 |
| SG16 | 실패한 시도의 결과는 작업이 끝난 뒤 지운다. 지우지 못한 것은 보관 삭제가 작업 접두사째 지운다 |
| SG17 | AI 연동 설정 `orci.ai.enabled`의 기본값은 꺼짐. 켜면 쌓인 outbox부터 발행한다 |
| SG18 | `notation.json`이 10MB를 넘으면 `result_invalid` |
| SG22 | 연습 회차 피드백의 `measureId`는 세션 버전이면서 세션 파트(`scorePartId`)의 마디만 받는다. 다른 파트 마디는 `400 INVALID_REFERENCE`(팀 결정). 리포트의 문제 구간도 세션 파트 마디로만 계산한다 |
| SG23 | 연습시간 통계 `getPracticeStats`는 기간 최대 365일, `to`는 오늘 이전(`User.timezone`)만 받고 어기면 `400`. `from`이 가입일 이후여야 한다는 규칙은 앱이 가입일을 알 수 없어 v1.4에서 없앴다(이슈 #44). 1년을 넘는 전체 합계는 새 연산 `GET /users/{userId}/practice-stats/lifetime`(`getLifetimePracticeStats`, `{ totalSeconds }`)이 준다(팀 결정 D20). 이 연산이 더해져 v1.1(ORCI-Docs PR #8)과 v1.2(PR #10)의 연산은 82개였다. v1.3(PR #15)에서 초안 편집 연산 7개가 없어지고 편집 저장이 더해져 지금은 76개다. 계약 사본은 서브모듈의 `openapi.yaml`과 같다 |

## 9. 알아 둘 위험

- 지휘자의 공유 필기가 다음 버전에서 사라지던 문제(SG3)는 편집 저장으로 해결했다. 인식 중인 버전에서 파생하면 마디가 없는 초안이 생긴다(SG6). 문서 저장소에 질문으로 올릴 내용이다.
- 작성자가 악단을 떠난 초안은 명세의 권한 규칙으로는 아무도 폐기하지 못할 수 있다. 그 악보는 새 초안을 만들 수 없게 된다. 명세대로 `403`으로 구현하고 질문으로 올린다.
- MinIO 공식 이미지(`minio/minio`)는 2026-12-14에 받아지지 않았다. Testcontainers 문서가 쓰는 호환 이미지 `pgsty/silo:RELEASE.2026-09-16T00-00-00Z`로 고정한다. 코드는 S3 API만 쓰므로 다른 S3 호환 서버나 AWS S3로는 설정과 compose만 바꿔 옮긴다.
- presigned URL은 앱이 닿을 수 있는 주소로 서명해야 한다. 배포할 때 저장소의 외부 주소 설정을 빠뜨리면 업로드가 실패한다.
- 리뷰어 에이전트의 승인은 GitHub 승인 기록이 아니라 PR 댓글로 남는다.
- 기능은 번호 순서로만 병합된다. 한 기능의 리뷰가 길어지면 뒤 기능이 기다린다.
- `docs/backend/auth-contract.md`는 기능 2가 병합되면 내용이 틀려진다. 그때 지우거나 새 계약으로 바꾼다.
- AI 연동 명세는 ORCI-Docs `83b690f`로 고정했지만 AI 파트와 합의하기 전이다. `notation.json` 형식이 바뀌면 기능 9가 바뀐다.
- ElasticMQ는 메시지를 메모리에만 둔다. 브로커가 재시작하면 대기 중인 요청이 사라지고, 감시가 30분 뒤 다시 발행한다.
- 큐 연결은 백엔드 서버 IP 허용 목록에 기댄다. 배포 전에 백엔드 서버 IP를 고정해야 한다.

## 10. AI 연동에서 아직 정하지 않은 것

이번 계획을 막지는 않는다. 정해지면 계획의 `## Changes`로 반영한다. 번호는 AI 연동 명세 §10의 번호다.

- Q1 파이프라인이 요소별 위치와 신뢰도를 낼 수 있는지. 그전에는 원본 좌표가 null이고 불확실 표시는 박자 검사로만 나온다
- Q2 불확실(`UNCERTAIN`) 기준값
- Q6 인식 시간 한도 T. 그전에는 10분
- Q7·Q8 PDF·HEIC·여러 장 입력 시점, 반주·PDF 작업의 입력과 결과 형식
- Q13 경로(복원 거침·바로)를 누가 고르는지. 그전에는 설정 하나, 기본은 바로 경로
- Q16·Q17 도메인 이름과 백엔드 서버의 고정 IP
