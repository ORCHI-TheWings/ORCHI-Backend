# 인증 API 계약 (ORCI Backend)

백엔드와 프론트엔드는 이 계약을 그대로 구현한다. 계약 변경은 PR 리뷰로 합의한다.

## 포트와 오리진
- BE: `http://localhost:8080`. 모든 라우트는 `/api` 아래에 둔다.
- FE 개발 서버: `http://localhost:5173`. Vite가 `/api`를 `http://localhost:8080`으로 프록시한다. 따라서 FE는 상대 경로 `/api/...`로 호출한다.
- BE CORS: 오리진 `http://localhost:5173`, 메서드 GET/POST/PUT/PATCH/DELETE/OPTIONS, 헤더 `Authorization`, `Content-Type`을 허용한다.
- OpenAPI: `GET /v3/api-docs`(JSON), Swagger UI는 `/swagger-ui.html`. 둘 다 인증 없이 열려 있다.

## 인증
- Bearer JWT, HS256. 시크릿은 환경 변수 `JWT_SECRET`에서 읽는다. 개발용 기본값은 `application.yml`에 있고 32바이트 이상이어야 한다. 만료는 24시간이다(`JWT_EXPIRES_IN_SECONDS`, 기본값 86400). 클레임: `sub` = 사용자 id(문자열), `email`, `iat`, `exp`.
- 리프레시 토큰은 없다. 클라이언트는 액세스 토큰을 `localStorage["accessToken"]`에 저장한다. 401을 받으면 클라이언트는 토큰을 지우고 `/login`으로 이동한다.
- 공개 라우트: `POST /api/auth/signup`, `POST /api/auth/login`, `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html`, `/actuator/health`. 그 밖의 라우트는 모두 Bearer 토큰이 필요하다.

## 엔드포인트

### POST /api/auth/signup
요청 `application/json`:
```json
{ "email": "a@b.com", "password": "secret123" }
```
검증: email은 올바른 이메일 형식이어야 한다. password는 8–72자다.
- 201 → `{ "id": 1, "email": "a@b.com" }`
- 400 검증 오류 (ProblemDetail)
- 409 이미 가입된 이메일 (ProblemDetail, `title: "Email already registered"`)

### POST /api/auth/login
요청:
```json
{ "email": "a@b.com", "password": "secret123" }
```
- 200 → `{ "accessToken": "<jwt>", "tokenType": "Bearer", "expiresIn": 86400 }`
- 401 잘못된 자격 증명 (ProblemDetail). `WWW-Authenticate: Basic` 헤더는 보내지 않는다. 브라우저의 Basic 인증 팝업을 막기 위해서다.

### GET /api/me
헤더 `Authorization: Bearer <jwt>`.
- 200 → `{ "id": 1, "email": "a@b.com" }`
- 401 토큰 없음, 잘못된 토큰, 만료된 토큰 (ProblemDetail)

## 오류 본문 (모든 4xx/5xx)
RFC 9457 `application/problem+json`:
```json
{ "type": "about:blank", "title": "Email already registered", "status": 409, "detail": "a@b.com is already registered", "instance": "/api/auth/signup" }
```
검증 오류 400에는 `"errors": [{ "field": "password", "message": "size must be between 8 and 72" }]`가 추가로 들어간다.

## 데이터 모델
`User`: `id` (Long, identity), `email` (unique, not null), `passwordHash` (not null, BCrypt). 다른 필드는 없다.

## FE가 생성하는 타입 (/v3/api-docs 기준, 스키마 이름이 일치해야 한다)
- `SignupRequest { email: string; password: string }`
- `LoginRequest { email: string; password: string }`
- `TokenResponse { accessToken: string; tokenType: "Bearer"; expiresIn: number }`
- `UserResponse { id: number; email: string }`
- `ProblemDetail { type?: string; title?: string; status?: number; detail?: string; instance?: string; errors?: { field: string; message: string }[] }`
